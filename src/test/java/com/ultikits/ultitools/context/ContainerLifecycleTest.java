package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import com.ultikits.ultitools.annotations.PreDestroy;

class ContainerLifecycleTest {
    private static final Runtime JVM = Runtime.getRuntime();
    private static final Duration DEADLINE = Duration.ofSeconds(5);

    @Test
    void twoStartCloseCyclesLeaveOnlyTheStillOpenHookRegistered() {
        var live = new SimpleContainer();
        var container = new SimpleContainer();
        Thread liveHook = null;
        Thread hook = null;
        try {
            live.start();
            live.registerShutdownHook();
            liveHook = RegisteredContainerHook.capture(live);
            for (int cycle = 0; cycle < 2; cycle++) {
                container.start();
                container.registerShutdownHook();
                hook = RegisteredContainerHook.capture(container);
                container.close();
                assertThat(JVM.removeShutdownHook(hook)).as("closed hook in cycle %s", cycle).isFalse();
            }
            assertThat(JVM.removeShutdownHook(liveHook)).as("still-open container's hook").isTrue();
        } finally {
            try { RegisteredContainerHook.closeAndRemove(container, hook); }
            finally { RegisteredContainerHook.closeAndRemove(live, liveHook); }
        }
    }

    @Test
    void duplicateRegistrationKeepsOneHookAndCloseRejectsLateRegistration() {
        var container = new SimpleContainer();
        var lifecycle = new ContainerLifecycle(container);
        Thread original = null;
        try {
            lifecycle.registerShutdownHook();
            original = RegisteredContainerHook.capture(container);
            lifecycle.registerShutdownHook();
            assertThat(RegisteredContainerHook.capture(container)).isSameAs(original);
            lifecycle.close();
            lifecycle.registerShutdownHook();
            assertThat(RegisteredContainerHook.candidate(container)).isNull();
            assertThat(JVM.removeShutdownHook(original)).isFalse();
        } finally {
            RegisteredContainerHook.closeAndRemove(container, original);
        }
    }

