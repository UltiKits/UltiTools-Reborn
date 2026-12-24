package com.ultikits.ultitools.scheduling;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.ApiStatus;

/**
 * An injected scheduler owned by one module or one external plugin connection. Unloading the module
 * or disconnecting the external plugin cancels every task of that owner that has not started and
 * every repeating task; a one-shot task running at that moment
 * finishes and ends COMPLETED or FAILED. Only work accepted by {@link #serial(String)} is waited for.
 * Every submission after the unload throws RejectedExecutionException, except {@link TaskContext#runOrElse},
 * which reports it to its callback instead. Obtaining a context never throws because of unload.
 *
 * <p>On Paper, global, region and entity contexts map to Paper's corresponding schedulers and
 * execute on the main thread; {@link #async()} maps to Paper's async scheduler. Callers must
 * still select the affinity matching the data they touch. This contract does not declare Folia support.
 */
@ApiStatus.NonExtendable
public interface Scheduler {
    /** Returns the owning module or external plugin name, or {@code UltiTools} for the framework, for diagnostics. */
    String owner();

    /** Returns the context for server-wide work, such as world time, weather or server state. */
    TaskContext global();

    /**
     * Returns the context owning the blocks/chunk at the location.
     * @throws IllegalArgumentException if the location has no world
     */
    TaskContext region(Location location);

    /** Returns the context owning the given chunk of the world. */
    TaskContext region(World world, int chunkX, int chunkZ);

    /**
     * Returns the context following an entity as it moves. Tasks of an entity that is removed from
     * the server are not run and end RETIRED: a non-player entity that dies, despawns or is discarded,
     * or a player who quits. A repeating task keeps the same handle across a player's death and
     * respawn or an entity's dimension change. If the entity is temporarily unavailable at a due tick,
     * that run is skipped and the next attempt is one period later. A one-shot delivery that Paper
     * cannot run because the entity is unavailable ends RETIRED, unless it was submitted with
     * {@link WhenUnavailable#DEFER}.
     * A repeating task can still run during a player's death animation because Paper has not yet
     * retired the entity. Check {@link Entity#isDead()} in the task body if it must skip dead players.
     *
     * <p>On an entity that is permanently removed, run, runLater and runRepeating return a handle that is
     * already RETIRED (its completion fails with TaskRetiredException), supply returns a future already
     * failed with TaskRetiredException, and execute throws RejectedExecutionException.
     */
    TaskContext entity(Entity entity);

    /**
     * Returns the wall-clock context for I/O, networking or computation, never tick-thread work.
     * See {@link TaskContext} for delay, execution-thread and overlap guarantees.
     */
    TaskContext async();

    /**
     * Returns the context of this owner's queue with the given name, for background work that must
     * keep its order and must not be lost when the owner unloads, such as file or database writes.
     * The same name always means the same queue; other names and other owners have separate queues
     * that run side by side. Use a fixed set of names, because a queue is kept until the unload.
     *
     * <p>Tasks run off the server thread, one at a time, in the order they were submitted. A failed
     * task does not stop the ones behind it. A delayed task joins the end of the queue when its delay
     * ends, and so does each run of a repeating task. The queue has no size limit.
     * {@link TaskContext#isCurrentThread()} is true inside the queue's own tasks. Do not wait inside
     * a task for another task of the same queue: it cannot start.
     *
     * <pre>{@code
     * TaskContext writes = scheduler.serial("backup-writes");
     * writes.supply(() -> write(pending)).thenAcceptAsync(this::report, scheduler.global());
     * }</pre>
     *
     * <p><b>Unload.</b> When the module unloads, the external plugin disconnects or the server stops,
     * its queues refuse new work with RejectedExecutionException and the server thread waits for the
     * tasks already in them. This happens after asynchronous commands and open screens have finished,
     * and before the unload hook and {@code @PreDestroy}, while listeners, messages and data are still
     * available. Submit final writes before that point. A module's unload hook and {@code @PreDestroy}
     * are too late, and so is an external plugin's {@code onDisable}, because the connection already
     * ends when Paper announces that the plugin is being disabled. The wait shares the ten seconds that the same unload allows for asynchronous
     * commands. At server stop all modules share one such allowance, while an external plugin that is
     * disabled before UltiTools has its own. When it is used up, tasks that have not started are
     * cancelled and lost, a running task is no longer waited for, and one warning names the queue and
     * the number of dropped tasks. Repeating tasks, and delayed tasks whose delay has not
     * ended, are cancelled without waiting.
     *
     * <p>The server thread cannot run other tasks while it waits, so a queued task must not wait for
     * {@link #global()}, {@link #region(Location)} or {@link #entity(Entity)} work. A continuation
     * submitted to one of these contexts during the unload does not run.
     *
     * @param name the queue's name, also used in its thread name and warnings
     * @throws IllegalArgumentException if the name is blank
     * @since 7.10.0
     */
    default TaskContext serial(String name) {
        throw new UnsupportedOperationException("This scheduler has no ordered queues");
    }
}
