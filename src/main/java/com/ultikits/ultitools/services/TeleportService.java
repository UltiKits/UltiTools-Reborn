package com.ultikits.ultitools.services;

import com.ultikits.ultitools.interfaces.BaseService;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Optional;
import java.util.UUID;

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
     * Gets the player's location before their last successful teleport through this service.
     *
     * @param uuid player uuid
     * @return last teleport location
     */
    Optional<Location> getLastTeleportLocation(UUID uuid);
}
