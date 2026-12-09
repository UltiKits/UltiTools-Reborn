package com.ultikits.ultitools.signal.internal;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

import com.ultikits.ultitools.signal.Signal;
import com.ultikits.ultitools.signal.SignalSubscription;

/**
 * Base implementation shared by mutable and derived signals.
 *
 * @param <T> value type
 */
public abstract class BaseSignal<T> implements Signal<T> {

    /** Logger shared by the signal package. */
    protected static final Logger LOGGER = Logger.getLogger("com.ultikits.ultitools.signal");

    private final SignalCore<T> core =
            new SignalCore<>(this::onSubscriberAdded, this::onSubscriberRemoved);

    protected BaseSignal() {
    }

    @Override
    public SignalSubscription subscribe(Consumer<? super T> subscriber) {
        Objects.requireNonNull(subscriber, "subscriber");
        return core.subscribe(subscriber, this::currentValue);
    }

    @Override
    public <R> Signal<R> map(Function<? super T, ? extends R> mapper) {
        Objects.requireNonNull(mapper, "mapper");
        return new MappedSignalImpl<>(this, mapper);
    }

    /**
     * Registers an internal listener that receives changes only, without the current value. Used
     * by a derived signal to observe its source without a replay.
     */
    final SignalSubscription listen(Consumer<? super T> listener) {
        Objects.requireNonNull(listener, "listener");
        return core.listen(listener);
    }

    /**
     * Returns the value delivered to a new subscriber. Called outside the signal's state lock.
     */
    protected abstract T currentValue();

    /** Called after a subscriber is registered but before its initial value is delivered. */
    protected void onSubscriberAdded() {
        // Mutable signals have no upstream resource to acquire.
    }

    /** Called after a subscriber is removed. */
    protected void onSubscriberRemoved() {
        // Mutable signals have no upstream resource to release.
    }

    /**
     * Queues a broadcast update. The caller must call {@link #dispatch()} afterwards, outside the
     * lock that orders its own state changes.
     */
    protected final void enqueue(T value) {
        core.enqueue(value);
    }

    /** Starts delivery of queued values. */
    protected final void dispatch() {
        core.dispatch();
    }

    /** Queues a derived update, skipping values equal to the last published one. */
    protected final void publishDerived(T value) {
        core.publishDerived(Objects.requireNonNull(value, "mapped value"));
    }

    /**
     * Forgets the last published derived value. A derived signal calls this when its last
     * subscriber leaves so a value change made while nobody observed it cannot suppress the next
     * change after a new subscriber arrives.
     */
    protected final void clearPublished() {
        core.clearPublished();
    }
}
