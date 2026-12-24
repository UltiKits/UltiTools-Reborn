package com.ultikits.ultitools.scheduling.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskState;
import com.ultikits.ultitools.scheduling.WhenUnavailable;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Ordering, isolation and unload behaviour of {@link Scheduler#serial(String)} on real threads. */
@Timeout(20)
class SerialQueueTest {
    private static final UnloadWait PATIENT = monitor -> {
        TimeUnit.SECONDS.timedWait(monitor, 10);
        return true;
    };

    private final List<LogRecord> logged = new CopyOnWriteArrayList<>();
    private final List<Consumer<ScheduledTask>> timers = new ArrayList<>();
    private final CountDownLatch gate = new CountDownLatch(1);
    private boolean hostDisabled;
    private PaperSchedulerEngine engine;
    private Scheduler scheduler;
    private TaskContext writes;

    @BeforeEach
    void setUp() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { logged.add(record); }
            @Override public void flush() { /* Captured synchronously. */ }
            @Override public void close() { /* Holds nothing. */ }
        });
        PaperBackend backend = mock(PaperBackend.class);
        doAnswer(call -> {
            if (hostDisabled) {
                throw new IllegalPluginAccessException("Plugin attempted to register task while disabled");
            }
            timers.add(call.getArgument(0));
            return mock(ScheduledTask.class);
        }).when(backend).async(any(), anyLong());
        engine = new PaperSchedulerEngine(mock(Plugin.class), logger, backend);
        scheduler = engine.newOwner("Backups");
        writes = scheduler.serial("writes");
    }

    @AfterEach
    void tearDown() {
        gate.countDown();
        engine.retire(scheduler, monitor -> {
            PATIENT.await(monitor);
            return false; // A queue that is stuck for good must fail its test, not hang the build.
        });
    }

    @Test
    void tasksRunOneAtATimeInSubmissionOrder_throughAnyContextOfTheSameName() throws Exception {
        List<Integer> order = new CopyOnWriteArrayList<>();
        AtomicInteger inside = new AtomicInteger();
        AtomicInteger overlaps = new AtomicInteger();
        CompletableFuture<?> last = null;
        for (int i = 0; i < 500; i++) {
            int index = i;
            last = scheduler.serial("writes").supply(() -> {
                if (inside.incrementAndGet() != 1) {
                    overlaps.incrementAndGet();
                }
                order.add(index);
                return inside.decrementAndGet();
            });
            if (i % 50 == 0) {
                last.get(5, TimeUnit.SECONDS); // Lets the queue go idle, so its next task starts a new thread.
            }
        }
        last.get(5, TimeUnit.SECONDS);
        assertThat(order).containsExactlyElementsOf(IntStream.range(0, 500).boxed().toList());
        assertThat(overlaps).hasValue(0);
    }

    @Test
    void aBlockedQueueDoesNotHoldUpAnotherNameOrAnotherOwner() throws Exception {
        TaskHandle blocked = blockQueue();
        assertThat(scheduler.serial("other").supply(() -> "other name").get(5, TimeUnit.SECONDS)).isEqualTo("other name");
        Scheduler sameName = engine.newOwner("Backups");
        assertThat(sameName.serial("writes").supply(() -> "other owner").get(5, TimeUnit.SECONDS)).isEqualTo("other owner");
        assertThat(blocked.state()).isEqualTo(TaskState.RUNNING);
        engine.retire(sameName, PATIENT);
    }

    @Test
    void failureAndInterruptOfOneTaskDoNotReachTheNext() throws Exception {
        IllegalStateException failure = new IllegalStateException("disk full");
        blockQueue();
        TaskHandle failing = writes.run(() -> {
            Thread.currentThread().interrupt();
            throw failure;
        });
        CompletableFuture<Boolean> next = writes.supply(() -> Thread.currentThread().isInterrupted());
        gate.countDown();
        assertThat(next.get(5, TimeUnit.SECONDS)).isFalse();
        assertThat(failing.state()).isEqualTo(TaskState.FAILED);
        assertThat(logged).singleElement().satisfies(record -> {
            assertThat(record.getMessage()).contains("Backups");
            assertThat(record.getThrown()).isSameAs(failure);
        });
    }

    @Test
    void aBrokenLogHandlerDoesNotStopTheQueue() throws Exception {
        engine.logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { throw new IllegalStateException("broken handler"); }
            @Override public void flush() { /* Nothing buffered. */ }
            @Override public void close() { /* Holds nothing. */ }
        });
        blockQueue();
        writes.run(() -> { throw new IllegalStateException("write failed"); });
        CompletableFuture<String> next = writes.supply(() -> "still working");
        gate.countDown();
        assertThat(next.get(5, TimeUnit.SECONDS)).isEqualTo("still working");
    }

    @Test
    void aBrokenUncaughtExceptionHandlerDoesNotStopTheQueueEither() throws Exception {
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Handler broken = new Handler() {
            @Override public void publish(LogRecord record) { throw new IllegalStateException("broken handler"); }
            @Override public void flush() { /* Nothing buffered. */ }
            @Override public void close() { /* Holds nothing. */ }
        };
        engine.logger.addHandler(broken);
        Thread.setDefaultUncaughtExceptionHandler((thread, failure) -> { throw new IllegalStateException("broken too"); });
        try {
            blockQueue();
            writes.run(() -> { throw new IllegalStateException("write failed"); });
            CompletableFuture<String> next = writes.supply(() -> "still working");
            gate.countDown();
            assertThat(next.get(5, TimeUnit.SECONDS)).isEqualTo("still working");
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
            engine.logger.removeHandler(broken);
        }
    }

    @Test
    void anOwnerCountsAsRetiredWhileItsUnloadStillWaitsForAQueue() throws Exception {
        List<Boolean> seen = new CopyOnWriteArrayList<>();
        blockQueue();
        assertThat(engine.isRetired(scheduler)).isFalse();
        engine.retire(scheduler, monitor -> {
            seen.add(engine.isRetired(scheduler));
            gate.countDown();
            return PATIENT.await(monitor);
        });
        assertThat(seen).isNotEmpty().doesNotContain(false);
        assertThat(engine.isRetired(scheduler)).isTrue();
    }

    @Test
    void cancelledTasksNeverStart() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        blockQueue();
        TaskHandle handle = writes.run(runs::incrementAndGet);
        CompletableFuture<Integer> supplied = writes.supply(runs::incrementAndGet);
        assertThat(handle.cancel()).isTrue();
        assertThat(supplied.cancel(false)).isTrue();
        gate.countDown();
        writes.supply(() -> 0).get(5, TimeUnit.SECONDS);
        assertThat(runs).hasValue(0);
        assertThat(handle.state()).isEqualTo(TaskState.CANCELLED);
    }

    @Test
    void onlyTheQueuesOwnThreadIsItsCurrentThread_andAnIdleQueueKeepsNoThread() throws Exception {
        AtomicReference<Thread> worker = new AtomicReference<>();
        assertThat(writes.isCurrentThread()).isFalse();
        assertThat(writes.supply(() -> {
            worker.set(Thread.currentThread());
            return writes.isCurrentThread() && !scheduler.serial("other").isCurrentThread()
                    && !scheduler.async().isCurrentThread();
        }).get(5, TimeUnit.SECONDS)).isTrue();
        assertThat(worker.get().isDaemon()).isTrue();
        assertThat(worker.get().getName()).isEqualTo("UltiTools-serial-Backups-writes");
        worker.get().join(5000);
        assertThat(worker.get().isAlive()).isFalse();
    }

    @Test
    void aDelayedTaskJoinsTheEndOfTheQueueWhenItIsDue() throws Exception {
        List<String> order = new CopyOnWriteArrayList<>();
        blockQueue();
        TaskHandle delayed = writes.runLater(Duration.ofSeconds(1), () -> order.add("delayed"));
        writes.run(() -> order.add("before"));
        timers.removeFirst().accept(mock(ScheduledTask.class));
        CompletableFuture<Boolean> after = writes.supply(() -> order.add("after"));
        gate.countDown();
        after.get(5, TimeUnit.SECONDS);
        assertThat(order).containsExactly("before", "delayed", "after");
        assertThat(delayed.state()).isEqualTo(TaskState.COMPLETED);
    }

    @Test
    void aRepeatingTaskTakesItsTurnForEachRun() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        TaskHandle repeating = writes.runRepeating(Duration.ofSeconds(1), Duration.ofSeconds(1), self -> runs.incrementAndGet());
        for (int expected = 1; expected <= 3; expected++) {
            timers.removeFirst().accept(mock(ScheduledTask.class));
            writes.supply(() -> 0).get(5, TimeUnit.SECONDS);
            assertThat(runs).hasValue(expected);
        }
        assertThat(repeating.cancel()).isTrue();
    }

    @Test
    void retirementFinishesAcceptedWorkOnADisabledHost_andRefusesNewWork() {
        List<Integer> done = new CopyOnWriteArrayList<>();
        AtomicReference<Throwable> followUp = new AtomicReference<>();
        blockQueue();
        hostDisabled = true; // Paper now refuses every new async task, as during a server stop.
        List<TaskHandle> handles = IntStream.range(0, 20).mapToObj(i -> writes.run(() -> done.add(i))).toList();
        TaskHandle last = writes.run(() -> {
            try {
                writes.run(() -> done.add(-1));
            } catch (RejectedExecutionException refused) {
                followUp.set(refused);
            }
        });
        engine.retire(scheduler, monitor -> {
            gate.countDown();
            return PATIENT.await(monitor);
        });
        assertThat(done).containsExactlyElementsOf(IntStream.range(0, 20).boxed().toList());
        assertThat(handles).extracting(TaskHandle::state).containsOnly(TaskState.COMPLETED);
        assertThat(last.state()).isEqualTo(TaskState.COMPLETED);
        assertThat(followUp.get()).isInstanceOf(RejectedExecutionException.class);
        assertThatThrownBy(() -> writes.run(() -> done.add(-2))).isInstanceOf(RejectedExecutionException.class);
        assertThatThrownBy(() -> scheduler.serial("new").run(() -> done.add(-3)))
                .isInstanceOf(RejectedExecutionException.class);
        assertThat(done).hasSize(20);
        assertThat(logged).isEmpty();
    }

    @Test
    void aClosingQueueRefusesDelayedAndRepeatingWorkToo() {
        List<Class<?>> refusals = new CopyOnWriteArrayList<>();
        blockQueue();
        writes.run(() -> {
            List<Runnable> submissions = List.of(
                    () -> writes.runLater(Duration.ofMillis(5), () -> { }),
                    () -> writes.runRepeating(Duration.ofMillis(5), Duration.ofMillis(5), self -> { }));
            for (Runnable submission : submissions) {
                try {
                    submission.run();
                } catch (RejectedExecutionException refused) {
                    refusals.add(refused.getClass());
                }
            }
        });
        engine.retire(scheduler, monitor -> {
            gate.countDown();
            return PATIENT.await(monitor);
        });
        assertThat(refusals).hasSize(2);
        assertThat(timers).isEmpty();
        assertThat(logged).isEmpty();
    }

    @Test
    void aClosingQueueTellsRunOrElseThatTheOwnerIsUnloaded() {
        List<NotRunReason> refused = new CopyOnWriteArrayList<>();
        List<NotRunReason> overtaken = new CopyOnWriteArrayList<>();
        AtomicInteger runs = new AtomicInteger();
        AtomicReference<Throwable> deferred = new AtomicReference<>();
        blockQueue();
        whileTheQueueCloses(() -> {
            assertThat(writes.runOrElse(runs::incrementAndGet, refused::add).state()).isEqualTo(TaskState.CANCELLED);
            deferred.set(catchThrowable(() -> writes.runLater(Duration.ofSeconds(1), WhenUnavailable.DEFER,
                    runs::incrementAndGet)));
            // A submission that found the queue open and reaches it after it closed.
            TaskRecord late = new TaskRecord((Context) writes, self -> runs.incrementAndGet(), 0, null, false, overtaken::add);
            assertThatThrownBy(() -> ((OwnedScheduler) scheduler).submit(late, 0)).isInstanceOf(RejectedExecutionException.class);
        });
        assertThat(refused).containsExactly(NotRunReason.OWNER_UNLOADED);
        assertThat(overtaken).containsExactly(NotRunReason.OWNER_UNLOADED);
        assertThat(deferred.get()).isInstanceOf(RejectedExecutionException.class);
        assertThat(timers).isEmpty();
        assertThat(runs).hasValue(0);
        assertThat(logged).isEmpty();
    }

    @Test
    void cancellingOtherWorkWhileTheQueueFinishesIsNotAnUnload() {
        List<NotRunReason> cancelled = new CopyOnWriteArrayList<>();
        List<NotRunReason> left = new CopyOnWriteArrayList<>();
        TaskHandle task = scheduler.async().runOrElse(() -> { }, cancelled::add);
        scheduler.async().runOrElse(() -> { }, left::add);
        blockQueue();
        whileTheQueueCloses(task::cancel);
        assertThat(cancelled).containsExactly(NotRunReason.CANCELLED);
        assertThat(left).containsExactly(NotRunReason.OWNER_UNLOADED);
    }

    @Test
    void runOrElseOnAQueueRunsInTheUnloadsWaitOrReportsThatItWasDropped() {
        List<NotRunReason> reasons = new CopyOnWriteArrayList<>();
        AtomicInteger runs = new AtomicInteger();
        blockQueue();
        writes.runOrElse(runs::incrementAndGet, reasons::add);
        whileTheQueueCloses(() -> { });
        assertThat(runs).hasValue(1);
        assertThat(reasons).isEmpty();

        scheduler = engine.newOwner("Stuck");
        writes = scheduler.serial("writes");
        CountDownLatch stuck = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        writes.run(() -> {
            started.countDown();
            awaitUninterrupted(stuck);
        });
        awaitUninterrupted(started);
        writes.runOrElse(runs::incrementAndGet, reasons::add);
        engine.retire(scheduler, monitor -> false);
        stuck.countDown();
        assertThat(runs).hasValue(1);
        assertThat(reasons).containsExactly(NotRunReason.OWNER_UNLOADED);
    }

    /** Runs the action on the unloading thread once the queue has closed, then lets the queue finish. */
    private void whileTheQueueCloses(Runnable action) {
        AtomicBoolean once = new AtomicBoolean();
        engine.retire(scheduler, monitor -> {
            if (once.compareAndSet(false, true)) {
                action.run();
                gate.countDown();
            }
            return PATIENT.await(monitor);
        });
        assertThat(once).isTrue();
    }

    @Test
    void theOwnersOtherContextsStillAcceptWorkWhileTheQueueFinishes() {
        AtomicBoolean accepted = new AtomicBoolean();
        blockQueue();
        writes.run(() -> {
            scheduler.async().run(() -> { /* Accepted, then cancelled with the owner. */ });
            accepted.set(true);
        });
        gate.countDown();
        engine.retire(scheduler, PATIENT);
        assertThat(accepted).isTrue();
        assertThat(logged).isEmpty();
    }

    @Test
    void unfinishedWorkIsCancelledAndReportedOncePerQueueWithItsCount() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        CountDownLatch finished = new CountDownLatch(1);
        TaskHandle running = blockQueue();
        running.completion().whenComplete((value, failure) -> finished.countDown());
        List<TaskHandle> queued = IntStream.range(0, 3).mapToObj(i -> writes.run(runs::incrementAndGet)).toList();
        queued.getFirst().cancel(); // Not lost: its owner withdrew it.
        CompletableFuture<Integer> supplied = writes.supply(runs::incrementAndGet);
        Thread idle = scheduler.serial("idle").supply(Thread::currentThread).get(5, TimeUnit.SECONDS);
        idle.join(5000); // The result arrives before the thread ends, and only its end makes the queue idle.
        assertThat(idle.isAlive()).isFalse();
        engine.retire(scheduler, monitor -> false);
        engine.retire(scheduler, monitor -> false);
        assertThat(logged).extracting(LogRecord::getMessage).containsExactly(
                "[UltiTools-API] Ordered background work of Backups did not finish before unload: queue 'writes' dropped "
                        + "3 task(s) that had not started; 1 running task was not waited for any longer");
        assertThat(queued).extracting(TaskHandle::state).containsOnly(TaskState.CANCELLED);
        assertThatThrownBy(supplied::join).isInstanceOf(CancellationException.class);
        gate.countDown();
        assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(running.state()).isEqualTo(TaskState.COMPLETED);
        assertThat(runs).hasValue(0);
    }

    @Test
    void anInterruptedUnloadStopsWaitingAndKeepsTheInterrupt() {
        blockQueue();
        engine.retire(scheduler, monitor -> { throw new InterruptedException(); });
        assertThat(Thread.interrupted()).isTrue();
        assertThat(logged).hasSize(1);
    }

    @Test
    void retirementDoesNotWaitForRepeatingOrNotYetDueTasks() {
        AtomicInteger runs = new AtomicInteger();
        AtomicInteger waits = new AtomicInteger();
        TaskHandle delayed = writes.runLater(Duration.ofHours(1), runs::incrementAndGet);
        blockQueue();
        TaskHandle repeating = writes.runRepeating(Duration.ofHours(1), self -> runs.incrementAndGet());
        engine.retire(scheduler, monitor -> {
            waits.incrementAndGet();
            timers.getFirst().accept(mock(ScheduledTask.class)); // Comes due while the queue is closing.
            gate.countDown();
            return PATIENT.await(monitor);
        });
        assertThat(waits.get()).isPositive();
        assertThat(delayed.state()).isEqualTo(TaskState.CANCELLED);
        assertThat(repeating.state()).isEqualTo(TaskState.CANCELLED);
        assertThat(runs).hasValue(0);
        assertThat(logged).isEmpty();
    }

    @Test
    void queueNamesMustNotBeBlank() {
        assertThatThrownBy(() -> scheduler.serial(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scheduler.serial(null)).isInstanceOf(NullPointerException.class);
    }

    /** Occupies the queue until the gate opens, and returns once that task is running. */
    private TaskHandle blockQueue() {
        CountDownLatch started = new CountDownLatch(1);
        TaskHandle handle = writes.run(() -> {
            started.countDown();
            awaitUninterrupted(gate);
        });
        awaitUninterrupted(started);
        return handle;
    }

    private static void awaitUninterrupted(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException interrupted) {
            throw new AssertionError(interrupted);
        }
    }
}
