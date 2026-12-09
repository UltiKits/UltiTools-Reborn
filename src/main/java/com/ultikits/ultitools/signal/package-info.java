/**
 * Reactive single-value signals for module and plugin state.
 *
 * <p>{@link com.ultikits.ultitools.signal.Signal} is the read-only handle. Create a mutable signal
 * with {@link com.ultikits.ultitools.signal.Signal#mutable(Object)}, read it with
 * {@link com.ultikits.ultitools.signal.Signal#get()}, observe it with
 * {@link com.ultikits.ultitools.signal.Signal#subscribe(java.util.function.Consumer)}, and derive
 * another read-only signal with
 * {@link com.ultikits.ultitools.signal.Signal#map(java.util.function.Function)}.
 *
 * <pre>{@code
 * MutableSignal<Integer> health = Signal.mutable(20);
 * Signal<Boolean> alive = health.map(value -> value > 0);
 *
 * SignalSubscription subscription = alive.subscribe(value -> ...);
 * health.set(10);
 * subscription.unsubscribe();
 * }</pre>
 *
 * <p>Signals are thread-safe and deliver synchronously on the publishing thread. They never hold
 * {@code null}. See {@link com.ultikits.ultitools.signal.Signal} for the equality, delivery,
 * threading and failure rules.
 */
@org.jetbrains.annotations.NotNullByDefault
package com.ultikits.ultitools.signal;
