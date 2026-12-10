package com.ultikits.ultitools.signal;

import java.util.function.Consumer;
import java.util.function.Function;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.signal.internal.MutableSignalImpl;

/**
 * A single reactive value that subscribers observe as it changes.
 *
 * <p>A signal always holds one current value. {@link #get()} reads it, {@link #subscribe} registers
 * a subscriber, and {@link #map} creates a derived signal. Mutable signals are created with
 * {@link #mutable(Object)}:
 * <pre>{@code
 * MutableSignal<Integer> health = Signal.mutable(20);
 * MutableSignal<String> name = Signal.mutable("Steve");
 *
 * Signal<Integer> readOnlyHealth = health;
 *
 * health.subscribe(value -> System.out.println(value));
 * health.set(10);
 *
 * Signal<Boolean> alive = health.map(value -> value > 0);
 * }</pre>
 *
 * <p><b>Read-only exposure.</b> {@link MutableSignal} is the only signal type with a setter.
 * Return the {@link Signal} supertype to expose a read-only view; callers can read, subscribe and
 * derive from it but cannot change it through that reference:
 * <pre>{@code
 * public final class PlayerState {
 *     private final MutableSignal<Integer> health = Signal.mutable(20);
 *
 *     public Signal<Integer> health() {
 *         return health;
 *     }
 * }
 * }</pre>
 *
 * <p><b>Equality.</b> For a plain value, a change means a value that is not
 * {@link java.util.Objects#equals(Object) equal} to the previous value. Setting an equal value, and
 * updating to an equal value, notifies nobody. A derived signal notifies only when the mapped value
 * changes, so a source change that maps to an equal value is not forwarded. For an object value
 * wrapped for field observation, a change in an observed field also counts as a change even though
 * the value reference is unchanged. Equality is shallow: mutating a plain object held by a signal
 * does not notify. Publish a new value, or a copy, when the observable state changes.
 *
 * <p><b>Object values.</b> {@link #mutable(Object)} observes field changes for a mutable object
 * value when it can generate a subclass proxy: the signal's value becomes a generated proxy whose
 * fields are copied from the original, and mutating that proxy through an overridable method
 * notifies subscribers. Observable nested fields are wrapped recursively up to a bounded depth.
 * The proxy is constructed
 * with the target's accessible no-arg constructor and its fields are copied, so {@link #get()}
 * returns a different instance, {@code getClass()} is the generated subclass, and constructor side
 * effects run once on each generated proxy in addition to the original construction. Final classes,
 * records, enums, interfaces, arrays, platform/framework types, and types without instance fields or
 * overridable methods keep ordinary value semantics. Direct field writes, collection element
 * changes, and direct calls to final or private methods are not observed. A mutable custom class
 * that cannot be proxied is rejected rather than silently losing notifications; see
 * {@link #mutable(Object)}.
 *
 * <p><b>Subscription.</b> {@link #subscribe} invokes the subscriber once with the current value
 * when the subscription becomes active, then again after every change. Subscribers are called in
 * subscription order. The returned {@link SignalSubscription} stops future deliveries.
 *
 * <p><b>Threading.</b> Signals are safe for concurrent use. Callbacks run on the thread that
 * publishes the update; callbacks for one signal are serialized, and no two callbacks for the same
 * signal run concurrently. If a value changes while callbacks for an earlier value are running,
 * the newer value waits until the current delivery round finishes; a burst of updates made during
 * that round is conflated to the latest value, so subscribers can miss intermediate values.
 * {@link #get()} always returns the latest value and may therefore be newer than the value passed
 * to a callback. A subscriber that changes the same signal does not run its own callback
 * recursively; the new value is delivered after the current round.
 *
 * <p>Signals do not schedule Bukkit work and make no Paper server-thread guarantee. A subscriber
 * that needs the server thread must schedule the work explicitly.
 *
 * <p><b>Failures.</b> A subscriber that throws a runtime exception or a linkage error is logged at
 * {@code WARNING} and does not stop the remaining subscribers. Exceptions from {@link #get()}
 * propagate to the caller. A mapper failure during notification is logged and skips that
 * notification; the failed value is not cached for new subscribers, because a derived signal
 * recomputes its value on every {@link #get()}.
 *
 * <p>Values are never {@code null}. Creating, setting or updating a signal to {@code null}, and
 * mapping to {@code null}, is rejected with {@link NullPointerException} naming the parameter or
 * result.
 *
 * <p>This interface is not intended to be implemented outside this framework.
 *
 * @param <T> value type
 * @since 7.7.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface Signal<T> {

    /**
     * Creates a mutable signal with the given initial value.
     *
     * <p>If {@code initialValue} is an observable mutable object, the signal observes its fields:
     * {@link #get()} returns a generated subclass proxy, and mutating that instance through an
     * overridable method publishes the same reference to subscribers. Observable nested fields are
     * wrapped recursively up to a bounded depth. The proxy is created with the target's accessible
     * no-arg constructor, and fields are copied from {@code initialValue}; identity,
     * {@code getClass()} and object equality may therefore differ from the original. Direct field
     * writes, collection element changes, and direct calls to final or private methods are not
     * observed. Plain values keep ordinary value semantics. This feature is intended for your own
     * mutable state holders; avoid passing arbitrary third-party object graphs whose fields or
     * constructors have side effects.
     *
     * @param initialValue initial value; must not be {@code null}
     * @param <T>          value type
     * @return a new mutable signal holding {@code initialValue}, or its generated observed proxy
     * @throws NullPointerException     if {@code initialValue} is {@code null}
     * @throws IllegalArgumentException if {@code initialValue} is a mutable custom object that
     *                                  cannot be proxied; the message states the required
     *                                  no-arg constructor and class shape
     * @throws IllegalStateException    if the generated proxy cannot be created or its fields
     *                                  cannot be copied
     */
    static <T> MutableSignal<T> mutable(T initialValue) {
        return new MutableSignalImpl<>(initialValue);
    }

    /**
     * Returns the current value.
     *
     * <p>The value is never {@code null}. A derived signal recomputes its value from its source on
     * every call, so the mapped function is invoked on every read.
     *
     * @return the current value
     */
    T get();

    /**
     * Registers a subscriber.
     *
     * <p>The subscriber receives the current value when the subscription becomes active, then
     * again after every change. When no other thread is dispatching this signal, the initial value
     * is delivered before this method returns; under concurrent updates the active dispatcher may
     * deliver a newer value instead. The callback runs synchronously on the subscribing or
     * publishing thread; see the class documentation for the concurrency rules. The subscriber
     * must not be {@code null}.
     *
     * <p>Keep the returned handle and call {@link SignalSubscription#unsubscribe()} when the
     * subscriber is no longer needed. The handle is returned after the initial delivery, so a
     * subscriber that needs to stop its own initial callback must guard it with a flag and
     * unsubscribe on a later change. A derived signal releases its own subscription to its source
     * automatically once its last subscriber unsubscribes.
     *
     * @param subscriber subscriber to register; must not be {@code null}
     * @return a handle that stops future deliveries
     * @throws NullPointerException if {@code subscriber} is {@code null}
     */
    SignalSubscription subscribe(Consumer<? super T> subscriber);

    /**
     * Creates a derived signal whose value is {@code mapper} applied to this signal's value.
     *
     * <p>The returned signal is read-only. It subscribes to this signal only while it has at least
     * one subscriber, so a derived signal that is never observed costs nothing and cannot keep a
     * source alive. Its {@link #get()} always recomputes the value from the current source value.
     *
     * <p>Subscribers of the derived signal are notified only when the mapped value changes. When
     * the source changes from {@code 20} to {@code 21}, a mapper of {@code value -> value > 0}
     * produces the same result and therefore notifies nobody.
     *
     * <p>The mapper must be pure, non-blocking and must not return {@code null}; it may run on the
     * thread that publishes a source change, and on every {@link #get()}. An exception thrown by
     * the mapper while computing {@link #get()} propagates. If it throws during a change
     * notification, the failure is logged at {@code WARNING} and that notification is skipped.
     *
     * @param mapper function applied to this signal's value; must not be {@code null}
     * @param <R>    derived value type
     * @return a read-only derived signal
     * @throws NullPointerException if {@code mapper} is {@code null}
     */
    <R> Signal<R> map(Function<? super T, ? extends R> mapper);
}
