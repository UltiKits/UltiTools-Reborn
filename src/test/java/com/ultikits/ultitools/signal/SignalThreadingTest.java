package com.ultikits.ultitools.signal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@DisplayName("Signal threading")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class SignalThreadingTest {

    @Test
    void concurrentUpdatesAreSafeAndCallbacksAreSerialized() throws Exception {
        MutableSignal<Integer> counter = Signal.mutable(0);
        AtomicInteger activeCallbacks = new AtomicInteger();
        AtomicInteger overlaps = new AtomicInteger();
        counter.subscribe(value -> {
            if (activeCallbacks.incrementAndGet() > 1) {
                overlaps.incrementAndGet();
            }
            try {
                Thread.sleep(1L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                activeCallbacks.decrementAndGet();
            }
        });

        runConcurrently(4, 100, () -> counter.update(value -> value + 1));

        assertThat(overlaps).hasValue(0);
        assertThat(counter.get()).isEqualTo(400);
    }

    @Test
    void callbacksForOneSignalNeverOverlap() throws Exception {
        MutableSignal<Integer> signal = Signal.mutable(0);
        AtomicInteger activeCallbacks = new AtomicInteger();
        AtomicInteger overlaps = new AtomicInteger();
        signal.subscribe(value -> {
            if (activeCallbacks.incrementAndGet() > 1) {
                overlaps.incrementAndGet();
            }
            try {
                Thread.sleep(1L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                activeCallbacks.decrementAndGet();
            }
        });

        AtomicInteger next = new AtomicInteger(1);
        runConcurrently(4, 25, () -> signal.set(next.getAndIncrement()));

        assertThat(overlaps).hasValue(0);
    }

    @Test
    void concurrentUpdatesAreNotLost() throws Exception {
        MutableSignal<Integer> counter = Signal.mutable(0);
        int perThread = 500;

        runConcurrently(8, perThread, () -> counter.update(value -> value + 1));

        assertThat(counter.get()).isEqualTo(8 * perThread);
    }

    @Test
    void callbacksRunOnThePublishingThread() throws Exception {
        MutableSignal<Integer> signal = Signal.mutable(0);
        AtomicReference<Thread> callbackThread = new AtomicReference<>();
        signal.subscribe(value -> callbackThread.set(Thread.currentThread()));

        Thread writer = new Thread(() -> signal.set(1), "signal-writer");
        writer.start();
        writer.join();

        assertThat(callbackThread.get()).isSameAs(writer);
    }

    @Test
    void readersNeverSeeANullValue() throws Exception {
        MutableSignal<String> signal = Signal.mutable("start");
        List<Throwable> failures = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> writer = pool.submit(() -> {
                for (int index = 0; index < 1_000; index++) {
                    signal.set("value-" + index);
                }
            });
            Future<?> reader = pool.submit(() -> {
                for (int index = 0; index < 1_000; index++) {
                    if (signal.get() == null) {
                        failures.add(new AssertionError("null value"));
                    }
                }
            });
            writer.get();
            reader.get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(failures).isEmpty();
    }

    private static void runConcurrently(int threads, int iterations, Runnable action)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int thread = 0; thread < threads; thread++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int iteration = 0; iteration < iterations; iteration++) {
                        action.run();
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
