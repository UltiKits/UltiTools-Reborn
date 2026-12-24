package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskState;

/** The clock and the unload of a {@link TestScheduler} control its ordered queues too. */
@Timeout(20)
class TestSchedulerSerialTest {
    private final List<String> warnings = new CopyOnWriteArrayList<>();
    private final List<String> events = new CopyOnWriteArrayList<>();
    private final TestScheduler time = new TestScheduler(capturing());
    private final TaskContext writes = time.scheduler().serial("writes");

    private Logger capturing() {
        var logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { warnings.add(record.getMessage()); }
            @Override public void flush() { /* Memory only. */ }
            @Override public void close() { /* No owned resources. */ }
        });
        return logger;
    }

    private Runnable write(String name) {
        return () -> {
            pause();
            events.add(name);
        };
    }

    private static void pause() {
        try {
            TimeUnit.MILLISECONDS.sleep(50);
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void queuedWorkStartsOnlyWhenTheClockAdvances() throws Exception {
        var started = new CountDownLatch(1);
        var ownThread = writes.supply(() -> {
            started.countDown();
            return writes.isCurrentThread() && !time.scheduler().global().isCurrentThread();
        });

        assertThat(started.await(200, TimeUnit.MILLISECONDS)).as("started before the clock moved").isFalse();
        time.advanceTicks(0);
        assertThat(ownThread).isCompletedWithValue(true);
    }

    @Test
    void anAdvanceReturnsAfterTheDueWorkOfEveryQueue() {
        writes.run(write("a"));
        writes.runLater(Duration.ofSeconds(1), write("later"));
        writes.run(() -> {
            events.add("b");
            writes.run(write("follow-up"));
        });
        var repeating = time.scheduler().serial("other").runRepeating(Duration.ofSeconds(1), Duration.ofSeconds(1),
                ignored -> write("repeat").run());

        time.advanceTicks(0);
        assertThat(events).containsExactly("a", "b", "follow-up");
        events.clear();
        time.advance(Duration.ofSeconds(1));
        assertThat(events).containsExactlyInAnyOrder("later", "repeat");
        time.advance(Duration.ofSeconds(1));
        assertThat(events).hasSize(3).endsWith("repeat");
        assertThat(repeating.state()).isEqualTo(TaskState.SCHEDULED);
    }

    @Test
    void anUnloadWaitsForAcceptedWorkAndCancelsTheRest() {
        List.of("a", "b", "c").forEach(name -> writes.run(write(name)));
        time.scheduler().serial("other").run(write("other"));
        var later = writes.runLater(Duration.ofSeconds(1), write("later"));
        var async = time.scheduler().async().run(write("async"));

        time.unload();

        assertThat(events).containsExactlyInAnyOrder("a", "b", "c", "other").containsSubsequence("a", "b", "c");
        assertThat(warnings).isEmpty();
        assertThat(List.of(later.state(), async.state())).containsOnly(TaskState.CANCELLED);
        assertThatThrownBy(() -> writes.run(write("late"))).isInstanceOf(RejectedExecutionException.class);
        time.advance(Duration.ofSeconds(2));
        assertThat(events).hasSize(4);
    }

    @Test
    void anUnloadInsideATickTaskWaitsToo() {
        writes.run(write("a"));
        time.scheduler().global().run(() -> {
            writes.run(write("b"));
            time.unload();
            events.add("unloaded");
        });

        time.advanceTicks(1);

        assertThat(events).containsExactly("a", "b", "unloaded");
        assertThat(warnings).isEmpty();
    }

    @Test
    void workThatNeverEndsFailsTheAdvanceAndIsReportedByTheUnload() {
        var advanced = new TestScheduler(capturing(), Duration.ofMillis(200));
        advanced.scheduler().serial("writes").supply(() -> advanced.scheduler().global().supply(() -> "never").join());
        assertThatThrownBy(() -> advanced.advanceTicks(5)).isInstanceOf(AssertionError.class)
                .hasMessageContaining("did not end within PT0.2S");

        var unloaded = new TestScheduler(capturing(), Duration.ofMillis(200));
        var queue = unloaded.scheduler().serial("writes");
        queue.run(() -> new CompletableFuture<Void>().join());
        var waiting = queue.run(write("lost"));
        unloaded.unload();

        assertThat(warnings).singleElement().asString().contains("queue 'writes' dropped 1 task(s)");
        assertThat(waiting.state()).isEqualTo(TaskState.CANCELLED);
        unloaded.advanceTicks(1); // Does not wait for the endless task again.
        assertThat(events).isEmpty();
    }

    @Test
    void onlyTheTickThreadUnloads() {
        var refused = time.scheduler().async().supply(() -> {
            assertThatIllegalStateException().isThrownBy(time::unload);
            return "refused";
        });
        time.advanceTicks(0);
        assertThat(refused).isCompletedWithValue("refused");
    }
}
