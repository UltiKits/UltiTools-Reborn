package com.ultikits.ultitools.scheduling;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.Nullable;

/**
 * At most one waiting delayed task per entity, for one purpose. Create one instance per purpose and keep
 * it in a field; two instances never affect each other:
 *
 * <pre>{@code
 * private final PendingTasks joinMessages = new PendingTasks(scheduler);
 *
 * joinMessages.runLaterIfAbsent(player, Ticks.of(10), () -> show(player));
 * joinMessages.isPending(player);
 * }</pre>
 *
 * <p>A task counts as waiting from its submission until it starts or ends without running. A task
 * body can therefore submit its own successor. There is nothing to clean up: the entry of a task is dropped
 * when the task finishes, fails, is cancelled or retires (the player quit), and unloading the module or
 * disconnecting the external plugin that owns the scheduler cancels its tasks and so drops every entry.
 *
 * <p>Entities are told apart by {@link Entity#getUniqueId()}. Methods may be called from any thread.
 * Works with the injected {@link Scheduler} of a module and of a connected external plugin alike.
 *
 * @since 7.10.0
 */
public final class PendingTasks {
    private final Scheduler scheduler;
    private final Map<UUID, TaskHandle> waiting = new HashMap<>();

    /** Creates an empty set of waiting tasks that submits to the given scheduler. */
    public PendingTasks(Scheduler scheduler) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    /**
     * Shorthand for {@link #runLaterIfAbsent(Entity, Duration, WhenUnavailable, Runnable)} with
     * {@link WhenUnavailable#RETIRE}.
     */
    public TaskHandle runLaterIfAbsent(Entity entity, Duration delay, Runnable task) {
        return runLaterIfAbsent(entity, delay, WhenUnavailable.RETIRE, task);
    }

    /**
     * Submits the task on the entity's context as
     * {@link TaskContext#runLater(Duration, WhenUnavailable, Runnable)} does, unless a task for this entity
     * is already waiting here. In that case nothing is submitted, the delay of the waiting task does not
     * change, and the given task is dropped.
     *
     * @return the handle of the task that is waiting: the new one, or the one that was already there. For an
     *         entity that is already removed it is a handle that is already {@link TaskState#RETIRED}
     * @throws IllegalArgumentException if the delay is negative
     * @throws java.util.concurrent.RejectedExecutionException if the owner is unloaded
     */
    public TaskHandle runLaterIfAbsent(Entity entity, Duration delay, WhenUnavailable whenUnavailable,
                                       Runnable task) {
        Objects.requireNonNull(entity, "entity");
        Objects.requireNonNull(delay, "delay");
        Objects.requireNonNull(whenUnavailable, "whenUnavailable");
        Objects.requireNonNull(task, "task");
        UUID id = entity.getUniqueId();
        TaskHandle submitted;
        synchronized (waiting) {
            TaskHandle current = waiting.get(id);
            if (isWaiting(current)) {
                return current;
            }
            submitted = scheduler.entity(entity).runLater(delay, whenUnavailable, task);
            waiting.put(id, submitted);
        }
        // Registered outside the lock: a task that has already ended completes this inline.
        submitted.completion().whenComplete((ignored, failure) -> {
            synchronized (waiting) {
                waiting.remove(id, submitted);
            }
        });
        return submitted;
    }

    /** Whether a task submitted here for this entity has not started yet and still can. */
    public boolean isPending(Entity entity) {
        Objects.requireNonNull(entity, "entity");
        synchronized (waiting) {
            return isWaiting(waiting.get(entity.getUniqueId()));
        }
    }

    private static boolean isWaiting(@Nullable TaskHandle handle) {
        return handle != null && handle.state() == TaskState.SCHEDULED;
    }
}
