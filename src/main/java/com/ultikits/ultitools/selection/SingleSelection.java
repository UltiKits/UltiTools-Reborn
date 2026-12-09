package com.ultikits.ultitools.selection;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jetbrains.annotations.ApiStatus;

/**
 * A fixed selection containing at most one element.
 *
 * <p>A single selection is a point-in-time reference, not a {@link Handle}. It is returned by
 * {@link Selection#first()} and does not re-resolve its element later. Use
 * {@link Players#of(java.util.UUID)} or {@link Entities#of(java.util.UUID)} when the object should
 * be resolved again on each access.
 *
 * <p>All operations read the fixed element reference and may be called from any thread.
 * {@link #filter(Predicate)} and {@link #limit(int)} are evaluated once, when they are called, and
 * return a new fixed single selection; later reads never run the predicate again. Methods
 * that return the element throw {@link java.util.NoSuchElementException} when the selection is
 * empty; {@link #isPresent()} and {@link #toOptional()} are the null-safe alternatives.
 *
 * @param <T> element type
 * @since 7.6.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface SingleSelection<T> extends SnapshotSelection<T> {

    /**
     * Returns whether an element is present.
     *
     * @return {@code true} when this selection contains one element
     */
    boolean isPresent();

    /**
     * Returns the element.
     *
     * @return the present element
     * @throws java.util.NoSuchElementException if this selection is empty
     */
    T get();

    /**
     * Returns the element or the fallback when this selection is empty.
     *
     * @param fallback value returned when the selection is empty
     * @return the element or {@code fallback}
     */
    T orElse(T fallback);

    /**
     * Returns the element.
     *
     * @return the present element
     * @throws java.util.NoSuchElementException if this selection is empty
     */
    T orElseThrow();

    /**
     * Returns the element as an {@link Optional}.
     *
     * @return the element, or an empty optional when this selection is empty
     */
    Optional<T> toOptional();

    /**
     * Runs the action when an element is present.
     *
     * @param action action to run
     * @throws NullPointerException if {@code action} is {@code null}
     */
    void ifPresent(Consumer<? super T> action);

    /**
     * Tests the fixed element now and returns a fixed result.
     *
     * <p>Unlike {@link Selection#filter(Predicate)} on live and snapshot selections, the predicate
     * runs exactly once, on the calling thread, when this method is called. The result does not
     * change when the state the predicate read changes later. Call this on the thread that may
     * safely evaluate the predicate.
     *
     * @param predicate filter predicate
     * @return this single selection when the element passes, otherwise an empty single selection
     * @throws NullPointerException if {@code predicate} is {@code null}
     */
    @Override
    SingleSelection<T> filter(Predicate<? super T> predicate);

    /**
     * Applies a limit to the fixed element now and returns a fixed result.
     *
     * @param count maximum number of elements to keep
     * @return this single selection when {@code count} is at least one, otherwise an empty single
     *         selection
     * @throws IllegalArgumentException if {@code count} is negative
     */
    @Override
    SingleSelection<T> limit(int count);

    /**
     * Returns this single selection.
     *
     * @return this selection
     */
    @Override
    SingleSelection<T> first();

    /**
     * Returns this single selection.
     *
     * @return this selection
     */
    @Override
    SingleSelection<T> snapshot();
}
