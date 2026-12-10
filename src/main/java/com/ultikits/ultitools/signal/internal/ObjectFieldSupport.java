package com.ultikits.ultitools.signal.internal;

import java.util.Objects;

/**
 * Prepares a signal value for object-field observation.
 *
 * <p>Plain values pass through. An observable object is replaced by a generated proxy whose fields
 * are copied from the original and whose nested observable fields are wrapped recursively. A
 * mutable user class that cannot be proxied is rejected instead of silently losing notifications.
 */
final class ObjectFieldSupport {

    private ObjectFieldSupport() {
    }

    static <T> Prepared<T> prepareRoot(T value) {
        Objects.requireNonNull(value, "value");
        ObjectValuePolicy.Decision decision;
        try {
            decision = ObjectValuePolicy.decide(value.getClass());
        } catch (RuntimeException | LinkageError failure) {
            throw new IllegalStateException("Could not inspect object value "
                    + value.getClass().getName() + " for field observation.", failure);
        }
        if (decision == ObjectValuePolicy.Decision.PLAIN) {
            return new Prepared<>(value, null);
        }
        if (decision == ObjectValuePolicy.Decision.REJECT) {
            throw new IllegalArgumentException(ObjectValuePolicy.rejectionMessage(value.getClass()));
        }

        ObjectFieldObserver observer = new ObjectFieldObserver();
        try {
            Object proxy = observer.wrapRoot(value);
            @SuppressWarnings("unchecked")
            T typed = (T) proxy;
            return new Prepared<>(typed, observer);
        } catch (RuntimeException | LinkageError failure) {
            observer.detach();
            throw new IllegalStateException("Could not observe fields of "
                    + value.getClass().getName() + ".", failure);
        }
    }

    record Prepared<T>(T value, ObjectFieldObserver observer) {

        void detach() {
            if (observer != null) {
                observer.detach();
            }
        }
    }
}
