package com.ultikits.ultitools.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.text.MessageFormat;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntPredicate;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(10)
class RetryingTaskTest {
    private static final Duration FIRST = Duration.ofSeconds(5);
    private static final Duration MAX = Duration.ofSeconds(30);
    private final Logger logger = Logger.getLogger(RetryingTask.class.getName());
    private final List<LogRecord> records = new CopyOnWriteArrayList<>();
    private final Handler capture = new Handler() {
        @Override
        public void publish(LogRecord record) {
            records.add(record);
        }

        @Override
        public void flush() {
            // Records are captured synchronously.
        }

        @Override
        public void close() {
            // No external resources are held.
        }
    };
    private final ManualScheduler.Engine engine = new ManualScheduler.Engine();
    private final Scheduler scheduler = engine.scheduler("Trade");
    private final List<Long> attempts = new CopyOnWriteArrayList<>();
    private long now;

    @BeforeEach
    void captureLog() {
        logger.addHandler(capture);
    }

    @AfterEach
    void close() {
        logger.removeHandler(capture);
        engine.close();
    }

    /** Records the second of each attempt and fails for the attempt numbers the predicate selects. */
    private Runnable failing(IntPredicate fails) {
        return () -> {
            assertThat(scheduler.global().isCurrentThread()).isFalse();
            attempts.add(now);
            if (fails.test(attempts.size())) {
                throw new IllegalStateException("refused\n" + attempts.size());
            }
        };
    }

    private void seconds(int seconds) {
        for (int second = 0; second < seconds; second++) {
            engine.elapseAsync(Duration.ofSeconds(1));
            now++;
        }
    }

    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (LogRecord record : records) {
            String text = record.getParameters() == null ? record.getMessage()
                    : MessageFormat.format(record.getMessage(), record.getParameters());
            lines.add(record.getLevel() + " " + text + (record.getThrown() == null ? "" : " +trace"));
        }
        return lines;
    }

    @Test
    void retriesWithGrowingDelaysAndLogsOneTraceUntilItSucceedsOnce() {
        RetryingTask task = RetryingTask.untilSuccess(scheduler, "Stake recovery", FIRST, MAX, failing(n -> n <= 5));
        assertThat(attempts).isEmpty();
        seconds(200);
        // Delays of 5, 10, 20, 30 and 30 seconds.
        assertThat(attempts).containsExactly(0L, 4L, 14L, 34L, 64L, 94L);
        assertThat(task.completion().toCompletableFuture()).isCompleted();
        assertThat(task.cancel()).isFalse();
        assertThat(lines()).containsExactly(
                "WARNING [UltiTools-API] Stake recovery of Trade failed, next attempt in 5s +trace",
                "WARNING [UltiTools-API] Stake recovery of Trade failed 2 times in a row, next attempt in 10s: "
                        + "java.lang.IllegalStateException: refused 2",
                "WARNING [UltiTools-API] Stake recovery of Trade failed 3 times in a row, next attempt in 20s: "
                        + "java.lang.IllegalStateException: refused 3",
                "WARNING [UltiTools-API] Stake recovery of Trade failed 4 times in a row, next attempt in 30s: "
                        + "java.lang.IllegalStateException: refused 4",
                "WARNING [UltiTools-API] Stake recovery of Trade failed 5 times in a row, next attempt in 30s: "
                        + "java.lang.IllegalStateException: refused 5",
                "INFO [UltiTools-API] Stake recovery of Trade works again after 5 failed attempts");
        assertThat(engine.warnings()).isEmpty();
    }

    @Test
    void aRepeatingTaskReturnsToItsPeriodAndLogsTheNextOutageAnew() {
        RetryingTask task = RetryingTask.repeating(scheduler, "Balance sync", FIRST, MAX,
                failing(n -> n == 2 || n == 3 || n == 6));
        seconds(45);
        assertThat(attempts).containsExactly(0L, 4L, 9L, 19L, 24L, 29L, 34L, 39L, 44L);
        assertThat(records).extracting(record -> record.getThrown() != null)
                .containsExactly(true, false, false, true, false);
        assertThat(records).extracting(LogRecord::getLevel)
                .containsExactly(Level.WARNING, Level.WARNING, Level.INFO, Level.WARNING, Level.INFO);
        assertThat(task.completion().toCompletableFuture()).isNotDone();
    }

    @Test
    void successFromTheStartLogsNothing() {
        RetryingTask.untilSuccess(scheduler, "Stake recovery", FIRST, MAX, failing(n -> false));
        seconds(20);
        assertThat(attempts).hasSize(1);
        assertThat(records).isEmpty();
    }

    @Test
    void anErrorIsRetriedLikeAnException() {
        RetryingTask.untilSuccess(scheduler, "Stake recovery", FIRST, MAX, () -> {
            attempts.add(now);
            if (attempts.size() == 1) {
                throw new AssertionError("first");
            }
        });
        seconds(10);
        assertThat(attempts).hasSize(2);
    }

    @Test
    void cancelDropsTheWaitingAttempt() {
        RetryingTask task = RetryingTask.untilSuccess(scheduler, "Stake recovery", FIRST, MAX, failing(n -> true));
        seconds(2);
        assertThat(task.cancel()).isTrue();
        assertThat(task.cancel()).isFalse();
        seconds(60);
        assertThat(attempts).hasSize(1);
        assertThat(task.completion().toCompletableFuture()).isCompletedExceptionally();
    }

    @Test
    void cancelFromTheTaskReportsThatNoAttemptFollows() {
        AtomicReference<RetryingTask> task = new AtomicReference<>();
        task.set(RetryingTask.repeating(scheduler, "Balance sync", FIRST, MAX, () -> {
            attempts.add(now);
            task.get().cancel();
            throw new IllegalStateException("late");
        }));
        seconds(60);
        assertThat(attempts).hasSize(1);
        assertThat(lines()).containsExactly(
                "WARNING [UltiTools-API] Balance sync of Trade failed, stopped, no further attempt +trace");
    }

    @Test
    void unloadStopsAWaitingAttemptAndRefusesANewTask() {
        RetryingTask task = RetryingTask.repeating(scheduler, "Balance sync", FIRST, MAX, failing(n -> true));
        seconds(2);
        CompletableFuture<Void> completion = task.completion().toCompletableFuture();
        assertThat(completion).isNotDone();
        engine.unload("Trade");
        assertThat(completion).isCompletedExceptionally();
        seconds(60);
        assertThat(attempts).hasSize(1);
        assertThatThrownBy(() -> RetryingTask.repeating(scheduler, "Balance sync", FIRST, MAX, () -> { }))
                .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void unloadDuringAnAttemptEndsItWithoutASuccessor() {
        RetryingTask task = RetryingTask.repeating(scheduler, "Balance sync", FIRST, MAX, () -> {
            attempts.add(now);
            engine.unload("Trade");
        });
        seconds(60);
        assertThat(attempts).hasSize(1);
        assertThat(task.completion().toCompletableFuture()).isCompletedExceptionally();
        assertThat(records).isEmpty();
    }

    @Test
    void refusesDelaysThatAreNotPositiveOrOutOfOrder() {
        for (Duration first : List.of(Duration.ZERO, Duration.ofSeconds(-1), MAX.plusSeconds(1))) {
            assertThatThrownBy(() -> RetryingTask.untilSuccess(scheduler, "Stake recovery", first, MAX, () -> { }))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
