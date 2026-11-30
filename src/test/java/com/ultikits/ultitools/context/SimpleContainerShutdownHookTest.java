package com.ultikits.ultitools.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.annotations.PreDestroy;

class SimpleContainerShutdownHookTest {
    private static final Runtime JVM = Runtime.getRuntime();

    @Test
    void twoStartCloseCyclesLeaveOnlyTheStillOpenHookRegistered() {
        var live = new SimpleContainer();
        live.start();
        live.registerShutdownHook();
        Thread liveHook = RegisteredContainerHook.capture(live);
        var container = new SimpleContainer();
        try {
            for (int cycle = 0; cycle < 2; cycle++) {
                container.start();
                container.registerShutdownHook();
                Thread hook = RegisteredContainerHook.capture(container);
                container.close();
                assertThat(JVM.removeShutdownHook(hook)).as("closed hook in cycle %s", cycle).isFalse();
            }
            assertThat(JVM.removeShutdownHook(liveHook)).as("still-open container's hook").isTrue();
        } finally {
            live.close();
            container.close();
        }
    }

    @Test
    void duplicateRegistrationKeepsOneHookAndCloseRejectsLateRegistration() {
        var container = new SimpleContainer();
        container.registerShutdownHook();
        Thread original = RegisteredContainerHook.capture(container);
        try {
            container.registerShutdownHook();
            assertThat(RegisteredContainerHook.capture(container)).isSameAs(original);
            container.close();
            container.registerShutdownHook();
            assertThat(RegisteredContainerHook.candidate(container)).isNull();
            assertThat(JVM.removeShutdownHook(original)).isFalse();
        } finally {
            container.close();
            JVM.removeShutdownHook(original);
        }
    }

    @Test
    void concurrentCloseDoesNotDestroyTheSameBeanTwice() throws Exception {
        var container = new SimpleContainer();
        var bean = new BlockingBean();
        container.registerSingleton("blocking", bean);
        container.registerShutdownHook();
        Thread hook = RegisteredContainerHook.capture(container);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var firstClose = executor.submit(container::close);
            try {
                assertThat(bean.entered.await(10, TimeUnit.SECONDS)).isTrue();
                executor.submit(container::close).get(10, TimeUnit.SECONDS);
            } finally {
                bean.release.countDown();
            }
            firstClose.get(10, TimeUnit.SECONDS);
            assertThat(bean.calls.get()).isOne();
            assertThat(JVM.removeShutdownHook(hook)).isFalse();
        } finally {
            JVM.removeShutdownHook(hook);
        }
    }

    private static final class BlockingBean {
        private final AtomicInteger calls = new AtomicInteger();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);

        @PreDestroy
        void destroy() throws InterruptedException {
            if (calls.incrementAndGet() == 1) {
                entered.countDown();
                release.await();
            }
        }
    }

    @Test
    void stillOpenContainerDestroysItsBeanDuringJvmShutdown(@TempDir Path dir) throws Exception {
        Path marker = dir.resolve("destroyed");
        Path output = dir.resolve("output");
        Process child = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("surefire.test.class.path", System.getProperty("java.class.path")),
                ExitProbe.class.getName(), marker.toString())
                .redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertThat(child.waitFor(30, TimeUnit.SECONDS)).as("shutdown hook completed").isTrue();
            assertThat(child.exitValue()).as(Files.readString(output)).isZero();
            assertThat(marker).hasContent("destroyed");
        } finally {
            child.destroyForcibly();
        }
    }

    public static final class ExitProbe {
        private final Path marker;

        private ExitProbe(Path marker) { this.marker = marker; }

        public static void main(String[] args) {
            var container = new SimpleContainer();
            container.registerSingleton("probe", new ExitProbe(Path.of(args[0])));
            container.registerShutdownHook();
            // Returning from main leaves the still-open container to its real JVM hook.
        }

        @PreDestroy
        public void destroy() throws java.io.IOException { Files.writeString(marker, "destroyed"); }
    }
}
