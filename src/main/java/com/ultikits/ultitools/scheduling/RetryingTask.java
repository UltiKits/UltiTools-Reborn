package com.ultikits.ultitools.scheduling;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jetbrains.annotations.Nullable;

/**
 * Background work that is tried again after a failure, with growing delays and without repeating the
 * same stack trace, for example while the database is unavailable:
 *
 * <pre>{@code
 * RetryingTask.untilSuccess(scheduler, "Stake recovery", Duration.ofSeconds(5), Duration.ofMinutes(5),
 *         this::recoverStakes);
 * RetryingTask.repeating(scheduler, "Balance sync", Duration.ofMinutes(1), Duration.ofMinutes(30),
 *         this::syncBalances);
 * }</pre>
 *
 * <p><b>Only for work that can safely run twice.</b> An attempt that failed may already have done part
 * of its work, and the next attempt starts from the beginning. Do not use it for a step such as a
 * payment that must happen once, unless the task first checks what has already been done.
 *
 * <p>An attempt fails when the task throws. Work that the task only starts, such as a future it does
 * not wait for, is not observed. Attempts run on {@link Scheduler#async()}, never on the server thread,
 * and never overlap. After a failure the next attempt follows after the first delay, and each further
 * failure in a row doubles the delay up to the maximum.
 *
 * <p>All log lines name the task and the scheduler's owner. The first failure in a row is a WARNING with
 * the full stack trace, each following one is a WARNING of one line, and the first success after that is
 * one INFO line. When work is done for many players, one failing player skips those after it; handle each
 * separately, for example with {@link BatchRun}.
 *
 * <p>Unloading the module or disconnecting the external plugin that owns the scheduler stops it: a
 * waiting attempt never starts, and a running one finishes without a successor. Works with the injected
 * {@link Scheduler} of a module and of a connected external plugin alike. Methods may be called from any
 * thread.
 *
 * @since 7.10.0
 */
public final class RetryingTask {
    private static final Logger LOGGER = Logger.getLogger(RetryingTask.class.getName());

    private final Scheduler scheduler;
    private final String label;
    private final Duration firstDelay;
    private final Duration maxDelay;
    private final boolean repeating;
    private final Runnable task;
    private final CompletableFuture<Void> done = new CompletableFuture<>();
    private @Nullable TaskHandle waiting;
    // Only the attempt in progress uses these; submitting the next attempt hands them over.
    private Duration nextDelay;
    private int failures;

    private RetryingTask(Scheduler scheduler, String name, Duration firstDelay, Duration maxDelay,
            boolean repeating, Runnable task) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.label = "[UltiTools-API] " + Objects.requireNonNull(name, "name") + " of " + scheduler.owner();
        this.firstDelay = Objects.requireNonNull(firstDelay, "firstDelay");
        this.maxDelay = Objects.requireNonNull(maxDelay, "maxDelay");
        this.repeating = repeating;
        this.task = Objects.requireNonNull(task, "task");
        this.nextDelay = firstDelay;
        if (firstDelay.isNegative() || firstDelay.isZero() || maxDelay.compareTo(firstDelay) < 0) {
            throw new IllegalArgumentException(
                    "The first delay must be positive and not longer than the maximum: " + firstDelay + ", " + maxDelay);
        }
    }

    /**
     * Tries the task at once and then again after each failure, until it succeeds once.
     *
     * @param name what the task does, for the log
     * @param firstDelay the delay after the first failure
     * @param maxDelay the longest delay between two attempts
     * @throws IllegalArgumentException if the first delay is not positive or is longer than the maximum
     * @throws RejectedExecutionException if the owner is already unloaded
     */
    public static RetryingTask untilSuccess(Scheduler scheduler, String name, Duration firstDelay,
            Duration maxDelay, Runnable task) {
        return start(new RetryingTask(scheduler, name, firstDelay, maxDelay, false, task));
    }

    /**
     * Runs the task at once and then again and again, waiting {@code period} after the end of each
     * successful run. Failures in a row stretch that delay up to the maximum; a success restores it.
     *
     * @param name what the task does, for the log
     * @param period the delay after a successful run and after the first failure
     * @param maxDelay the longest delay between two attempts
     * @throws IllegalArgumentException if the period is not positive or is longer than the maximum
     * @throws RejectedExecutionException if the owner is already unloaded
     */
    public static RetryingTask repeating(Scheduler scheduler, String name, Duration period, Duration maxDelay,
            Runnable task) {
        return start(new RetryingTask(scheduler, name, period, maxDelay, true, task));
    }

    private static RetryingTask start(RetryingTask retrying) {
        retrying.submit(Duration.ZERO);
        return retrying;
    }

    private void attempt() {
        try {
            task.run();
        } catch (Throwable failure) { // NOPMD - every failure of the task is retried
            failed(failure);
            return;
        }
        if (failures > 0) {
            LOGGER.log(Level.INFO, "{0} works again after {1} failed attempts", new Object[] {label, failures});
        }
        failures = 0;
        nextDelay = firstDelay;
        if (repeating) {
            submitUnlessStopped(firstDelay);
        } else {
            done.complete(null);
        }
    }

    private void failed(Throwable failure) {
        int count = ++failures;
        Duration delay = nextDelay;
        nextDelay = delay.compareTo(maxDelay.dividedBy(2)) > 0 ? maxDelay : delay.multipliedBy(2);
        // Submit first, so that the line tells whether another attempt really follows.
        String next = submitUnlessStopped(delay)
                ? "next attempt in " + delay.toString().substring(2).toLowerCase(Locale.ROOT)
                : "stopped, no further attempt";
        if (count == 1) {
            LOGGER.log(Level.WARNING, failure, () -> label + " failed, " + next);
        } else {
            LOGGER.log(Level.WARNING, "{0} failed {1} times in a row, {2}: {3}",
                    new Object[] {label, count, next, failure.toString().replaceAll("\\R", " ")});
        }
    }

    private boolean submitUnlessStopped(Duration delay) {
        try {
            return submit(delay);
        } catch (RejectedExecutionException | IllegalPluginAccessException stopped) {
            cancel();
            return false;
        }
    }

    private boolean submit(Duration delay) {
        TaskHandle next;
        // The next attempt can start before runLater returns; its own submission waits for this one.
        synchronized (this) {
            if (done.isDone()) {
                return false;
            }
            next = scheduler.async().runLater(delay, this::attempt);
            waiting = next;
        }
        next.completion().whenComplete((ignored, failure) -> {
            if (next.state() == TaskState.CANCELLED) {
                cancel(); // The owner was unloaded.
            }
        });
        return true;
    }

    /**
     * Stops trying. A waiting attempt never starts; a running one finishes, and its failure is still
     * logged. The task may call this.
     *
     * @return {@code true} only for the call that stopped it
     */
    public boolean cancel() {
        boolean stopped = done.completeExceptionally(new CancellationException(label + " cancelled"));
        synchronized (this) {
            if (waiting != null) {
                waiting.cancel();
            }
        }
        return stopped;
    }

    /**
     * Completes when no further attempt will follow: normally after the successful attempt of
     * {@link #untilSuccess}, or exceptionally with {@link CancellationException} after {@link #cancel()} or
     * an owner unload. A failed attempt does not complete it, and a repeating task never completes normally.
     * Non-async dependent actions run on the completing thread, which is usually an async one. Callers
     * cannot stop the task through this stage.
     */
    public CompletionStage<Void> completion() {
        return done.minimalCompletionStage();
    }
}
