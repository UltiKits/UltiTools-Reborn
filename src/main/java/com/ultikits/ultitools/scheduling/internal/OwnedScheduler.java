package com.ultikits.ultitools.scheduling.internal;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskHandle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.ApiStatus;

/** One independently retired owner; its name is diagnostic, never its identity. */
@ApiStatus.Internal
final class OwnedScheduler implements Scheduler {
    final PaperSchedulerEngine engine;
    final Set<TaskRecord> live = ConcurrentHashMap.newKeySet();
    private final String name;
    private final Context global;
    private final Context async;
    private final Map<String, SerialQueue> queues = new HashMap<>();
    /** Set as the first step of retiring, before the wait for the queues; written under {@code queues}. */
    private volatile boolean queuesClosed;
    private volatile boolean retired;

    OwnedScheduler(PaperSchedulerEngine engine, String name) {
        this.engine = engine;
        this.name = name;
        global = new Context(this, Context.Affinity.GLOBAL, null, 0, 0, null);
        async = new Context(this, Context.Affinity.ASYNC, null, 0, 0, null);
    }

    @Override
    public String owner() {
        return name;
    }

    @Override
    public Context global() {
        return global;
    }

    @Override
    public Context async() {
        return async;
    }

    @Override
    public Context region(Location location) {
        Objects.requireNonNull(location, "location");
        World world = location.getWorld();
        if (world == null) {
            throw new IllegalArgumentException("location has no world");
        }
        return region(world, location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    @Override
    public Context region(World world, int chunkX, int chunkZ) {
        return new Context(this, Context.Affinity.REGION, Objects.requireNonNull(world, "world"), chunkX, chunkZ, null);
    }

    @Override
    public Context entity(Entity entity) {
        return new Context(this, Context.Affinity.ENTITY, null, 0, 0, Objects.requireNonNull(entity, "entity"));
    }

    @Override
    public Context serial(String queueName) {
        Objects.requireNonNull(queueName, "name");
        if (queueName.isBlank()) {
            throw new IllegalArgumentException("queue name must not be blank");
        }
        synchronized (queues) {
            SerialQueue queue = queues.computeIfAbsent(queueName, key -> new SerialQueue(name, key, engine.serialStarter));
            if (queuesClosed) {
                queue.close();
            }
            return new Context(this, queue);
        }
    }

    /** Whether retiring has begun, which includes the wait for the ordered queues. */
    boolean isRetired() {
        return queuesClosed || retired;
    }

    /** Whether the owner refuses a submission now. During the wait for its queues only the queues refuse work. */
    boolean refusesWork(boolean serial) {
        return retired || serial && queuesClosed;
    }

    void checkActive() {
        if (retired) {
            throw new RejectedExecutionException("Owner unloaded: " + name);
        }
    }

    TaskHandle submit(TaskRecord record, long delay) {
        checkActive();
        live.add(record);
        // Paired with retire's flag-before-snapshot order: neither side can miss the other.
        if (retired) {
            record.cancel();
            checkActive();
        }
        try {
            record.schedule(delay);
        } catch (RejectedExecutionException refused) {
            if (refusesWork(record.isSerial())) {
                // The queue closed after the submission had found it open: an unload, not a failure.
                record.cancel();
            } else {
                record.submissionFailed(refused);
            }
            throw refused;
        } catch (RuntimeException | Error failure) {
            record.submissionFailed(failure);
            throw failure;
        }
        return record;
    }

    void retire() {
        retire(monitor -> false);
    }

    void retire(UnloadWait wait) {
        try {
            finishQueues(wait);
        } finally {
            retired = true;
            for (TaskRecord record : new ArrayList<>(live)) {
                record.cancel();
            }
        }
    }

    /**
     * Refuses new ordered work, then waits for what was accepted while the owner's other contexts still
     * work. Does nothing the second time.
     */
    void finishQueues(UnloadWait wait) {
        List<SerialQueue> closing;
        synchronized (queues) {
            if (queuesClosed) {
                return;
            }
            queuesClosed = true;
            closing = new ArrayList<>(queues.values());
        }
        // Every queue stops accepting before the first wait, so they all finish side by side.
        closing.forEach(SerialQueue::close);
        for (TaskRecord record : new ArrayList<>(live)) {
            if (record.isRepeating() && record.isSerial()) {
                record.cancel();
            }
        }
        closing.forEach(queue -> queue.awaitIdle(wait));
        closing.forEach(queue -> queue.discard(engine.logger));
    }
}
