package com.ultikits.ultitools.services;

import java.util.concurrent.CompletionStage;
import org.jetbrains.annotations.ApiStatus;

/**
 * One warm-up started by {@link TeleportService#startWarmup(org.bukkit.entity.Player, org.bukkit.Location, int)}.
 *
 * <p>The framework does not know which module or plugin started a warm-up. If yours can be unloaded
 * or disabled while the server keeps running, cancel its pending warm-ups at that point. A warm-up
 * never outlives its countdown and the move that follows.
 *
 * @since 7.10.0
 */
@ApiStatus.NonExtendable
public interface TeleportWarmup {
    /**
     * Ends the warm-up without moving the player. The result becomes {@link TeleportResult#CANCELLED}.
     * No title is shown. The last countdown title fades out by itself; show your own title to replace it.
     *
     * @return {@code true} only for the call that ended the warm-up; {@code false} if it had already
     *         ended or the move had already been handed to the server
     */
    boolean cancel();

    /**
     * Completes at most once, never exceptionally, with how this teleport ended. When it completes
     * with {@link TeleportResult#MOVED} and the player is still online,
     * {@link TeleportService#getLastTeleportLocation(java.util.UUID)} already returns the position the
     * player left, unless the framework was disabled while the server was loading the destination.
     *
     * <p>If the destination world is unloaded while the server is loading the destination for a move
     * already handed to it, the server may drop that move, and this stage may then never complete.
     *
     * <p>Actions added with {@code thenAccept} and similar methods normally run on the server thread.
     * If the player leaves, or the framework is disabled, while the server is loading the destination,
     * they can run on another thread. Do not block the server thread waiting for this stage.
     *
     * @return the result of this teleport; callers cannot complete it
     */
    CompletionStage<TeleportResult> result();
}
