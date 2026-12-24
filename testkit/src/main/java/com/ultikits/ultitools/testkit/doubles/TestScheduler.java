package com.ultikits.ultitools.testkit.doubles;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.logging.Logger;

import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

/**
 * Experimental {@link Scheduler} whose clock moves only when the test advances it. It needs no server,
 * so module authors and external plugin developers can pass it to a service they construct themselves:
 * <pre>{@code
 * var time = new TestScheduler();
 * var reminder = new Reminder(time.scheduler());
 * reminder.start();
 * time.advance(Duration.ofMinutes(5));
 * }</pre>
 * Task states, cancellation, failure logging and unloading are the framework's own; only Paper's
 * schedulers are replaced. The tick and async contexts share one clock, on which a tick is always 50 ms.
 *
 * <p>The thread that creates this object is its tick thread, and the only one that may advance the
 * clock or unload. Nothing runs before the clock advances, not even {@code async().run(...)}; use
 * {@link #advanceTicks(long) advanceTicks(0)} for async work without a delay. Async work runs on another
 * thread, but one task at a time, and the clock waits for each to end. It therefore does not show races,
 * and an async task that keeps resubmitting itself without a delay never lets the clock return. A
 * {@link Scheduler#serial(String) serial} queue counts as one async task until it is empty.
 *
 * <p>Within a tick, global and region tasks run before entity tasks, as on Paper, and otherwise in the
 * order they were submitted. An entity task that a global task submits runs on the next tick, while
 * Paper can still run it in the same one. Advancing does not change the system clock.
 *
 * <p>To drive tasks of a module loaded with {@code @UltiToolsTest}, use
 * {@link com.ultikits.ultitools.testkit.time.TestTime} instead.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
public final class TestScheduler {
    private static final long TICK_NANOS = Ticks.TICK.toNanos();

    final PaperSchedulerEngine engine;
    private final Scheduler scheduler;
    private final Duration asyncLimit;
    private final Thread tickThread = Thread.currentThread();
    private final PriorityQueue<Delivery> queue = new PriorityQueue<>(
            Comparator.comparingLong((Delivery delivery) -> delivery.due)
                    // Paper ticks its global and region schedulers before the entities.
                    .thenComparing(delivery -> delivery.entity != null)
                    .thenComparingLong(delivery -> delivery.sequence));
    /** Threads of ordered queues that have work and are not started; guarded by {@code queue}. */
    private final Set<Thread> idleQueues = new LinkedHashSet<>();
    private final Set<Entity> removed = Collections.newSetFromMap(new IdentityHashMap<>());
    private long now;
    private long sequence;
    private boolean advancing;

    /** Creates a scheduler that logs task failures to a logger named after this class. */
    public TestScheduler() {
        this(Logger.getLogger(TestScheduler.class.getName()));
    }

    /** @param logger receives the framework's warnings about failed tasks */
    public TestScheduler(Logger logger) {
        this(logger, Duration.ofSeconds(10));
    }

    TestScheduler(Logger logger, Duration asyncLimit) {
        this.asyncLimit = asyncLimit;
        engine = new PaperSchedulerEngine(logger, new ManualBackend(), this::submitQueue);
        scheduler = engine.newOwner("TestScheduler");
    }

    /** @return the scheduler to pass to the code under test */
    public Scheduler scheduler() {
        return scheduler;
    }

    /**
     * Advances the clock by whole ticks. See {@link #advance(Duration)}.
     *
     * @param ticks non-negative number of ticks
     */
    public void advanceTicks(long ticks) {
        advance(Ticks.of(ticks));
    }

    /**
     * Advances the clock and runs every task that becomes due, in order, including tasks that those
     * tasks submit. A task that throws does not stop the clock: look at its handle or the log.
     *
     * @param duration non-negative duration; zero runs what is already due
     * @throws IllegalStateException on another thread, or from inside a task
     * @throws AssertionError if an async task, or all the work of a serial queue, does not end within ten
     *     seconds of real time; the rest of that queue may then run while the clock stands still
     */
    public void advance(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("duration must not be negative");
        }
        if (!isTickThread() || advancing) {
            throw new IllegalStateException("Advance the clock from the thread that created this TestScheduler, "
                    + "and not from inside one of its tasks.");
        }
        advancing = true;
        try {
            long target = Math.addExact(now, duration.toNanos());
            for (Delivery next = takeDue(target); next != null; next = takeDue(target)) {
                next.run();
            }
        } finally {
            advancing = false;
        }
    }

    /**
     * Removes an entity from the scheduler's point of view, as when a player quits: its pending tasks
     * end RETIRED and later submissions are refused. The entity object itself is not touched, and
     * removing it elsewhere does not tell this scheduler.
     *
     * @param entity the entity whose tasks must not run any more
     */
    public void removeEntity(Entity entity) {
        List<Delivery> dropped = new ArrayList<>();
        synchronized (queue) {
            removed.add(Objects.requireNonNull(entity, "entity"));
            queue.removeIf(delivery -> delivery.entity == entity && dropped.add(delivery)); // NOPMD - this exact entity
        }
        dropped.forEach(delivery -> delivery.retired.run());
    }

    /**
     * Ends the owner as unloading its module or disconnecting its plugin does. Work already accepted by
     * {@link Scheduler#serial(String)} queues finishes first, for up to ten seconds of real time; what is
     * left then is dropped with a warning. Unlike on a server, async work does not run meanwhile, so a
     * queued task that waits for it cannot finish. Submissions are refused afterwards.
     *
     * @throws IllegalStateException on another thread than the tick thread
     */
    public void unload() {
        if (!isTickThread()) {
            throw new IllegalStateException("Unload from the thread that created this TestScheduler.");
        }
        long deadline = System.nanoTime() + asyncLimit.toNanos();
        engine.retire(scheduler, monitor -> {
            List<Thread> accepted;
            synchronized (queue) {
                accepted = List.copyOf(idleQueues);
            }
            // The clock stands still during an unload, so it cannot start these.
            accepted.forEach(this::startQueue);
            long left = deadline - System.nanoTime();
            if (left <= 0) {
                return false;
            }
            TimeUnit.NANOSECONDS.timedWait(monitor, left);
            return true;
        });
        synchronized (queue) {
            // Only queues are left here: finished, or given up and not to be waited for again.
            queue.clear();
        }
    }

    /** Makes the clock run an ordered queue until it is empty, as one async task. */
    private void submitQueue(Thread worker) {
        synchronized (queue) {
            idleQueues.add(worker);
            submit(ignored -> {
                startQueue(worker);
                try {
                    worker.join();
                } catch (InterruptedException tooLong) {
                    worker.interrupt();
                }
            }, now, true, null, null);
        }
    }

    private void startQueue(Thread worker) {
        synchronized (queue) {
            if (idleQueues.remove(worker)) {
                worker.start();
            }
        }
    }

    private boolean isTickThread() {
        return Thread.currentThread() == tickThread; // NOPMD - thread identity is the question
    }

    /** Takes the next delivery and moves the clock to it, or to {@code target} when none is due by then. */
    private @Nullable Delivery takeDue(long target) {
        synchronized (queue) {
            Delivery next = queue.peek();
            if (next == null || next.due > target) {
                now = target;
                return null;
            }
            now = Math.max(now, next.due);
            return queue.poll();
        }
    }

    private Delivery submit(Consumer<ScheduledTask> task, long due, boolean async, @Nullable Entity entity,
                            @Nullable Runnable retired) {
        var delivery = new Delivery(task, due, sequence++, async, entity, retired);
        queue.add(delivery);
        return delivery;
    }

    /** One run that has been asked for. A repeating task asks for its next run each time. */
    private final class Delivery implements ScheduledTask {
        private final Consumer<ScheduledTask> task;
        private final long due;
        private final long sequence;
        private final boolean async;
        private final @Nullable Entity entity;
        private final @Nullable Runnable retired;

        private Delivery(Consumer<ScheduledTask> task, long due, long sequence, boolean async,
                         @Nullable Entity entity, @Nullable Runnable retired) {
            this.task = task;
            this.due = due;
            this.sequence = sequence;
            this.async = async;
            this.entity = entity;
            this.retired = retired;
        }

        private void run() {
            if (!async) {
                task.accept(this);
                return;
            }
            var body = new FutureTask<Void>(() -> task.accept(this), null);
            Thread.ofPlatform().daemon().name("test-scheduler-async").start(body);
            try {
                body.get(asyncLimit.toNanos(), TimeUnit.NANOSECONDS);
            } catch (TimeoutException stuck) {
                body.cancel(true);
                throw new AssertionError("An async task did not end within " + asyncLimit + ". The clock waits for each "
                        + "async task, so a task that itself waits for a later one, for example with "
                        + "global().supply(...).join(), never ends. Continue with thenAccept(...) instead.", stuck);
            } catch (ExecutionException broken) {
                throw new AssertionError("The scheduler failed to run an async task", broken.getCause());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new AssertionError("Interrupted while an async task was running", interrupted);
            }
        }

        @Override
        public CancelledState cancel() {
            synchronized (queue) {
                return queue.remove(this) ? CancelledState.CANCELLED_BY_CALLER : CancelledState.ALREADY_EXECUTED;
            }
        }

        @Override
        public Plugin getOwningPlugin() {
            throw new UnsupportedOperationException("TestScheduler has no host plugin");
        }

        @Override
        public boolean isRepeatingTask() {
            return false;
        }

        @Override
        public ExecutionState getExecutionState() {
            throw new UnsupportedOperationException("Use the TaskHandle");
        }
    }

    private final class ManualBackend implements PaperBackend {
        private Delivery onTick(Consumer<ScheduledTask> task, long ticks, @Nullable Entity entity,
                                @Nullable Runnable retired) {
            synchronized (queue) {
                return submit(task, Math.multiplyExact(now / TICK_NANOS + ticks, TICK_NANOS), false, entity, retired);
            }
        }

        @Override
        public ScheduledTask global(Consumer<ScheduledTask> task, long delayTicks) {
            return onTick(task, delayTicks, null, null);
        }

        @Override
        public ScheduledTask region(World world, int chunkX, int chunkZ, Consumer<ScheduledTask> task, long delayTicks) {
            return onTick(task, delayTicks, null, null);
        }

        @Override
        public @Nullable ScheduledTask entity(Entity entity, Consumer<ScheduledTask> task, Runnable retired, long delayTicks) {
            synchronized (queue) {
                return removed.contains(entity) ? null : onTick(task, delayTicks, entity, retired);
            }
        }

        @Override
        public ScheduledTask async(Consumer<ScheduledTask> task, long delayNanos) {
            synchronized (queue) {
                return submit(task, Math.addExact(now, delayNanos), true, null, null);
            }
        }

        @Override
        public boolean isGlobalTickThread() {
            return isTickThread();
        }

        @Override
        public boolean isOwnedByCurrentRegion(World world, int chunkX, int chunkZ) {
            return isTickThread();
        }

        @Override
        public boolean isOwnedByCurrentRegion(Entity entity) {
            return isTickThread();
        }
    }
}
