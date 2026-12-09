package com.ultikits.ultitools.selection;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.selection.internal.EmptySelection;

/**
 * A lazily evaluated group of server objects with a uniform set of terminal operations.
 *
 * <p>Operations are split into two groups:
 * <ul>
 *   <li>{@link #filter(Predicate)}, {@link #limit(int)}, {@link #first()} and
 *       {@link #snapshot()} describe or freeze a selection;</li>
 *   <li>{@link #forEach(Consumer)}, {@link #toList()}, {@link #count()} and {@link #exists()}
 *       execute it.</li>
 * </ul>
 *
 * <p><b>Order matters.</b> {@code filter} and {@code limit} stages are applied in call order:
 * <pre>{@code
 * // Takes the first five online players, then keeps the VIPs among them.
 * Players.online().limit(5).filter(player -> player.hasPermission("vip")).toList();
 *
 * // Keeps all VIPs, then takes the first five.
 * Players.online().filter(player -> player.hasPermission("vip")).limit(5).toList();
 * }</pre>
 *
 * <p><b>Live selections re-query on every terminal operation.</b> A selection returned by
 * {@link Players}, {@link Entities} or {@link Chunks} is live. Call {@link #snapshot()}
 * to freeze the current result set, or {@link #first()} to freeze a single element. The result
 * order of each query is documented on the factory that creates it.
 *
 * <p><b>Threading.</b> Terminal operations on a live selection must be called on the thread that
 * owns the queried worlds and entities; on Paper this is the server thread. They throw
 * {@link IllegalStateException} otherwise. Snapshot and single selections capture references
 * that may be read from any thread, but the referenced Bukkit objects are still live. Operations
 * that resolve the current object through a {@link Handle} follow the live threading contract.
 *
 * <p>Required arguments reject {@code null} with a {@link NullPointerException} naming the
 * parameter. A negative {@code limit} is rejected with {@link IllegalArgumentException}.
 * Exceptions thrown by predicates and consumers propagate to the caller unchanged; partially
 * applied side effects are not rolled back.
 *
 * <p>This interface is not intended to be implemented outside this framework.
 *
 * @param <T> element type
 * @since 7.6.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface Selection<T> {

    /**
     * Appends a filter stage. On live and snapshot selections the predicate is evaluated on each
     * execution, so a live selection re-evaluates it after the server state changes. A
     * {@link SingleSelection} evaluates it immediately when this method is called, if present.
     *
     * @param predicate filter predicate
     * @return the selection with the filter applied on execution or, for a single selection, now
     * @throws NullPointerException if {@code predicate} is {@code null}
     */
    Selection<T> filter(Predicate<? super T> predicate);

    /**
     * Applies a limit to the elements that reach it in the current pipeline order. On live and
     * snapshot selections the limit is applied on each execution. A {@link SingleSelection}
     * applies it immediately, when this method is called.
     *
     * @param count maximum number of elements to pass this stage; zero is allowed
     * @return the selection limited on execution or, for a single selection, now
     * @throws IllegalArgumentException if {@code count} is negative
     */
    Selection<T> limit(int count);

    /**
     * Freezes the first element of the current query result, or an empty single selection when
     * the result is empty.
     *
     * <p>For a live selection this queries immediately and must be called on the thread that owns
     * the queried worlds and entities; on Paper this is the server thread.
     * For a snapshot selection it reads the already captured result and may be called from any
     * thread. The returned single selection is always fixed: later server changes do not change
     * its presence or element reference, and its own {@code filter} and {@code limit} are
     * evaluated once when called (see {@link SingleSelection#filter(Predicate)}).
     *
     * @return a fixed single selection containing zero or one element
     * @throws IllegalStateException if this is a live selection and the server is not running or
     *                               the caller does not own the queried worlds and entities
     */
    SingleSelection<T> first();

    /**
     * Freezes the current query result.
     *
     * <p>For a live selection this queries immediately and must be called on the thread that owns
     * the queried worlds and entities; on Paper this is the server thread.
     * For a snapshot selection this returns the same snapshot. Later server changes do not change
     * the captured membership; the element objects themselves may still change state.
     *
     * @return a snapshot selection with the current result set
     * @throws IllegalStateException if this is a live selection and the server is not running or
     *                               the caller does not own the queried worlds and entities
     */
    Selection<T> snapshot();

    /**
     * Runs the action for every element produced by the current pipeline, in query order.
     *
     * @param action action to run
     * @throws NullPointerException  if {@code action} is {@code null}
     * @throws IllegalStateException if this is a live selection and the server is not running or
     *                               the caller does not own the queried worlds and entities
     */
    void forEach(Consumer<? super T> action);

    /**
     * Materializes the current pipeline into an immutable list.
     *
     * @return an immutable list in query order
     * @throws IllegalStateException if this is a live selection and the server is not running or
     *                               the caller does not own the queried worlds and entities
     */
    List<T> toList();

    /**
     * Counts the elements produced by the current pipeline.
     *
     * @return element count, never negative
     * @throws IllegalStateException if this is a live selection and the server is not running or
     *                               the caller does not own the queried worlds and entities
     */
    int count();

    /**
     * Returns whether the current pipeline produces at least one element. Implementations stop
     * as soon as a matching element is found.
     *
     * @return {@code true} when at least one element matches
     * @throws IllegalStateException if this is a live selection and the server is not running or
     *                               the caller does not own the queried worlds and entities
     */
    boolean exists();

    /**
     * Returns the shared empty selection. Its operations are no-ops that produce empty results
     * and it may be used from any thread.
     *
     * @param <T> element type
     * @return an empty selection
     */
    static <T> Selection<T> empty() {
        return EmptySelection.empty();
    }
}
