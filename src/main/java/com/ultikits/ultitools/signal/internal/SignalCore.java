package com.ultikits.ultitools.signal.internal;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.signal.SignalSubscription;

/**
 * Subscription and delivery engine shared by every signal implementation.
 *
 * <p>Mutations, subscriber bookkeeping and the delivery queue are guarded by {@link #lock}. A
 * single dispatcher at a time drains the queue and invokes subscribers outside the lock, so a
 * callback may read or change any signal without deadlocking the state. Broadcast updates are
 * conflated while queued: a burst of changes delivers the latest value only. Targeted deliveries
 * (the initial value of one new subscription) keep their place in the queue and never notify
 * other subscribers.
 */
final class SignalCore<T> {

    private static final Logger LOGGER = Logger.getLogger("com.ultikits.ultitools.signal");

    private final Runnable onSubscriberAdded;
    private final Runnable onSubscriberRemoved;

    private final ReentrantLock lock = new ReentrantLock();
    private final List<Node> subscribers = new ArrayList<>();
    private final Deque<Delivery> pending = new ArrayDeque<>();

    private boolean dispatching;
    private long dispatchToken;
    private long broadcastVersion;
    private boolean hasPublished;
    private T lastPublished;

    SignalCore(Runnable onSubscriberAdded, Runnable onSubscriberRemoved) {
        this.onSubscriberAdded = Objects.requireNonNull(onSubscriberAdded, "onSubscriberAdded");
        this.onSubscriberRemoved = Objects.requireNonNull(onSubscriberRemoved, "onSubscriberRemoved");
    }

    /**
     * Registers a subscriber and optionally queues the current value for it.
     *
     * @param subscriber   subscriber to register
     * @param currentValue supplier of the current value, or {@code null} to deliver no initial
     *                     value (internal listener registration)
     */
    SignalSubscription subscribe(Consumer<? super T> subscriber, Supplier<? extends T> currentValue) {
        Objects.requireNonNull(subscriber, "subscriber");

        Node node = new Node(subscriber);
        long marker;
        lock.lock();
        try {
            subscribers.add(node);
            marker = broadcastVersion;
        } finally {
            lock.unlock();
        }

        try {
            onSubscriberAdded.run();
        } catch (RuntimeException | Error failure) {
            discard(node);
            throw failure;
        }

        if (currentValue == null) {
            return node;
        }

        T initial;
        try {
            initial = Objects.requireNonNull(currentValue.get(), "current value");
        } catch (RuntimeException | Error failure) {
            removeAfterFailure(node, failure);
            throw failure;
        }

        boolean queued = false;
        lock.lock();
        try {
            if (node.active && broadcastVersion == marker) {
                pending.addLast(new Delivery(node, initial, false));
                hasPublished = true;
                lastPublished = initial;
                queued = true;
            }
        } finally {
            lock.unlock();
        }
        if (queued) {
            try {
                dispatch();
            } catch (RuntimeException | Error failure) {
                removeAfterFailure(node, failure);
                throw failure;
            }
        }
        return node;
    }

    /** Registers an internal listener that receives future changes only. */
    SignalSubscription listen(Consumer<? super T> listener) {
        return subscribe(listener, null);
    }

    /**
     * Queues a broadcast update. The caller must call {@link #dispatch()} afterwards, outside any
     * lock it uses to order its own state changes.
     */
    void enqueue(T value) {
        Objects.requireNonNull(value, "value");
        lock.lock();
        try {
            replacePendingBroadcast(new Delivery(null, value, true));
            broadcastVersion++;
            hasPublished = true;
            lastPublished = value;
        } finally {
            lock.unlock();
        }
    }

    /** Queues a broadcast update for a derived signal when the mapped value changed. */
    void publishDerived(T value) {
        lock.lock();
        try {
            if (hasPublished && Objects.equals(lastPublished, value)) {
                return;
            }
            replacePendingBroadcast(new Delivery(null, value, true));
            broadcastVersion++;
            hasPublished = true;
            lastPublished = value;
        } finally {
            lock.unlock();
        }
        dispatch();
    }

    /** Forgets the last published value so the next derived update is always delivered. */
    void clearPublished() {
        lock.lock();
        try {
            hasPublished = false;
            lastPublished = null;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Starts the dispatcher when it is idle and work is queued. Returns immediately when another
     * thread is already dispatching; that dispatcher drains the new delivery.
     */
    void dispatch() {
        long token;
        lock.lock();
        try {
            if (dispatching || pending.isEmpty()) {
                return;
            }
            dispatching = true;
            token = ++dispatchToken;
        } finally {
            lock.unlock();
        }
        dispatchLoop(token);
    }

    private void dispatchLoop(long token) {
        try {
            while (true) {
                Delivery delivery;
                List<Node> targets = null;
                lock.lock();
                try {
                    delivery = pending.pollFirst();
                    if (delivery == null) {
                        dispatching = false;
                        return;
                    }
                    if (delivery.broadcast) {
                        targets = new ArrayList<>(subscribers);
                    }
                } finally {
                    lock.unlock();
                }

                if (delivery.broadcast) {
                    for (Node node : targets) {
                        deliver(node, delivery.value);
                    }
                } else {
                    deliver(delivery.node, delivery.value);
                }
            }
        } catch (RuntimeException | Error failure) {
            lock.lock();
            try {
                if (dispatching && dispatchToken == token) {
                    dispatching = false;
                }
            } finally {
                lock.unlock();
            }
            throw failure;
        }
    }

    private void deliver(Node node, T value) {
        if (!node.active) {
            return;
        }
        try {
            node.consumer.accept(value);
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.log(Level.WARNING,
                    "A signal subscriber threw an exception; the signal keeps running.", failure);
        }
    }

    private void replacePendingBroadcast(Delivery delivery) {
        pending.removeIf(queued -> queued.broadcast);
        pending.addLast(delivery);
    }

    private void remove(Node node) {
        if (!node.active) {
            return;
        }
        lock.lock();
        try {
            if (!node.active) {
                return;
            }
            node.active = false;
            subscribers.remove(node);
        } finally {
            lock.unlock();
        }
        onSubscriberRemoved.run();
    }

    private void removeAfterFailure(Node node, Throwable primary) {
        try {
            remove(node);
        } catch (RuntimeException | Error cleanupFailure) {
            primary.addSuppressed(cleanupFailure);
        }
    }

    private void discard(Node node) {
        lock.lock();
        try {
            node.active = false;
            subscribers.remove(node);
        } finally {
            lock.unlock();
        }
    }

    private final class Node implements SignalSubscription {

        private final Consumer<? super T> consumer;
        private volatile boolean active = true;

        private Node(Consumer<? super T> consumer) {
            this.consumer = consumer;
        }

        @Override
        public boolean isActive() {
            return active;
        }

        @Override
        public void unsubscribe() {
            remove(this);
        }
    }

    private final class Delivery {

        private final Node node;
        private final T value;
        private final boolean broadcast;

        private Delivery(Node node, T value, boolean broadcast) {
            this.node = node;
            this.value = value;
            this.broadcast = broadcast;
        }
    }
}
