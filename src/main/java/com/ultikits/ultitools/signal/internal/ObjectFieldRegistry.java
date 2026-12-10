package com.ultikits.ultitools.signal.internal;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;

/**
 * Weak identity map from a generated proxy instance to the observer that owns it.
 *
 * <p>Identity is required: a user type may override {@code equals}, and two distinct instances
 * with equal fields must not share field notifications. Both the key and the value are weak so a
 * dropped signal cannot pin a module class loader.
 */
final class ObjectFieldRegistry {

    private static final Map<Key, WeakReference<ObjectFieldObserver>> OBSERVERS = new HashMap<>();
    private static final ReferenceQueue<Object> QUEUE = new ReferenceQueue<>();

    private ObjectFieldRegistry() {
    }

    static synchronized void register(Object proxy, ObjectFieldObserver observer) {
        purge();
        OBSERVERS.put(new Key(proxy, QUEUE), new WeakReference<>(observer));
    }

    static synchronized ObjectFieldObserver find(Object proxy) {
        purge();
        WeakReference<ObjectFieldObserver> reference =
                OBSERVERS.get(new Key(proxy, null));
        return reference == null ? null : reference.get();
    }

    static synchronized void unregister(Object proxy) {
        purge();
        OBSERVERS.remove(new Key(proxy, null));
    }

    private static void purge() {
        Key key;
        while ((key = (Key) QUEUE.poll()) != null) {
            OBSERVERS.remove(key);
        }
    }

    private static final class Key extends WeakReference<Object> {

        private final int hash;

        private Key(Object referent, ReferenceQueue<Object> queue) {
            super(referent, queue);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof Key key)) {
                return false;
            }
            Object referent = get();
            return referent != null && referent == key.get();
        }
    }
}
