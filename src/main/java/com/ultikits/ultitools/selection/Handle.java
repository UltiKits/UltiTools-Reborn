package com.ultikits.ultitools.selection;

import java.util.Optional;
import java.util.function.Consumer;

import org.jetbrains.annotations.ApiStatus;

/**
 * A live reference to at most one server object, resolved by an identifier.
 *
 * <p>Unlike {@link SingleSelection}, a handle does not freeze an object reference. Each operation
 * that reads or modifies the object resolves the identifier again, so a player who reconnects
 * is visible through the same {@link PlayerHandle}. Those operations must be called on the
 * thread that owns the queried worlds and entities; on Paper this is the server thread. They
 * throw {@link IllegalStateException} otherwise.
 *
 * <p>When the object does not currently exist the handle is <em>absent</em>:
 * {@link #isPresent()} returns {@code false}, {@link #toOptional()} is empty and
 * {@link #ifPresent(Consumer)} does nothing. Property accessors and actions on an absent handle
 * throw {@link java.util.NoSuchElementException}; check {@link #isPresent()} or use
 * {@link #ifPresent(Consumer)} when absence is expected.
 *
 * <p>This interface is not intended to be implemented outside this framework.
 *
 * @param <T> resolved object type
 * @since 7.6.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface Handle<T> {

    /**
     * Returns whether the object currently exists and can be resolved.
     *
     * @return {@code true} when the object is available
     * @throws IllegalStateException if the caller does not own the queried worlds and entities,
     *                               or the server is not running
     */
    boolean isPresent();

    /**
     * Resolves the current object.
     *
     * @return the current object, or an empty optional when it is absent
     * @throws IllegalStateException if the caller does not own the queried worlds and entities,
     *                               or the server is not running
     */
    Optional<T> toOptional();

    /**
     * Runs the action when the object is present.
     *
     * @param action action to run
     * @throws NullPointerException if {@code action} is {@code null}
     * @throws IllegalStateException if the caller does not own the queried worlds and entities,
     *                               or the server is not running
     */
    void ifPresent(Consumer<? super T> action);
}
