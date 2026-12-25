package com.ultikits.ultitools.scheduling.internal;

import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskState;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.WhenUnavailable;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Validates submissions and maps an affinity to one backend delivery. */
@ApiStatus.Internal
final class Context implements TaskContext {
    enum Affinity { GLOBAL, REGION, ENTITY, ASYNC }

    final OwnedScheduler owner;
    private final Affinity affinity;
    private final @Nullable World world;
    private final int chunkX;
    private final int chunkZ;
    private final @Nullable Entity entity;
    private final @Nullable SerialQueue queue;

    Context(OwnedScheduler owner, Affinity affinity, @Nullable World world, int chunkX, int chunkZ,
            @Nullable Entity entity) {
        this(owner, affinity, world, chunkX, chunkZ, entity, null);
    }

    /** Creates an ordered context: wall-clock time like async, but each due task joins the queue. */
    Context(OwnedScheduler owner, SerialQueue queue) {
        this(owner, Affinity.ASYNC, null, 0, 0, null, Objects.requireNonNull(queue, "queue"));
    }

    private Context(OwnedScheduler owner, Affinity affinity, @Nullable World world, int chunkX, int chunkZ,
            @Nullable Entity entity, @Nullable SerialQueue queue) {
        this.owner = owner;
        this.affinity = affinity;
        this.world = world;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        this.entity = entity;
        this.queue = queue;
    }

    @Override
    public TaskHandle run(Runnable task) {
        return runLater(Duration.ZERO, task);
    }

    @Override
    public TaskHandle runLater(Duration delay, Runnable task) {
        Objects.requireNonNull(delay, "delay");
        Objects.requireNonNull(task, "task");
        long converted = convert(delay);
        return submit(new TaskRecord(this, ignored -> task.run(), 0, null), converted);
    }

    @Override
    public TaskHandle runLater(Duration delay, WhenUnavailable whenUnavailable, Runnable task) {
        Objects.requireNonNull(delay, "delay");
        Objects.requireNonNull(whenUnavailable, "whenUnavailable");
        Objects.requireNonNull(task, "task");
        long converted = convert(delay);
        return submit(new TaskRecord(this, ignored -> task.run(), 0, null,
                whenUnavailable == WhenUnavailable.DEFER, null), converted);
    }

    @Override
    public TaskHandle runOrElse(Runnable task, Consumer<? super NotRunReason> otherwise) {
        Objects.requireNonNull(task, "task");
        Objects.requireNonNull(otherwise, "otherwise");
        TaskRecord record = new TaskRecord(this, ignored -> task.run(), 0, null, false, otherwise);
        try {
            return submit(record, convert(Duration.ZERO));
        } catch (RuntimeException failure) {
            // An unloaded owner can refuse before touching the record; cancelling ends it then and is a
            // no-op when the submission has already ended it.
            record.cancel();
            if (record.state() == TaskState.FAILED) {
                record.warn("Could not submit a scheduled task of ", failure);
            }
            return record;
        }
    }

    @Override
    public TaskHandle runRepeating(Duration initialDelay, Duration period, Consumer<? super TaskHandle> task) {
        Objects.requireNonNull(initialDelay, "initialDelay");
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(task, "task");
        long delay = convert(initialDelay);
        if (period.isNegative() || period.isZero()
                || (affinity != Affinity.ASYNC && period.compareTo(Ticks.TICK) < 0)) {
            throw new IllegalArgumentException("period is too short for this context");
        }
        return submit(new TaskRecord(this, task, convert(period), null), delay);
    }

    @Override
    public <T> CompletableFuture<T> supply(Supplier<? extends T> task) {
        Objects.requireNonNull(task, "task");
        CompletableFuture<T> result = new CompletableFuture<>();
        TaskRecord record = new TaskRecord(this, ignored -> result.complete(task.get()), 0, result);
        result.whenComplete((value, failure) -> {
            if (result.isCancelled()) {
                record.cancel();
            }
        });
        submit(record, convert(Duration.ZERO));
        return result;
    }

    @Override
    public void execute(Runnable command) {
        Objects.requireNonNull(command, "command");
        if (run(command).state() == TaskState.RETIRED) {
            throw new RejectedExecutionException("Entity removed before submission for " + owner.owner());
        }
    }

    @Override
    public boolean isCurrentThread() {
        PaperBackend backend = owner.engine.backend;
        switch (affinity) {
            case GLOBAL:
                return backend.isGlobalTickThread();
            case REGION:
                return backend.isOwnedByCurrentRegion(Objects.requireNonNull(world), chunkX, chunkZ);
            case ENTITY:
                return backend.isOwnedByCurrentRegion(Objects.requireNonNull(entity));
            default:
                return queue != null && queue.isCurrentThread();
        }
    }

    private TaskHandle submit(TaskRecord record, long delay) {
        if (queue != null) {
            // A delayed task joins the queue only when it is due, so the queue itself would refuse it too late.
            queue.checkOpen();
        }
        return owner.submit(record, delay);
    }

    boolean isEntityDead() {
        return entity != null && entity.isDead();
    }

    boolean isSerial() {
        return queue != null;
    }

    /** Arranges one delivery and returns the action cancelling it, or null for a retired entity. */
    @Nullable Runnable deliver(TaskRecord record, Consumer<ScheduledTask> task, Runnable retired, long delay) {
        if (queue != null && delay == 0) {
            queue.add(record, () -> task.accept(null));
            return () -> { /* A cancelled record that is still queued does nothing when its turn comes. */ };
        }
        ScheduledTask scheduled = queue == null ? deliverToPaper(task, retired, delay)
                : owner.engine.backend.async(due -> joinQueue(queue, record, () -> task.accept(due)), delay);
        return scheduled == null ? null : scheduled::cancel;
    }

    private static void joinQueue(SerialQueue queue, TaskRecord record, Runnable body) {
        try {
            queue.add(record, body);
        } catch (RejectedExecutionException closing) {
            // Due too late for this unload; retiring the owner cancels the record like any unstarted task.
        } catch (RuntimeException | Error failure) {
            record.submissionFailed(failure);
        }
    }

    private @Nullable ScheduledTask deliverToPaper(Consumer<ScheduledTask> task, Runnable retired, long delay) {
        PaperBackend backend = owner.engine.backend;
        switch (affinity) {
            case GLOBAL:
                return backend.global(task, delay);
            case REGION:
                return backend.region(Objects.requireNonNull(world), chunkX, chunkZ, task, delay);
            case ENTITY:
                return backend.entity(Objects.requireNonNull(entity), task, retired, delay);
            default:
                return backend.async(task, delay);
        }
    }

    private long convert(Duration duration) {
        if (duration.isNegative()) {
            throw new IllegalArgumentException("delay must not be negative");
        }
        return affinity == Affinity.ASYNC ? duration.toNanos() : Math.max(1, Ticks.ceil(duration));
    }
}
