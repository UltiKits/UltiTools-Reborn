package com.ultikits.ultitools.testkit.time;

import java.lang.reflect.InvocationTargetException;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.manager.TaskManager;
import com.ultikits.ultitools.testkit.internal.InProcessDiagnostic;

/**
 * Experimental driver for the MockBukkit tick clock, not Paper's wall clock.
 *
 * <p>As of 7.10.0, the {@link java.time.Clock} that the framework provides for injection follows these ticks in an
 * in-process test: it starts at the system time of the server start and moves 50 ms per tick. A {@code Clock} declared
 * by a module or external plugin replaces it there and is not moved, and neither is {@code System.currentTimeMillis()}.
 */
@ApiStatus.Experimental
public final class TestTime {
    private static final Duration TICK = Duration.ofMillis(50);

    private final ServerMock server;

    /** @param server the running MockBukkit server, for example the one injected by the test kit */
    public TestTime(ServerMock server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    /**
     * Advances exactly {@code ticks} on the server thread. Synchronous tick callbacks finish before
     * this method returns. This neither waits for async callbacks nor advances the system clock.
     * This clock primitive does not validate a schedule; use {@link #advanceTicksFor(long, Scheduled)}
     * when asserting an annotated schedule.
     *
     * @param ticks non-negative number of ticks
     */
    public void advanceTicks(long ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
        server.getScheduler().performTicks(ticks);
    }

    /**
     * Advances the MockBukkit clock like {@link #advanceTicks(long)}, without checking a schedule.
     *
     * @param duration a non-negative, exact multiple of 50 ms (20 ticks per second)
     */
    public void advance(Duration duration) {
        Objects.requireNonNull(duration, "duration");
        long ticks = duration.dividedBy(TICK);
        if (duration.isNegative() || !duration.equals(TICK.multipliedBy(ticks))) {
            throw new IllegalArgumentException("duration must be a non-negative whole number of 50 ms ticks");
        }
        advanceTicks(ticks);
    }

    /**
     * Advances ticks for a specific annotated method, refusing literal async schedules up front.
     * Config-bound async methods have a tick-based trigger, but their bodies still run asynchronously.
     *
     * @param ticks non-negative number of ticks
     * @param schedule the method's {@link Scheduled} annotation
     */
    public void advanceTicksFor(long ticks, Scheduled schedule) {
        requireTickSchedule(schedule);
        advanceTicks(ticks);
    }

    /**
     * Advances ticks and waits for a fresh completion signal, refusing literal async schedules first.
     * See {@link #advanceTicksAndAwait(long, CompletionStage, Duration)} for the wait contract.
     *
     * @param ticks non-negative number of ticks
     * @param schedule the method's {@link Scheduled} annotation
     * @param completion signal for the work under test
     * @param timeout positive wall-clock limit on the wait after advancing ticks
     */
    public void advanceTicksAndAwait(long ticks, Scheduled schedule, CompletionStage<?> completion, Duration timeout) {
        requireTickSchedule(schedule);
        advanceTicksAndAwait(ticks, completion, timeout);
    }

    /**
     * Advances exactly {@code ticks}, then waits for a completion signal for async work due in that
     * interval. Signal from the callback after the work being asserted is done. The signal must
     * not depend on future ticks: this method will not advance any while waiting. For successive
     * async fires, use a fresh signal and advance to each fire separately. An already completed
     * signal is rejected before any ticks advance. This clock primitive does not validate a schedule;
     * use {@link #advanceTicksAndAwait(long, Scheduled, CompletionStage, Duration)} for an annotated method.
     * On timeout, any asynchronous {@code @Scheduled} failures logged by the framework during this
     * call are attached as diagnostic context, not attributed to the particular completion signal.
     *
     * @param ticks non-negative number of ticks
     * @param completion signal for the work under test, not the scheduler's global queue
     * @param timeout positive wall-clock limit on the wait after advancing ticks
     */
    public void advanceTicksAndAwait(long ticks, CompletionStage<?> completion, Duration timeout) {
        var future = Objects.requireNonNull(completion, "completion").toCompletableFuture();
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        long timeoutNanos = timeout.toNanos();
        if (future.isDone()) {
            throw new IllegalArgumentException("completion is already complete; pass a fresh signal for this interval");
        }
        try (var failures = new ScheduledFailures(server)) {
            advanceTicks(ticks);
            // MockBukkit's global wait advances extra ticks and cancels repeating tasks.
            try {
                future.get(timeoutNanos, TimeUnit.NANOSECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while awaiting async work after advancing " + ticks + " ticks", interrupted);
            } catch (TimeoutException timedOut) {
                String message = "Async work did not signal completion within " + timeout + " after advancing " + ticks + " ticks";
                throw failures.timeout(message, timedOut);
            } catch (ExecutionException failed) {
                throw new AssertionError("Async work failed after advancing " + ticks + " ticks", failed.getCause());
            }
        }
    }

    /**
     * Alternates between advancing one tick and giving other threads a moment, until {@code stage}
     * completes. Use it for work that runs in the background and returns to the server thread, where
     * a single advance would run too early. No tick is advanced once the stage is complete, so a stage
     * that is already complete returns at once.
     *
     * <p>How many ticks pass depends on how long the background work takes. They pass faster than on
     * a server, so other scheduled work, game timeouts included, may also run. To assert an exact tick
     * use {@link #advanceTicks(long)}, and for async work due at a known tick
     * {@link #advanceTicksAndAwait(long, CompletionStage, Duration)}. On timeout the assertion includes
     * asynchronous {@code @Scheduled} failures the framework logged during this call.
     *
     * @param stage the work under test
     * @param timeout positive wall-clock limit
     * @param <T> the result type
     * @return the stage's result
     * @throws AssertionError if the stage fails, is cancelled or does not complete in time
     * @since 7.10.0
     */
    public <T> T advanceUntil(CompletionStage<T> stage, Duration timeout) {
        var future = Objects.requireNonNull(stage, "stage").toCompletableFuture();
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        long timeoutNanos = timeout.toNanos();
        long ticks = 0;
        long start = System.nanoTime();
        try (var failures = new ScheduledFailures(server)) {
            while (true) {
                if (!future.isDone()) {
                    advanceTicks(1);
                    ticks++;
                }
                try {
                    return future.get(1, TimeUnit.MILLISECONDS);
                } catch (TimeoutException pending) {
                    if (System.nanoTime() - start >= timeoutNanos) {
                        throw failures.timeout("Work did not complete within " + timeout + " while advancing " + ticks
                                + " ticks", pending);
                    }
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while advancing ticks until the work completed", interrupted);
        } catch (CancellationException cancelled) {
            throw new AssertionError("Work was cancelled after advancing " + ticks + " ticks", cancelled);
        } catch (ExecutionException failed) {
            throw new AssertionError("Work failed after advancing " + ticks + " ticks", failed.getCause());
        }
    }

    private static final class ScheduledFailures extends Handler implements AutoCloseable {
        private final ServerMock server;
        private final Logger logger;
        private final ConcurrentLinkedQueue<Throwable> observed = new ConcurrentLinkedQueue<>();

        private ScheduledFailures(ServerMock server) {
            this.server = server;
            logger = server.getLogger();
            logger.addHandler(this);
        }

        @Override
        public void publish(LogRecord record) {
            if (TaskManager.class.getName().equals(record.getSourceClassName())
                    && record.getThrown() instanceof InvocationTargetException invocation
                    && invocation.getCause() != null && !server.isPrimaryThread()) {
                observed.add(invocation.getCause());
            }
        }

        private AssertionError timeout(String message, TimeoutException timeout) {
            var failures = List.copyOf(observed);
            if (failures.isEmpty()) {
                return new AssertionError(message, timeout);
            }
            Throwable first = failures.getFirst();
            var error = new AssertionError(message + "; async @Scheduled failure observed: " + first, first);
            error.addSuppressed(timeout);
            failures.stream().skip(1).forEach(error::addSuppressed);
            return error;
        }

        @Override
        public void flush() {
            // Records are captured synchronously in memory; there is no output to flush.
        }

        @Override
        public void close() {
            logger.removeHandler(this);
        }
    }

    private static void requireTickSchedule(Scheduled schedule) {
        Objects.requireNonNull(schedule, "schedule");
        // For a registered task, ConfigBindings.isBound requires at least one of these keys.
        if (schedule.async() && schedule.delayKey().isEmpty() && schedule.periodKey().isEmpty()
                && schedule.enabledKey().isEmpty()) {
            throw new IllegalArgumentException(InProcessDiagnostic.WALL_CLOCK_SCHEDULE.message(
                    "Literal async @Scheduled delays and periods use wall-clock time on Paper. No ticks were advanced."));
        }
    }
}
