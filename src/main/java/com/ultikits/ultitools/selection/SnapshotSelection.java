package com.ultikits.ultitools.selection;

import java.util.function.Predicate;

import org.jetbrains.annotations.ApiStatus;

/**
 * A selection whose membership was fixed when {@link Selection#snapshot()} ran.
 *
 * <p>Snapshot operations never query Bukkit, so they may be used from any thread. Only the
 * captured element references are safe to read; the elements themselves are live server objects
 * and may have changed state or been removed since the snapshot was taken. Predicates and actions
 * supplied to a snapshot still run on the calling thread, so accessing Bukkit from them is the
 * caller's responsibility.
 *
 * @param <T> element type
 * @since 7.6.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface SnapshotSelection<T> extends Selection<T> {

    /**
     * Appends a filter stage over the fixed result set.
     *
     * @param predicate filter predicate
     * @return a snapshot selection with this stage appended
     */
    @Override
    SnapshotSelection<T> filter(Predicate<? super T> predicate);

    /**
     * Appends a limit stage over the fixed result set.
     *
     * @param count maximum number of elements to pass this stage
     * @return a snapshot selection with this stage appended
     */
    @Override
    SnapshotSelection<T> limit(int count);

    /**
     * Returns a fixed single selection for the first captured element, or an empty single
     * selection when the snapshot is empty.
     *
     * @return a fixed single selection containing zero or one element
     */
    @Override
    SingleSelection<T> first();

    /**
     * Returns this snapshot.
     *
     * @return this selection
     */
    @Override
    SnapshotSelection<T> snapshot();
}
