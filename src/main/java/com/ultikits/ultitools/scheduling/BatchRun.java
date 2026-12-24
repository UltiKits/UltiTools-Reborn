package com.ultikits.ultitools.scheduling;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * Works through a list a few items per tick, so that a large job does not freeze the server:
 *
 * <pre>{@code
 * BatchRun<UUID> removal = BatchRun.start(scheduler.global(), entityIds, 50, this::removeIfStillUnwanted);
 * removal.completion().thenRun(() -> announce(removal.processed()));
 * }</pre>
 *
 * <p><b>Check again.</b> The list is copied at the start and items wait for their turn, so what was
 * true when the list was built can have changed: an entity may be gone, or a player may have named it
 * and it must now be kept. Pass ids rather than live objects, and let the action look up the item and
 * repeat every check before it acts.
 *
 * <p>A failing item does not stop the others. The first failure is logged by the scheduler with the
 * owner's name and its stack trace. Later ones are only counted in {@link #failed()}; catch them in
 * the action if each one matters.
 *
 * <p>Unloading the module or disconnecting the external plugin that owns the scheduler stops the run
 * before its next item. On an entity context, the removal of the entity stops it too. Works with the
 * injected {@link Scheduler} of a module and of a connected external plugin alike. The methods of a
 * started run may be called from any thread.
 *
 * @param <T> the item type
 * @since 7.10.0
 */
public final class BatchRun<T> {
    private final List<T> items;
    private final int batchSize;
    private final Consumer<? super T> action;
    private final AtomicInteger processed = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private final CompletableFuture<Void> done = new CompletableFuture<>();

    private BatchRun(Collection<? extends T> items, int batchSize, Consumer<? super T> action) {
        this.items = List.copyOf(items);
        this.batchSize = batchSize;
        this.action = Objects.requireNonNull(action, "action");
    }

    /**
     * Starts working through the items in their iteration order, on the next tick at the earliest.
     * Each tick handles at most {@code batchSize} items; on the async context a new batch starts about
     * every 50 ms. Batches never overlap. An empty collection completes without calling the action.
     *
     * @throws IllegalArgumentException if {@code batchSize} is less than one
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     */
    public static <T> BatchRun<T> start(TaskContext context, Collection<? extends T> items, int batchSize,
            Consumer<? super T> action) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(items, "items");
        if (batchSize < 1) {
            throw new IllegalArgumentException("batchSize must be at least 1");
        }
        BatchRun<T> run = new BatchRun<>(items, batchSize, action);
        TaskHandle handle = context.runRepeating(Duration.ZERO, Ticks.TICK, ignored -> run.runBatch());
        handle.completion().whenComplete((ignored, failure) -> run.done.completeExceptionally(
                failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure));
        run.done.whenComplete((ignored, failure) -> handle.cancel());
        return run;
    }

    /** Synchronized because runs of a repeating async task may overlap. */
    private synchronized void runBatch() {
        try {
            for (int handled = 0; handled < batchSize && processed.get() < items.size() && isRunning(); handled++) {
                T item = items.get(processed.getAndIncrement());
                try {
                    action.accept(item);
                } catch (Throwable failure) { // NOPMD - one failing item must not stop the others
                    if (failed.getAndIncrement() == 0) {
                        throw failure; // The scheduler logs it with the owner's name; the next tick goes on.
                    }
                }
            }
        } finally {
            if (processed.get() == items.size()) {
                done.complete(null);
            }
        }
    }

    /** Returns the number of items this run was started with. */
    public int total() {
        return items.size();
    }

    /** Returns how many items have been handed to the action so far, including failed ones. */
    public int processed() {
        return processed.get();
    }

    /** Returns how many items the action has thrown for so far. */
    public int failed() {
        return failed.get();
    }

    /** Returns whether the run has neither finished nor been stopped, for "already running" checks. */
    public boolean isRunning() {
        return !done.isDone();
    }

    /**
     * Stops before the next item; an item being handled is not interrupted. The action may call this.
     *
     * @return {@code true} only for the call that stopped a run that was still going
     */
    public boolean cancel() {
        return done.completeExceptionally(new CancellationException("Batch run cancelled"));
    }

    /**
     * Completes normally once every item has been handed to the action, even if some failed. That
     * happens inside the context, so non-async dependent actions added before then run there, for example
     * on the server thread. Completes exceptionally with {@link CancellationException} after
     * {@link #cancel()} or an owner unload, or with {@link TaskRetiredException} when the entity of an
     * entity context is removed. Callers cannot complete or stop the run through this stage.
     */
    public CompletionStage<Void> completion() {
        return done.minimalCompletionStage();
    }
}
