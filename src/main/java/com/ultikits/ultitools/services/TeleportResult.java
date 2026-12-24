package com.ultikits.ultitools.services;

/**
 * How a teleport through {@link TeleportService} ended. Only {@link #MOVED} means that the player
 * reached the destination, so charge a price or start a cooldown for that value alone.
 *
 * @since 7.10.0
 */
public enum TeleportResult {
    /** The server moved the player. */
    MOVED,
    /**
     * The move was attempted and did not happen, for example because another plugin cancelled the
     * teleport event, or the destination world was unloaded during the warm-up.
     */
    REFUSED,
    /**
     * The warm-up ended before the move was attempted: the player moved too far or changed worlds,
     * {@link TeleportWarmup#cancel()} was called, a newer warm-up for the player replaced it, the
     * countdown text failed, or the framework was disabled. An immediate teleport never ends this way.
     */
    CANCELLED,
    /** The player left the server before the move happened. */
    PLAYER_LEFT
}
