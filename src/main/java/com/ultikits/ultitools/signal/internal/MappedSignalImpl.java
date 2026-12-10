package com.ultikits.ultitools.signal.internal;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.logging.Level;

import com.ultikits.ultitools.signal.Signal;
import com.ultikits.ultitools.signal.SignalSubscription;

/**
 * Derived signal created by {@link Signal#map(Function)}.
 *
 * <p>The mapping is lazy: reading the derived signal recomputes the value from the source. The
 * upstream subscription exists only while the derived signal has at least one subscriber, and it
 * is released when the last subscriber goes away. {@link #bridgeLock} serializes attaching and
 * detaching so a subscriber that arrives while the previous one is leaving cannot be left without
 * an upstream subscription.
 *
 * @param <S> source value type
 * @param <R> derived value type
 */
public final class MappedSignalImpl<S, R> extends BaseSignal<R> {

    private final Signal<S> source;
    private final Function<? super S, ? extends R> mapper;
    private final ReentrantLock bridgeLock = new ReentrantLock();

    private int subscriberCount;
    private SignalSubscription upstream;

    public MappedSignalImpl(Signal<S> source, Function<? super S, ? extends R> mapper) {
        this.source = Objects.requireNonNull(source, "source");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    @Override
    public R get() {
        return currentValue();
    }

    @Override
    protected R currentValue() {
        return Objects.requireNonNull(mapper.apply(source.get()), "mapper result");
    }

    @Override
    protected void onSubscriberAdded() {
        bridgeLock.lock();
        try {
            subscriberCount++;
            if (upstream == null) {
                upstream = attach();
            }
        } catch (RuntimeException | Error failure) {
            subscriberCount--;
            throw failure;
        } finally {
            bridgeLock.unlock();
        }
    }

    @Override
    protected void onSubscriberRemoved() {
        bridgeLock.lock();
        try {
            subscriberCount--;
            if (subscriberCount == 0) {
                try {
                    if (upstream != null) {
                        SignalSubscription handle = upstream;
                        upstream = null;
                        handle.unsubscribe();
                    }
                } finally {
                    clearPublished();
                }
            }
        } finally {
            bridgeLock.unlock();
        }
    }

    private SignalSubscription attach() {
        if (source instanceof BaseSignal<?> baseSignal) {
            @SuppressWarnings("unchecked")
            BaseSignal<S> typedSource = (BaseSignal<S>) baseSignal;
            return typedSource.listen(this::onSourceChanged);
        }

        // Signals outside this framework cannot offer the internal change-only listener. Fall
        // back to the public contract and skip the replay; the initial value is delivered by the
        // derived signal itself.
        AtomicBoolean replay = new AtomicBoolean(true);
        return source.subscribe(value -> {
            if (replay.getAndSet(false)) {
                return;
            }
            onSourceChanged(value);
        });
    }

    private void onSourceChanged(S value) {
        R mapped;
        try {
            mapped = Objects.requireNonNull(mapper.apply(value), "mapper result");
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.log(Level.WARNING,
                    "A signal mapper threw an exception; the mapped signal did not deliver that change.",
                    failure);
            return;
        }
        publishDerived(mapped);
    }
}