    private static final class BlockingBean {
        final AtomicInteger calls = new AtomicInteger();
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @PreDestroy
        void destroy() throws InterruptedException {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                if (!release.await(20, TimeUnit.SECONDS)) { throw new AssertionError("callback not released"); }
            }
        }
    }

    @FunctionalInterface
    private interface WhileBlocked {
        void run(BlockingBean bean) throws InterruptedException;
    }

    private static void whileClosing(SimpleContainer container, WhileBlocked check) throws InterruptedException {
        var bean = new BlockingBean();
        Thread hook = null;
        Thread owner = Thread.ofVirtual().unstarted(container::close);
        try {
            container.registerSingleton("blocking", bean);
            container.registerShutdownHook();
            hook = RegisteredContainerHook.capture(container);
            owner.start();
            await(bean.entered);
            check.run(bean);
            bean.release.countDown();
            assertThat(owner.join(DEADLINE)).as("owner finished").isTrue();
            assertThat(bean.calls.get()).isOne();
            assertThat(JVM.removeShutdownHook(hook)).as("completed owner removed its hook").isFalse();
        } finally {
            bean.entered.countDown();
            bean.release.countDown();
            RegisteredContainerHook.closeAndRemove(container, hook);
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the whileClosing callback.
    void concurrentCloseDoesNotDestroyTheSameBeanTwice() throws InterruptedException {
        var container = new SimpleContainer();
        whileClosing(container, bean -> {
            AtomicBoolean returned = new AtomicBoolean();
            Thread waiter = Thread.ofVirtual().start(() -> { container.close(); returned.set(true); });
            awaitWaitingInClose(waiter);
            assertThat(returned.get()).as("waiter returned before release").isFalse();
            bean.release.countDown();
            assertThat(waiter.join(DEADLINE)).isTrue();
            assertThat(returned.get()).isTrue();
        });
    }

    @Test
    void nestedCloseOnOwnerDoesNotWait() throws InterruptedException {
        var container = new SimpleContainer();
        var nestedReturns = new AtomicInteger();
        try {
            container.registerSingleton("nested", new Callback(() -> { container.close(); nestedReturns.incrementAndGet(); }));
            Thread owner = Thread.ofVirtual().start(container::close);
            assertThat(owner.join(DEADLINE)).as("nested close did not wait for itself").isTrue();
            assertThat(nestedReturns.get()).isOne();
        } finally {
            container.close();
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the whileClosing callback.
    void timedOutCallerWarnsOnceAndLeavesOwnerRunning() throws InterruptedException {
        long limitMillis = 100;
        var container = new SimpleContainer(limitMillis);
        whileClosing(container, bean -> {
            assertWaitWarning(() -> {
                long before = System.nanoTime();
                container.close();
                assertThat(System.nanoTime() - before).as("time spent in close").isGreaterThanOrEqualTo(
                        TimeUnit.MILLISECONDS.toNanos(limitMillis));
            });
            assertThat(bean.release.getCount()).isOne();
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the whileClosing callback.
    void interruptedCallerWarnsOnceAndRestoresInterrupt() throws InterruptedException {
        var container = new SimpleContainer();
        whileClosing(container, bean -> {
            AtomicBoolean interrupted = new AtomicBoolean();
            Thread waiter = Thread.ofVirtual().unstarted(() -> {
                container.close();
                interrupted.set(Thread.currentThread().isInterrupted());
            });
            assertWaitWarning(() -> {
                waiter.start();
                awaitWaitingInClose(waiter);
                waiter.interrupt();
                assertThat(waiter.join(DEADLINE)).isTrue();
            });
            assertThat(interrupted.get()).as("interrupt restored on the waiting thread").isTrue();
            assertThat(bean.release.getCount()).isOne();
        });
    }

    @FunctionalInterface
    private interface Interruptible { void run() throws InterruptedException; }

    private static void assertWaitWarning(Interruptible call) throws InterruptedException {
        Logger logger = Logger.getLogger(SimpleContainer.class.getName());
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            call.run();
            var records = ArgumentCaptor.forClass(LogRecord.class);
            verify(handler, atLeastOnce()).publish(records.capture());
            assertThat(records.getAllValues()).filteredOn(r -> Level.WARNING.equals(r.getLevel()))
                    .extracting(LogRecord::getMessage)
                    .containsExactly("Stopped waiting for container close; the container may still be releasing its beans.");
        } finally {
            logger.removeHandler(handler);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(DEADLINE.toMillis(), TimeUnit.MILLISECONDS)) { throw new AssertionError("latch timed out"); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("test rendezvous interrupted", e);
        }
    }

    private static void awaitWaitingInClose(Thread thread) {
        long start = System.nanoTime();
        do {
            Thread.State state = thread.getState();
            if (state == Thread.State.TERMINATED) { break; }
            if ((state == Thread.State.TIMED_WAITING || state == Thread.State.WAITING)
                    && Arrays.stream(thread.getStackTrace()).anyMatch(frame ->
                    frame.getClassName().equals(SimpleContainer.class.getName()) && frame.getMethodName().equals("close"))) {
                return;
            }
            Thread.yield();
        } while (System.nanoTime() - start < DEADLINE.toNanos());
        throw new AssertionError("caller did not wait in close: " + thread.getState());
    }

    @Test
    void stillOpenContainerDestroysItsBeanDuringJvmShutdown(@TempDir Path dir) throws Exception {
        assertThat(runChild(dir, "open")).contains("saved 0", "hook cleared: true");
    }

    @Test
    void hookOwnerFinishesSavingBeforeOtherHookClosesStore(@TempDir Path dir) throws Exception {
        assertThat(runChild(dir, "hook-owner")).contains("store closed after 3 saves", "hook cleared: true")
                .filteredOn(line -> line.startsWith("saved ")).containsExactlyInAnyOrder("saved 0", "saved 1", "saved 2");
    }

    @Test
    void hookKeepsDaemonOwnerAliveUntilAllCallbacksFinish(@TempDir Path dir) throws Exception {
        assertThat(runChild(dir, "daemon-owner")).contains("hook cleared: true")
                .filteredOn(line -> line.startsWith("saved ")).containsExactlyInAnyOrder("saved 0", "saved 1", "saved 2");
    }

    @Test
    void lateSnapshotHookRecognizesFinishedCloseAndClearsReference(@TempDir Path dir) throws Exception {
        assertThat(runChild(dir, "late-hook")).contains("snapshot retained: true", "hook cleared: true", "witness intact: true")
                .filteredOn(line -> line.startsWith("saved ")).containsExactly("saved 0");
    }

    private static List<String> runChild(Path dir, String scenario) throws Exception {
        Path output = dir.resolve("output");
        // Fixed executable and entry point, separate arguments, no shell.
        // nosemgrep: java_inject_rule-CommandInjection, java.lang.security.audit.command-injection-process-builder.command-injection-process-builder
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                ExitProbe.class.getName(), scenario).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertThat(child.waitFor(30, TimeUnit.SECONDS)).as("child exited: %s", scenario).isTrue();
            List<String> lines = Files.readAllLines(output);
            assertThat(child.exitValue()).as("%s: %s", scenario, lines).isZero();
            return lines;
        } finally {
            child.destroyForcibly();
        }
    }

    private record Callback(Runnable action) {
        @PreDestroy void destroy() { action.run(); }
    }

    /** Controls entry to the real hook only; all teardown, ownership and waiting are production code. */
    private static final class ObservedContainer extends SimpleContainer {
        Thread hook;
        Runnable onHookEntry = () -> { };
        @Override
        @SuppressWarnings("PMD.CompareObjectsWithEquals") // Only the JVM-registered thread is observed.
        public void close() {
            if (Thread.currentThread() != hook) { super.close(); return; }
            onHookEntry.run();
            super.close();
            System.out.println("hook cleared: " + (RegisteredContainerHook.candidate(this) == null));
            System.out.println("witness intact: " + containsBean("late-witness"));
        }
    }

    public static final class ExitProbe {
        private final ObservedContainer container = new ObservedContainer();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch proceed = new CountDownLatch(1);
        private final AtomicBoolean storeOpen = new AtomicBoolean(true);
        private final AtomicInteger saved = new AtomicInteger();
        private Thread otherHook;

        public static void main(String[] args) {
            new ExitProbe().run(args[0]);
        }

        private void run(String scenario) {
            try {
                container.registerShutdownHook();
                container.hook = RegisteredContainerHook.capture(container);
                switch (scenario) {
                    case "open" -> saves(1, () -> { });
                    case "hook-owner" -> hookOwnsClose();
                    case "daemon-owner" -> daemonOwnsClose();
                    case "late-hook" -> finishBeforeHook();
                    default -> throw new IllegalArgumentException(scenario);
                }
                System.exit(0);
            } finally {
                // Reached on setup failure, not after System.exit starts the hooks.
                entered.countDown();
                proceed.countDown();
                if (otherHook != null) { JVM.removeShutdownHook(otherHook); }
                RegisteredContainerHook.closeAndRemove(container, container.hook);
            }
        }

        private void saves(int count, Runnable firstCallback) {
            AtomicBoolean first = new AtomicBoolean(true);
            for (int i = 0; i < count; i++) {
                int id = i;
                container.registerSingleton("saver" + id, new Callback(() -> {
                    if (first.getAndSet(false)) { firstCallback.run(); }
                    if (storeOpen.get()) {
                        saved.incrementAndGet();
                        System.out.println("saved " + id);
                    }
                }));
            }
        }

        private void hookOwnsClose() {
            otherHook = new Thread(() -> {
                await(entered);
                proceed.countDown();
                container.close();
                storeOpen.set(false);
                System.out.println("store closed after " + saved.get() + " saves");
            });
            JVM.addShutdownHook(otherHook);
            saves(3, () -> {
                entered.countDown();
                await(proceed);
                awaitWaitingInClose(otherHook);
            });
        }

        private void daemonOwnsClose() {
            saves(3, () -> {
                entered.countDown();
                awaitWaitingInClose(container.hook);
            });
            Thread.ofPlatform().daemon().start(container::close);
            await(entered);
        }

        @SuppressWarnings("PMD.CompareObjectsWithEquals") // The owner's failed removal must retain this exact thread.
        private void finishBeforeHook() {
            container.onHookEntry = () -> { entered.countDown(); await(proceed); };
            saves(1, () -> { });
            Thread.ofPlatform().daemon().start(() -> {
                try {
                    await(entered); // Shutdown has started; removal must now throw IllegalStateException.
                    container.close();
                    System.out.println("snapshot retained: " + (RegisteredContainerHook.candidate(container) == container.hook));
                    // An empty cache hides an accidental second close. This witness must survive the late hook.
                    container.registerSingleton("late-witness", new Object());
                } finally {
                    proceed.countDown();
                }
            });
        }
    }
}
