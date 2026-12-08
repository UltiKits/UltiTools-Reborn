package com.ultikits.ultitools.selection;

import java.util.function.Predicate;

import org.jetbrains.annotations.ApiStatus;

/**
 * A selection that re-runs its query every time a terminal operation executes.
 *
 * <p>Because every execution reads live Bukkit state, terminal operations must run on the Paper
 * server thread. Use {@link #snapshot()} or {@link #first()} on the server thread when the result
 * is needed later from another thread. The selection object itself may be created and stored on
 * any thread; only execution is thread-bound.
 *
 * <p>The element order of each execution is defined by the factory that created the selection.
 *
 * @param <T> element type
 * @since 7.3.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface LiveSelection<T> extends Selection<T> {

    /**
     * Appends a filter stage and keeps this selection live.
     *
     * @param predicate filter predicate
     * @return a live selection with this stage appended
     */
    @Override
    LiveSelection<T> filter(Predicate<? super T> predicate);

    /**
     * Appends a limit stage and keeps this selection live.
     *
     * @param count maximum number of elements to pass this stage
     * @return a live selection with this stage appended
     */
    @Override
    LiveSelection<T> limit(int count);

    /**
     * Queries now and freezes the first element. Requires the server thread.
     *
     * @return a fixed single selection containing zero or one element
     */
    @Override
    SingleSelection<T> first();

    /**
     * Queries now and freezes the result set. Requires the server thread.
     *
     * @return a fixed snapshot of the current result
     */
    @Override
    SnapshotSelection<T> snapshot();
}
