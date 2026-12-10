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

import com.ultikits.signal.fixtures.ObjectFixtures.Counter;

@DisplayName("Object-valued signal threading")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class SignalObjectThreadingTest {

    @Test
    void objectMutationsNotifyOnTheMutatingThread() throws Exception {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        AtomicReference<Thread> callbackThread = new AtomicReference<>();
        signal.subscribe(counter -> callbackThread.set(Thread.currentThread()));

        Thread writer = new Thread(() -> signal.get().setValue(1), "object-writer");
        writer.start();
        writer.join();

        assertThat(callbackThread.get()).isSameAs(writer);
    }

    @Test
    void concurrentMutationsKeepEveryUpdateAndSerializeCallbacks() throws Exception {
        MutableSignal<Counter> signal = Signal.mutable(new Counter());
        AtomicInteger activeCallbacks = new AtomicInteger();
        AtomicInteger overlaps = new AtomicInteger();
        signal.subscribe(counter -> {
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

        runConcurrently(4, 100, () -> signal.get().synchronizedIncrement());

        assertThat(signal.get().value()).isEqualTo(400);
        assertThat(overlaps).hasValue(0);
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
