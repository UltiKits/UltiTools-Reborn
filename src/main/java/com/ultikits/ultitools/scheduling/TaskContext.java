package com.ultikits.ultitools.scheduling;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.jetbrains.annotations.ApiStatus;

/**
 * Submits tasks with one thread affinity. Also an {@link Executor} for future continuations,
 * such as {@code future.thenApplyAsync(fn, scheduler.global())}.
 *
 * <p>Delays and periods are {@link Duration}s, and the {@code long} overloads name the same delays as
 * whole ticks, one tick being {@link Ticks#TICK} (50 ms nominal). Tick contexts (global, region,
 * entity) round a duration up to whole ticks with {@link Ticks#ceil(Duration)} -- so such a delay
 * stretches when the server lags -- while a tick count is already exact; a zero delay means the next
 * tick, never the current one. The async context has no ticks at all: it runs on wall-clock time, so
 * there a tick is exactly 50 ms of delay that never stretches, and a task starts no earlier than its
 * delay after submission, on a thread that owns no tick context, but no upper bound is promised
 * beyond "eventually" (it depends on the server's async pool). An async task submitted with
 * {@link #run(Runnable)} may start on another thread before
 * {@code run} returns; that is still not inline. A {@linkplain Scheduler#serial(String) serial}
 * context uses the same wall-clock time, and its tasks also wait for their turn in the queue. Whether two executions of one repeating async task
 * can overlap is not specified in 7.0.
 *
 * <p>An {@link Error} thrown by a task body is handled as a task failure, as described by each
 * submission method. It does not escape the delivery callback. An {@code Error} thrown while
 * submitting the initial delivery instead propagates to the submitting caller.
 *
 * <p>On an entity that is permanently removed, run, runLater and runRepeating return a handle that is
 * already RETIRED (its completion fails with TaskRetiredException), supply returns a future already
 * failed with TaskRetiredException, and execute throws RejectedExecutionException.
 */
@ApiStatus.NonExtendable
public interface TaskContext extends Executor {
    /**
     * Runs once, never inline, even on the context's own thread; on tick contexts, on the next tick.
     * A thrown failure is logged exactly once at WARNING with the owner's name and original throwable;
     * the handle ends {@link TaskState#FAILED} and its completion fails with that throwable.
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     */
    TaskHandle run(Runnable task);

    /**
     * Runs once after a delay. Zero behaves as {@link #run(Runnable)}. Failure logging and exceptional
     * completion are the same as for {@code run}.
     * @throws IllegalArgumentException if the delay is negative
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     */
    TaskHandle runLater(Duration delay, Runnable task);

    /**
     * Runs after the initial delay and then at a fixed rate, not a fixed delay, until cancelled,
     * retired or unloaded. The next delivery is scheduled before running the current body, so the
     * period does not guarantee a minimum gap after the body finishes. A delayed execution can
     * shorten the interval between async starts. The consumer receives its own handle and may cancel
     * itself. A failure from one execution, including an {@link Error}, is logged with the owner's
     * name and does not stop repetition.
     * @throws IllegalArgumentException if the initial delay is negative, or the period is less than
     *         one tick for a tick context or not positive for async
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     */
    TaskHandle runRepeating(Duration initialDelay, Duration period, Consumer<? super TaskHandle> task);

    /**
     * Runs at the given tick delay, for callers that think in ticks.
     * Shorthand for {@code runLater(Ticks.of(ticks), task)}. The delay is already a whole number of
     * ticks, so a tick context has nothing to round; on the async context it is exactly
     * {@code ticks * 50 ms} of wall-clock time.
     * @throws IllegalArgumentException if {@code ticks} is negative
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     * @since 7.3.0
     */
    default TaskHandle runLater(long ticks, Runnable task) {
        Objects.requireNonNull(task, "task");
        return runLater(Ticks.of(ticks), task);
    }

    /**
     * Runs after no initial delay and then at the given period.
     * Shorthand for {@code runRepeating(Duration.ZERO, period, task)}.
     * @throws IllegalArgumentException if the period is invalid for this context
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     * @since 7.3.0
     */
    default TaskHandle runRepeating(Duration period, Consumer<? super TaskHandle> task) {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(task, "task");
        return runRepeating(Duration.ZERO, period, task);
    }

    /**
     * Runs after the given tick delay and then at the given tick period.
     * Shorthand for {@code runRepeating(Ticks.of(delayTicks), Ticks.of(periodTicks), task)}.
     * @throws IllegalArgumentException if either count is negative or the period is invalid for
     *         this context
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     * @since 7.3.0
     */
    default TaskHandle runRepeating(long delayTicks, long periodTicks, Consumer<? super TaskHandle> task) {
        Objects.requireNonNull(task, "task");
        return runRepeating(Ticks.of(delayTicks), Ticks.of(periodTicks), task);
    }

    /**
     * Runs {@code task} once (as {@link #run(Runnable)}) and completes the returned future with its
     * result, or exceptionally with what it threw, without logging the failure while the future can
     * still observe it. The future follows {@link CompletableFuture} rules:
     * cancelling it before it completes always succeeds. If the task has not started it then never runs;
     * if it has started it finishes, its result is discarded, and an exception it throws is logged once
     * as a WARNING with the owner's name, because no caller can observe it any more. An entity removed
     * before the start completes the future with {@link TaskRetiredException}.
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     */
    <T> CompletableFuture<T> supply(Supplier<? extends T> task);

    /**
     * Whether the calling thread owns this context right now, whether or not it is running inside a
     * task submitted through this API.
     *
     * <p>On Paper every tick context (global, every region, every entity) is owned by the server main
     * thread, so code on the main thread (an event listener, a command, a task) gets {@code true} and
     * every other thread gets {@code false}. Under Folia the answer follows region ownership. The async
     * context is owned by no thread and always answers {@code false}; a serial context answers
     * {@code true} only on the thread running its queue. To check that the caller is off
     * the tick threads use {@code !scheduler.global().isCurrentThread()}. For an entity that is already
     * removed the answer is unspecified.
     */
    boolean isCurrentThread();

    /**
     * Runs the command through {@link #run(Runnable)}, discarding its handle. A thrown failure is
     * logged exactly once at WARNING with the owner's name and original throwable.
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded or the
     *         entity is already removed
     */
    @Override
    void execute(Runnable command);
}
