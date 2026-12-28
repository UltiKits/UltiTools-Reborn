package com.ultikits.ultitools.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.utils.MockBukkitHelper;

@Timeout(30)
class EventBusBacklogTest {
    private final EventBus bus = new EventBus();
    private final CountDownLatch gate = new CountDownLatch(1);

    private static class Block extends ModuleEvent {}
    private static class Delivery extends ModuleEvent {}

    private static class BukkitOnly extends ModuleEvent implements org.bukkit.event.Cancellable {
        private boolean cancelled;
        @Override public boolean isCancelled() { return cancelled; }
        @Override public void setCancelled(boolean value) { cancelled = value; }
    }

    private static class Both extends BukkitOnly implements Cancellable {}

    private static final class Warnings extends Handler implements AutoCloseable {
        private final Logger logger = Logger.getLogger(EventBus.class.getName());
        private final List<String> lines = new ArrayList<>();
        Warnings() { logger.addHandler(this); }
        @Override public void publish(LogRecord record) {
            if (Level.WARNING.equals(record.getLevel())) {
                lines.add(record.getMessage());
            }
        }
        @Override public void flush() { /* No buffering. */ }
        @Override public void close() { logger.removeHandler(this); }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void linkageErrorIsAttributedWithoutInterruptingDelivery(boolean async) {
        var calls = new AtomicInteger();
        bus.subscribe(Delivery.class, EventPriority.LOW, false, "Broken", event -> {
            throw new NoSuchMethodError("optional library");
        });
        bus.subscribe(Delivery.class, event -> calls.incrementAndGet());
        try (var warnings = new Warnings()) {
            if (async) {
                bus.publishAsync(new Delivery());
                bus.shutdown();
            } else {
                bus.publish(new Delivery());
            }
            assertThat(calls).hasValue(1);
            assertThat(warnings.lines).singleElement().asString().contains("Broken");
        }
    }

    @Test
    void latePublicationNamesTheDiscardedEventAndDoesNotRunInline() {
        var calls = new AtomicInteger();
        bus.subscribe(Delivery.class, event -> calls.incrementAndGet());
        bus.shutdown();
        try (var warnings = new Warnings()) {
            bus.publishAsync(new Block());
            assertThat(warnings.lines).isEmpty();
            bus.publishAsync(new Delivery());
            bus.publishAsync(new Delivery());
            assertThat(warnings.lines).singleElement().asString().contains(Delivery.class.getName());
            assertThat(calls).hasValue(0);
            bus.publish(new Delivery());
            assertThat(calls).hasValue(1);
        }
    }

    @Test
    void bukkitOnlyCancellationWarnsOnceWithoutChangingDispatch() {
        var calls = new AtomicInteger();
        try (var warnings = new Warnings()) {
            bus.subscribe(BukkitOnly.class, EventPriority.NORMAL, true, null, event -> calls.incrementAndGet());
            bus.subscribe(BukkitOnly.class, event -> calls.incrementAndGet());
            bus.subscribe(Both.class, EventPriority.NORMAL, true, null, event -> calls.incrementAndGet());
            assertThat(warnings.lines).singleElement().asString()
                    .contains(BukkitOnly.class.getName(), Cancellable.class.getName());
            var event = new BukkitOnly();
            event.setCancelled(true);
            bus.publish(event);
            assertThat(calls).hasValue(2);
            var both = new Both();
            both.setCancelled(true);
            bus.publish(both);
            assertThat(calls).hasValue(3);
        }
    }

    @AfterEach
    void cleanUp() {
        gate.countDown();
        bus.shutdown();
        MockBukkitHelper.safeUnmock();
    }

