package com.ultikits.ultitools.signal;

import org.jetbrains.annotations.ApiStatus;

/**
 * Handle for one active {@link Signal} subscription.
 *
 * <p>Unsubscribing is idempotent. A handle that is already inactive ignores further
 * {@link #unsubscribe()} calls. Unsubscribing from inside a callback stops later values but does
 * not interrupt the callback that is already running.
 *
 * <p>{@link #close()} is an alias of {@link #unsubscribe()} so a subscription can be released with
 * try-with-resources:
 * <pre>{@code
 * try (SignalSubscription ignored = health.subscribe(value -> ...)) {
 *     // ...
 * }
 * }</pre>
 *
 * @since 7.7.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface SignalSubscription extends AutoCloseable {

    /**
     * Returns whether this subscription still accepts values.
     *
     * @return {@code true} while no unsubscribe has taken effect
     */
    boolean isActive();

    /**
     * Stops future deliveries. The call is idempotent and may be made from any thread, including
     * from inside a subscriber callback.
     */
    void unsubscribe();

    /**
     * Releases this subscription. Equivalent to {@link #unsubscribe()}.
     */
    @Override
    default void close() {
        unsubscribe();
    }
}
