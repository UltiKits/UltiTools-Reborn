package com.ultikits.ultitools.services;

import java.time.Duration;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/**
 * Per-player cooldowns for actions that are not commands, such as a click, a chat message or a
 * listener. For a command mapping, use
 * {@link com.ultikits.ultitools.annotations.command.CmdCD @CmdCD}.
 *
 * <p>Modules and external plugins connected with {@code UltiToolsAPI.connect(this)} inject it by
 * this interface type. Each module or connection has its own instance, so two owners can use the
 * same key without affecting each other, and neither sees {@code @CmdCD} cooldowns.
 *
 * <pre>{@code
 * if (!cooldowns.tryStart(player, "mention", Duration.ofSeconds(30))) {
 *     long seconds = cooldowns.remaining(player, "mention").plusMillis(999).toSeconds();
 *     // tell the player to wait; the framework sends no message
 *     return;
 * }
 * }</pre>
 *
 * <p>Nothing starts a cooldown except {@link #tryStart}. Call it before the action to limit
 * attempts. To count only successful actions, check {@link #remaining} first and call
 * {@code tryStart} after the action succeeds.
 *
 * <p><b>Lifetime.</b> Cooldowns are kept in memory and follow the same clean-up rules as
 * {@code @CmdCD}: a player's cooldowns are removed when that player quits, so <b>reconnecting
 * clears them</b>, and expired ones are removed periodically. They are also gone after the module
 * is unloaded or replaced, the external plugin disconnects, or the server restarts. A
 * configuration reload keeps them. Store the end time yourself if a limit must outlive any of
 * these. A cooldown started after the player's quit was handled, for example by an asynchronous
 * task that was still running, lasts until it expires.
 *
 * <p>All methods may be called from any thread. For one player and key, only one of several
 * concurrent {@code tryStart} calls succeeds. Use a small, fixed set of keys: an expired entry can
 * stay in memory for a few minutes. Arguments must not be {@code null}.
 *
 * @since 7.10.0
 */
@ApiStatus.NonExtendable
public interface Cooldowns {

    /**
     * Starts a cooldown unless one is already running for this player and key.
     *
     * <p>A running cooldown keeps its end time, whatever {@code duration} is. A {@code duration} of
     * zero means "no cooldown": it succeeds and starts nothing when none is running, so a
     * configured value of {@code 0} turns the limit off for new uses.
     *
     * @param player   the player to limit
     * @param key      names the action, unique within the calling module or plugin
     * @param duration how long the cooldown lasts; zero or positive
     * @return {@code true} if no cooldown was running and the action may proceed; {@code false} if
     *         one is still running
     * @throws IllegalArgumentException if {@code duration} is negative
     */
    boolean tryStart(Player player, String key, Duration duration);

    /**
     * Returns how long the cooldown for this player and key still runs.
     *
     * @param player the limited player
     * @param key    the key passed to {@link #tryStart}
     * @return the remaining time, or {@link Duration#ZERO} if no cooldown is running
     */
    Duration remaining(Player player, String key);
}