    private void occupyWorkers(int count) throws InterruptedException {
        var started = new CountDownLatch(4);
        bus.subscribe(Block.class, blocked -> {
            started.countDown();
            try {
                gate.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        for (int i = 0; i < count; i++) {
            bus.publishAsync(new Block());
        }
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void fourHandlersStartWithoutAQueueAndIdleThreadsCanRetire() throws Exception {
        occupyWorkers(4);
        var pool = pool();
        pool.setKeepAliveTime(20, TimeUnit.MILLISECONDS);
        gate.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (pool.getPoolSize() > 0 && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(pool.getPoolSize()).isZero();
        var delivered = new CountDownLatch(1);
        bus.subscribe(Delivery.class, e -> delivered.countDown());
        bus.publishAsync(new Delivery());
        assertThat(delivered.await(3, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void unmatchedEventsDoNotSubmitJobs() throws Exception {
        bus.publishAsync(new Delivery());
        assertThat(pool().getTaskCount()).isZero();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private ThreadPoolExecutor pool() throws Exception {
        var field = EventBus.class.getDeclaredField("asyncPool");
        field.setAccessible(true);
        return (ThreadPoolExecutor) field.get(bus);
    }

    @Test
    void exhaustedStorageCannotReportSuccessOrRequestInlineDeliveryOnTheServerThread() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        // Reach the physical limit without allocating Integer.MAX_VALUE entries.
        var queue = new EventBus.DispatchQueue(256);
        for (int i = 0; i < 256; i++) {
            assertThat(queue.offer(gate::countDown)).isTrue();
        }
        assertThatThrownBy(() -> queue.offer(gate::countDown))
                .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void onlyServerThreadCanOverflowAndWarningsAreThrottled() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        occupyWorkers(260);
        var thread = new AtomicReference<Thread>();
        var received = new CountDownLatch(3);
        bus.subscribe(Delivery.class, event -> {
            thread.set(Thread.currentThread());
            received.countDown();
        });
        try (var warnings = new Warnings()) {
            bus.publishAsync(new Delivery());
            bus.publishAsync(new Delivery());
            assertThat(thread).hasNullValue();
            assertThat(pool().getQueue()).hasSize(258);
            assertThat(warnings.lines).singleElement().asString().contains("257");
            Thread publisher = Thread.startVirtualThread(() -> bus.publishAsync(new Delivery()));
            publisher.join();
            assertThat(thread).hasValue(publisher);
            gate.countDown();
            assertThat(received.await(3, TimeUnit.SECONDS)).isTrue();
            assertThat(thread.get()).isNotSameAs(Thread.currentThread()).isNotSameAs(publisher);
        }
    }

    @Test
    void backlogSkipsUnloadedOwnersAndDoesNotReachReplacements() throws Exception {
        occupyWorkers(260);
        var owner = mock(UltiToolsPlugin.class);
        var skipped = new AtomicInteger();
        var kept = new CountDownLatch(1);
        bus.subscribe(Delivery.class, EventPriority.NORMAL, false, "Old", owner, e -> skipped.incrementAndGet());
        bus.subscribe(ModuleEvent.class, e -> kept.countDown());
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        bus.publishAsync(new Delivery());
        bus.unregisterByOwnerInstance(owner);
        bus.subscribe(Delivery.class, e -> skipped.incrementAndGet());
        gate.countDown();
        assertThat(kept.await(3, TimeUnit.SECONDS)).isTrue();
        bus.shutdown();
        assertThat(skipped).hasValue(0);
    }

    @Test
    void shutdownLetsARunningHandlerFinish() throws Exception {
        var started = new CountDownLatch(1);
        var saved = new AtomicInteger();
        bus.subscribe(Delivery.class, event -> {
            started.countDown();
            try {
                Thread.sleep(200);
                saved.incrementAndGet();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        });
        bus.publishAsync(new Delivery());
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
        bus.shutdown();
        assertThat(saved).hasValue(1);
    }

    @Test
    void shutdownDeliversQueuedEventsButRejectsMainThreadAndNestedPublishes() throws Exception {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        occupyWorkers(4);
        var calls = new AtomicInteger();
        var lateCalls = new AtomicInteger();
        bus.subscribe(Delivery.class, event -> {
            calls.incrementAndGet();
            bus.publishAsync(new Block());
        });
        bus.subscribe(Block.class, event -> lateCalls.incrementAndGet());
        for (int i = 0; i < 20; i++) {
            bus.publishAsync(new Delivery());
        }
        var pool = pool();
        var shutdown = Thread.startVirtualThread(bus::shutdown);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (!pool.isShutdown() && System.nanoTime() < deadline) {
            Thread.sleep(10);
        }
        assertThat(pool.isShutdown()).isTrue();
        bus.publishAsync(new Block());
        gate.countDown();
        shutdown.join();
        assertThat(calls).hasValue(20);
        assertThat(lateCalls).hasValue(0);
    }

    @Test
    @Timeout(10)
    void shutdownInterruptsBlockedWorkersAfterGraceAndDiscardsRemainingBacklog() throws Exception {
        occupyWorkers(4);
        var calls = new AtomicInteger();
        bus.subscribe(Delivery.class, e -> calls.incrementAndGet());
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        for (int i = 0; i < 10_000; i++) {
            bus.publishAsync(new Delivery());
        }
        try (var warnings = new Warnings()) {
            bus.shutdown();
            assertThat(warnings.lines).singleElement().asString().contains(Delivery.class.getName());
        }
        bus.publishAsync(new Delivery());
        assertThat(pool().getQueue()).isEmpty();
        assertThat(calls).hasValue(0);
    }
}
