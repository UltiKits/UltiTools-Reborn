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
 * <p><b>Object values.</b> When the value is an observable object, the signal holds a generated
 * proxy and observes its field changes. Mutating that proxy through an overridable method
 * publishes the same object reference; such a field change is a change even if
 * {@code Objects.equals} reports equality. Replacing the value prepares the new object and detaches
 * the old observed graph. See {@link Signal#mutable(Object)} for the class-shape requirements.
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
     * <p>If {@code value} is an observable object, it is prepared the same way as
     * {@link Signal#mutable(Object)}: a generated proxy is created, fields are copied, and
     * observable nested fields are wrapped. Mutating that proxy through an overridable method then
     * notifies subscribers even though the value reference is unchanged. Replacing an observed
     * value detaches the previous object graph.
     *
     * @param value new value; must not be {@code null}
     * @throws NullPointerException     if {@code value} is {@code null}
     * @throws IllegalArgumentException if {@code value} is a mutable custom object that cannot be
     *                                  proxied
     * @throws IllegalStateException    if the generated proxy cannot be created or its fields
     *                                  cannot be copied
     */
    void set(T value);

    /**
     * Atomically replaces the current value with the result of {@code updater}.
     *
     * <p>The updater receives the current value and its result becomes the new value. Updating to
     * an equal value is a no-op. Under concurrent updates the updater may run more than once for
     * the same observed value before its result is accepted.
     *
     * <p>For a plain value the updater must be side-effect free. For an observed object value it
     * may mutate the current proxy and return it; that mutation is published by the object
     * observer, and the returned reference does not replace the signal value. Because a retry can
     * run the updater again, object mutations must be repeat-safe or externally synchronized.
     *
     * @param updater function producing the new value; must not be {@code null}
     * @throws NullPointerException     if {@code updater} or its result is {@code null}
     * @throws IllegalArgumentException if the updater returns a mutable custom object that cannot
     *                                  be proxied
     * @throws IllegalStateException    if the generated proxy cannot be created or its fields
     *                                  cannot be copied
     */
    void update(UnaryOperator<T> updater);
}
