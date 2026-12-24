package com.ultikits.ultitools.scheduling;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.ApiStatus;

/**
 * An injected scheduler owned by one module or one external plugin connection. Unloading the module
 * or disconnecting the external plugin cancels every task of that owner that has not started and
 * every repeating task; a one-shot task running at that moment
 * finishes and ends COMPLETED or FAILED. Every submission after the unload throws
 * RejectedExecutionException, except {@link TaskContext#runOrElse}, which reports it to its callback
 * instead. Obtaining a context never throws because of unload.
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
}
