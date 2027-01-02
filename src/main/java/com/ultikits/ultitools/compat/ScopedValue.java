package com.ultikits.ultitools.compat;

import java.util.NoSuchElementException;
import org.jetbrains.annotations.ApiStatus;

/**
 * The part of {@code java.lang.ScopedValue} the framework uses, which is a preview in Java 21 and final in Java 25. A
 * binding holds on the calling thread until the operation returns or throws; an inner one hides the outer one until
 * then. No other thread sees it.
 */
@ApiStatus.Internal
public final class ScopedValue<T> {

    private record Binding<T>(T value) { }

    private final ThreadLocal<Binding<T>> current = new ThreadLocal<>();

    private ScopedValue() { }

    public static <T> ScopedValue<T> newInstance() {
        return new ScopedValue<>();
    }

    public static <T> Carrier<T> where(ScopedValue<T> key, T value) {
        return new Carrier<>(key, value);
    }

    public boolean isBound() {
        return current.get() != null;
    }

    public T get() {
        Binding<T> binding = current.get();
        if (binding == null) {
            throw new NoSuchElementException("ScopedValue not bound");
        }
        return binding.value();
    }

    public T orElse(T other) {
        Binding<T> binding = current.get();
        return binding == null ? other : binding.value();
    }

    /** An operation that returns a result and may throw {@code X}. */
    @FunctionalInterface
    public interface CallableOp<T, X extends Throwable> {
        T call() throws X;
    }

    /** A value that is bound while one operation runs. */
    public static final class Carrier<V> {
        private final ScopedValue<V> key;
        private final V value;

        private Carrier(ScopedValue<V> key, V value) {
            this.key = key;
            this.value = value;
        }

        public <R, X extends Throwable> R call(CallableOp<? extends R, X> operation) throws X {
            Binding<V> outer = key.current.get();
            key.current.set(new Binding<>(value));
            try {
                return operation.call();
            } finally {
                if (outer == null) {
                    key.current.remove();
                } else {
                    key.current.set(outer);
                }
            }
        }

        public void run(Runnable operation) {
            this.<Object, RuntimeException>call(() -> {
                operation.run();
                return null;
            });
        }
    }
}
