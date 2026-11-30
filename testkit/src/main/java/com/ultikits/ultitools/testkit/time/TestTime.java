package com.ultikits.ultitools.testkit.time;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.jetbrains.annotations.ApiStatus;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Scheduled;

/** Experimental driver for the MockBukkit tick clock, not Paper's wall clock. */
@ApiStatus.Experimental
public final class TestTime {
    private static final Duration TICK = Duration.ofMillis(50);
    private static final String WALL_CLOCK = "ULTI-TEST-INPROC-013";

    private final ServerMock server;

    /** @param server the running MockBukkit server, for example the one injected by the test kit */
    public TestTime(ServerMock server) {
        this.server = Objects.requireNonNull(server, "server");
    }

    /**
     * Advances exactly {@code ticks} on the server thread. Synchronous tick callbacks finish before
     * this method returns. This neither waits for async callbacks nor advances wall-clock time.
     *
     * @param ticks non-negative number of ticks
     */
    public void advanceTicks(long ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must not be negative");
        }
        server.getScheduler().performTicks(ticks);
    }

    /** @param duration a non-negative, exact multiple of 50 ms (20 ticks per second) */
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
        Objects.requireNonNull(schedule, "schedule");
        if (schedule.async() && schedule.delayKey().isEmpty() && schedule.periodKey().isEmpty()) {
            throw new IllegalArgumentException("[" + WALL_CLOCK + "] Literal async @Scheduled delays and periods "
                    + "use wall-clock time on Paper. Tick advancement cannot verify them. "
                    + "See errors/" + WALL_CLOCK + ".md.");
        }
        advanceTicks(ticks);
    }

    /**
     * Advances exactly {@code ticks}, then waits for a completion signal for async work due in that
     * interval. Signal from the callback after the work being asserted is done. The signal must
     * not depend on future ticks: this method will not advance any while waiting. For successive
     * async fires, use a fresh signal and advance to each fire separately.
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
        advanceTicks(ticks);
        // MockBukkit's global wait advances extra ticks and cancels repeating tasks.
        try {
            future.get(timeoutNanos, TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while awaiting async work after advancing " + ticks + " ticks", e);
        } catch (TimeoutException e) {
            throw new AssertionError("Async work did not signal completion within " + timeout
                    + " after advancing " + ticks + " ticks", e);
        } catch (ExecutionException e) {
            throw new AssertionError("Async work failed after advancing " + ticks + " ticks", e.getCause());
        }
    }
}
