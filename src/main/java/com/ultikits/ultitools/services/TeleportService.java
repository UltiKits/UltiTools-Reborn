package com.ultikits.ultitools.services;

import com.ultikits.ultitools.interfaces.BaseService;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.UUID;
import java.util.function.IntFunction;

/**
 * Teleport service.
 *
 * @author wisdomme
 * @version 1.0.0
 */
public interface TeleportService extends BaseService {
    /**
     * Teleport player instantly.
     * If the server refuses the teleport, the framework's implementation shows a failure title
     * and leaves the player's last successful teleport location unchanged.
     *
     * @param player   player
     * @param location location
     */
    void teleport(Player player, Location location);

    /**
     * Start a countdown and request an asynchronous chunk load. As of 7.8.0, the framework
     * submits an asynchronous teleport at expiry, so completion may follow the countdown.
     * Moving or changing worlds during a positive countdown cancels it. A zero delay
     * skips movement checks. Once submitted to Paper,
     * a teleport is no longer a pending countdown.
     * The framework's implementation replaces any pending countdown for the same player
     * without showing a failure title for the replaced countdown.
     * If the server refuses the teleport at the end of the countdown, the implementation shows
     * a failure title and leaves the player's last successful teleport location unchanged.
     *
     * @param player   player
     * @param location location
     * @param delay    delay
     */
    void delayTeleport(Player player, Location location, int delay);

    /**
     * Teleports the player immediately, like {@link #teleport(Player, Location)}, and reports whether
     * the player moved. The titles, sound and recorded location are the same.
     *
     * @param player   player
     * @param location destination
     * @return {@link TeleportResult#MOVED}, {@link TeleportResult#REFUSED}, or
     *         {@link TeleportResult#PLAYER_LEFT} if the player is not online, in which case nothing is
     *         attempted; never {@link TeleportResult#CANCELLED}
     * @throws UnsupportedOperationException if a custom implementation of this service cannot report results
     * @since 7.10.0
     */
    default TeleportResult teleportNow(Player player, Location location) {
        throw new UnsupportedOperationException("This teleport service cannot report teleport results.");
    }

    /**
     * Starts a warm-up with the framework's countdown text, in which any movement cancels the teleport.
     * Same as {@code startWarmup(player, location, seconds, 0, null)}.
     *
     * @param player   player
     * @param location destination
     * @param seconds  length of the warm-up in seconds
     * @return the running warm-up
     * @throws IllegalArgumentException      if {@code seconds} is negative
     * @throws UnsupportedOperationException if a custom implementation of this service has no warm-ups
     * @since 7.10.0
     */
    default TeleportWarmup startWarmup(Player player, Location location, int seconds) {
        return startWarmup(player, location, seconds, 0, null);
    }

    /**
     * Starts a warm-up like {@link #delayTeleport(Player, Location, int)} that can be cancelled and
     * reports its result. Call it on the server thread. It replaces a pending countdown of the same
     * player, however that one was started; the replaced one ends as {@link TeleportResult#CANCELLED}.
     *
     * <p>Movement is measured as the straight-line distance, height included, from where the player
     * stood when the warm-up started. It is checked about twice a second and again before the move.
     * Turning the head does not count. Changing worlds always cancels. Zero seconds skips the countdown
     * and the movement check, and moves the player on the next tick.
     *
     * <p>{@code countdown} is called on the server thread once for every full second left, from
     * {@code seconds} down to 1, and its title is shown in place of the framework's title and subtitle.
     * It must not return {@code null}. If it throws, the failure is logged and the warm-up ends as
     * {@link TeleportResult#CANCELLED}. The framework's success and failure titles are still shown.
     *
     * @param player        player
     * @param location      destination
     * @param seconds       length of the warm-up in seconds
     * @param moveTolerance how many blocks the player may be away from the starting point; 0 cancels on
     *                      any movement
     * @param countdown     the title to show for the given number of seconds left, or {@code null} for the
     *                      framework's own text
     * @return the running warm-up
     * @throws IllegalArgumentException      if {@code seconds} or {@code moveTolerance} is negative, or
     *                                       {@code moveTolerance} is not a number
     * @throws UnsupportedOperationException if a custom implementation of this service has no warm-ups
     * @since 7.10.0
     */
    default TeleportWarmup startWarmup(Player player, Location location, int seconds, double moveTolerance,
                                       @Nullable IntFunction<Title> countdown) {
        throw new UnsupportedOperationException("This teleport service does not support warm-ups.");
    }

    /**
     * Gets the player's location before their last successful teleport through this service.
     *
     * @param uuid player uuid
     * @return a copy of the last teleport location, or empty if none is recorded
     */
    Optional<Location> getLastTeleportLocation(UUID uuid);
}
