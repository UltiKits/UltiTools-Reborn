package com.ultikits.ultitools.signal.internal;

import java.util.Objects;
import java.util.function.UnaryOperator;

import com.ultikits.ultitools.signal.MutableSignal;

/**
 * Mutable signal backed by one value and an update epoch.
 *
 * <p>The value and the epoch are guarded by {@link #valueLock}. {@link #set} and {@link #update}
 * queue their broadcast while holding that lock, so the queue order matches the value order even
 * when several threads write concurrently. Delivery runs after the lock is released.
 *
 * @param <T> value type
 */
public final class MutableSignalImpl<T> extends BaseSignal<T> implements MutableSignal<T> {

    private final Object valueLock = new Object();
    private T value;
    private long valueEpoch;

    public MutableSignalImpl(T initialValue) {
        this.value = Objects.requireNonNull(initialValue, "initialValue");
    }

    @Override
    public T get() {
        synchronized (valueLock) {
            return value;
        }
    }

    @Override
    protected T currentValue() {
        return get();
    }

    @Override
    public void set(T newValue) {
        Objects.requireNonNull(newValue, "value");
        synchronized (valueLock) {
            if (Objects.equals(value, newValue)) {
                return;
            }
            value = newValue;
            valueEpoch++;
            enqueue(newValue);
        }
        dispatch();
    }

    @Override
    public void update(UnaryOperator<T> updater) {
        Objects.requireNonNull(updater, "updater");
        boolean applied;
        do {
            applied = tryUpdate(updater);
        } while (!applied);
    }

    /**
     * Attempts one update against the observed value.
     *
     * @return {@code false} when a concurrent write changed the value and the caller must retry
     */
    private boolean tryUpdate(UnaryOperator<T> updater) {
        T current;
        long epoch;
        synchronized (valueLock) {
            current = value;
            epoch = valueEpoch;
        }

        T next = Objects.requireNonNull(updater.apply(current), "updater result");

        synchronized (valueLock) {
            if (epoch != valueEpoch) {
                return false;
            }
            if (Objects.equals(current, next)) {
                return true;
            }
            value = next;
            valueEpoch++;
            enqueue(next);
        }
        dispatch();
        return true;
    }
}
