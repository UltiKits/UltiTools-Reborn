package com.ultikits.ultitools.services;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;

/**
 * One switch that each player sets for themselves. Get it from {@link PlayerToggles#define}.
 *
 * <p>All methods can be called from any thread and never wait for storage. If the toggle has a permission,
 * {@link #isOn} and {@link #reason} ask the server for it: whether that is safe on a thread other than the
 * server's depends on the permission plugin.
 *
 * <p>After its owner was unloaded or disconnected, a toggle still answers from what was read last. Cleanup
 * code such as {@code onUnregister()}, {@code @PreDestroy} and {@code onDisable()} can ask it which
 * effects to take away.
 *
 * @since 7.14.0
 */
@ApiStatus.NonExtendable
public interface PlayerToggle {

    /** What decided an answer. Constants may be added, so give a {@code switch} a {@code default}. */
    enum Reason {
        /** The player lacks the permission of the toggle, so it is off. */
        NO_PERMISSION,
        /**
         * The administrator set it in {@code player-settings.fixed}, whatever the player chose. That does not
         * give anybody the permission: players who lack it get {@link #NO_PERMISSION}, and the toggle is off.
         */
        FIXED,
        /**
         * The player's choice is unknown, because it was not read yet or cannot be read, or what the
         * administrator wrote in {@code player-settings.fixed} is neither {@code on} nor {@code off}. The answer
         * is the one given to {@link PlayerToggles.Builder#whenUnavailable}, or else the default value.
         */
        UNAVAILABLE,
        /** The player chose it. */
        CHOSEN,
        /** The player never chose, so the default value applies. */
        DEFAULT
    }

    /**
     * Returns the full id, {@code module:<name>/<id>} or {@code plugin:<name>/<id>}.
     *
     * @return the id under which choices are stored
     */
    @NotNull String id();

    /**
     * Whether the toggle is on for an online player. Only reads memory, so it can be asked for every block
     * broken. If the default value is needed and throws, the exception reaches the caller, also while the
     * player's choice is unknown.
     *
     * @param player the player
     * @return whether it is on
     */
    boolean isOn(@NotNull Player player);

    /**
     * What decides the answer of {@link #isOn} at this moment.
     *
     * @param player the player
     * @return the reason
     */
    @NotNull Reason reason(@NotNull Player player);

    /**
     * Reads what a player chose from storage, also for an offline player. If the player is online,
     * {@link #isOn} knows the result before the future completes.
     *
     * @param player the player's UUID
     * @return the choice, empty if the player never chose. It completes on an async thread, and fails if the
     *         choice cannot be read. While the table is not open, it has already failed, so callbacks run on
     *         your thread
     */
    @NotNull CompletableFuture<Optional<Boolean>> storedChoice(@NotNull UUID player);

    /**
     * Stores a choice for a player, also for an offline one, for example from a command of your own. Neither
     * the permission nor who asks is checked. If the player is online, {@link #isOn} knows the choice before
     * the future completes.
     *
     * <p>With the JSON store, a stored choice is first in memory and reaches the disk with the next periodic write
     * ({@code datasource.flushRate}, 10 seconds by default), so a server crash before that loses it. With
     * SQLite and MySQL it survives a server crash once the future is complete.
     *
     * @param player the player's UUID
     * @param on     the choice
     * @return completes on an async thread once the choice is stored. If it fails, tell the player that
     *         nothing was changed; if the connection broke during the write, it may still have been stored.
     *         While the table is not open, the returned future has already failed, so callbacks added to it
     *         run on your thread
     */
    @NotNull CompletableFuture<Void> choose(@NotNull UUID player, boolean on);
}
