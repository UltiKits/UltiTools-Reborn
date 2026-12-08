package com.ultikits.ultitools.selection;

import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/**
 * A live reference to one player, resolved by UUID.
 *
 * <p>Usage:
 * <pre>{@code
 * PlayerHandle player = Players.of(uuid);
 * if (player.isPresent()) {
 *     player.name().get();
 *     player.health().set(20);
 *     player.teleport(destination);
 * }
 * }</pre>
 *
 * <p>All methods except {@link #uuid()} and obtaining an accessor object require the Paper
 * server thread. Accessors resolve the current online player on every read or write.
 *
 * @since 7.3.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface PlayerHandle extends Handle<Player> {

    /**
     * Returns the stable player identifier.
     *
     * @return the player UUID
     */
    UUID uuid();

    /**
     * Returns a read-only view of the player's current name.
     *
     * @return the name accessor
     */
    ReadOnlyProperty<String> name();

    /**
     * Returns a view of the player's current health.
     *
     * <p>{@link NumericProperty#set(double)} delegates range validation to Bukkit's
     * {@link Player#setHealth(double)}; NaN and infinite values are rejected by this API before
     * the server is touched.
     *
     * @return the health accessor
     */
    NumericProperty health();

    /**
     * Returns a read-only view of the player's current location. Each read returns a copy.
     *
     * @return the location accessor
     */
    ReadOnlyProperty<Location> location();

    /**
     * Teleports the player to the destination.
     *
     * @param destination target location; its world must not be {@code null}
     * @return the result reported by Bukkit's {@link Player#teleport(Location)}
     * @throws NullPointerException     if {@code destination} or its world is {@code null}
     * @throws IllegalStateException    if the call is not on the server thread, or the server is
     *                                  not running
     * @throws java.util.NoSuchElementException if the player is not online
     */
    boolean teleport(Location destination);
}
