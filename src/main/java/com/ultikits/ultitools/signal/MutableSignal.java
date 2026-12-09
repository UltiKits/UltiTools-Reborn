package com.ultikits.ultitools.signal;

import java.util.function.UnaryOperator;

import org.jetbrains.annotations.ApiStatus;

/**
 * A {@link Signal} whose value can be changed.
 *
 * <p>Create one with {@link Signal#mutable(Object)}. A mutable signal is also a {@link Signal};
 * return that supertype to expose a read-only view.
 *
 * <p>A change is a value that is not {@link java.util.Objects#equals(Object) equal} to the current
 * value. Setting an equal value and updating to an equal value notify nobody. The new value is
 * visible through {@link #get()} before any callback for it runs.
 *
 * <p>This interface is not intended to be implemented outside this framework.
 *
 * @param <T> value type
 * @since 7.7.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface MutableSignal<T> extends Signal<T> {

    /**
     * Replaces the current value.
     *
     * <p>Setting a value equal to the current value is a no-op. Otherwise the value becomes visible
     * through {@link #get()} immediately, and subscribers are notified synchronously unless
     * another thread is already delivering an update for this signal; in that case the new value
     * is queued for the active dispatcher. A callback never runs recursively on the setting thread
     * as a result of setting the same signal.
     *
     * @param value new value; must not be {@code null}
     * @throws NullPointerException if {@code value} is {@code null}
     */
    void set(T value);

    /**
     * Atomically replaces the current value with the result of {@code updater}.
     *
     * <p>The updater receives the current value and its result becomes the new value. Updating to
     * an equal value is a no-op. Under concurrent updates the updater may run more than once for
     * the same observed value before its result is accepted, so it must be pure and side-effect
     * free.
     *
     * @param updater function producing the new value; must not be {@code null}
     * @throws NullPointerException if {@code updater} or its result is {@code null}
     */
    void update(UnaryOperator<T> updater);
}
