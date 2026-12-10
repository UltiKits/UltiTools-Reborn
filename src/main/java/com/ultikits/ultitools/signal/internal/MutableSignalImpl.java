package com.ultikits.ultitools.signal.internal;

import java.util.Objects;
import java.util.function.UnaryOperator;

import com.ultikits.ultitools.signal.MutableSignal;

/**
 * Mutable signal backed by one value and an update epoch.
 *
 * <p>The value, the epoch and the current object observer are guarded by {@link #valueLock}.
 * {@link #set} and {@link #update} prepare a new object graph before taking the lock, then swap the
 * value and queue their broadcast while holding it, so the queue order matches the value order even
 * when several threads write concurrently. Delivery runs after the lock is released.
 *
 * <p>When the value is an observable object, the signal holds a generated proxy and an
 * {@link ObjectFieldObserver}. A field change observed at a method boundary publishes the same
 * proxy reference, even though {@code Objects.equals} would consider it unchanged.
 *
 * @param <T> value type
 */
public final class MutableSignalImpl<T> extends BaseSignal<T> implements MutableSignal<T> {

    private final Object valueLock = new Object();
    private T value;
    private long valueEpoch;
    private ObjectFieldObserver observer;

    public MutableSignalImpl(T initialValue) {
        Objects.requireNonNull(initialValue, "initialValue");
        ObjectFieldSupport.Prepared<T> prepared = ObjectFieldSupport.prepareRoot(initialValue);
        ObjectFieldObserver preparedObserver = prepared.observer();
        this.value = prepared.value();
        this.observer = preparedObserver;
        if (preparedObserver != null) {
            preparedObserver.setCallback(() -> objectChanged(preparedObserver));
        }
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

        ObjectFieldSupport.Prepared<T> prepared = ObjectFieldSupport.prepareRoot(newValue);
        ObjectFieldObserver newObserver = prepared.observer();
        if (newObserver != null) {
            newObserver.setCallback(() -> objectChanged(newObserver));
        }

        ObjectFieldObserver oldObserver = null;
        boolean applied = false;
        synchronized (valueLock) {
            if (!Objects.equals(value, prepared.value())) {
                oldObserver = observer;
                if (oldObserver != null) {
                    oldObserver.markInactive();
                }
                value = prepared.value();
                observer = newObserver;
                valueEpoch++;
                enqueue(value);
                applied = true;
            }
        }
        if (!applied) {
            prepared.detach();
            return;
        }
        if (oldObserver != null) {
            oldObserver.detach();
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
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity distinguishes a mutated proxy from a replacement
    private boolean tryUpdate(UnaryOperator<T> updater) {
        T current;
        long epoch;
        synchronized (valueLock) {
            current = value;
            epoch = valueEpoch;
        }

        T next = Objects.requireNonNull(updater.apply(current), "updater result");
        if (next == current) {
            synchronized (valueLock) {
                return epoch == valueEpoch;
            }
        }
        if (Objects.equals(current, next)) {
            synchronized (valueLock) {
                return epoch == valueEpoch;
            }
        }

        ObjectFieldSupport.Prepared<T> prepared = ObjectFieldSupport.prepareRoot(next);
        ObjectFieldObserver newObserver = prepared.observer();
        if (newObserver != null) {
            newObserver.setCallback(() -> objectChanged(newObserver));
        }

        ObjectFieldObserver oldObserver = null;
        boolean applied = false;
        synchronized (valueLock) {
            if (epoch == valueEpoch) {
                oldObserver = observer;
                if (oldObserver != null) {
                    oldObserver.markInactive();
                }
                value = prepared.value();
                observer = newObserver;
                valueEpoch++;
                enqueue(value);
                applied = true;
            }
        }
        if (!applied) {
            prepared.detach();
            return false;
        }
        if (oldObserver != null) {
            oldObserver.detach();
        }
        dispatch();
        return true;
    }

    private void objectChanged(ObjectFieldObserver source) {
        synchronized (valueLock) {
            if (observer != source || !source.isActive()) {
                return;
            }
            enqueue(value);
        }
        dispatch();
    }
}
