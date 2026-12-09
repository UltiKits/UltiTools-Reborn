package com.ultikits.ultitools.selection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.selection.internal.LiveSelectionImpl;
import com.ultikits.ultitools.selection.internal.PlayerHandleImpl;
import com.ultikits.ultitools.selection.internal.SelectionSupport;

/**
 * Entry points for selecting players.
 *
 * <p>All factory methods return live selections and may be called from any thread. Terminal
 * operations require the Paper server thread; use {@link Selection#snapshot()} there when the
 * result is needed later from another thread.
 *
 * <p>Queries never include offline players. Player names are sorted case-insensitively, with the
 * UUID as a tie-breaker, so that {@link Selection#limit(int)} is deterministic.
 *
 * @since 7.6.0
 */
@ApiStatus.Experimental
public final class Players {

    private static final Comparator<Player> NAME_ORDER =
            Comparator.comparing((Player player) -> player.getName().toLowerCase(Locale.ROOT))
                    .thenComparing(Player::getUniqueId);

    private Players() {
    }

    /**
     * Selects every player currently online.
     *
     * <p>This is a synonym of {@link #online()} and is live.
     *
     * @return a live selection of online players
     */
    public static LiveSelection<Player> all() {
        return online();
    }

    /**
     * Selects every player currently online, ordered by name.
     *
     * @return a live selection of online players
     */
    public static LiveSelection<Player> online() {
        return new LiveSelectionImpl<>(Players::queryOnline);
    }

    /**
     * Selects online players inside a sphere around the given location, nearest first.
     *
     * <p>Only players in the same world as the location are considered. The radius is a
     * three-dimensional distance; zero selects players at exactly the anchor position. The
     * location is copied when this method is called, so later mutation of the argument does not
     * change the selection. The selection keeps
     * only the world's UID: while that world is not loaded the selection is empty (see
     * {@link LiveSelection}).
     *
     * @param location anchor location; it must have a world
     * @param radius   non-negative, finite radius
     * @return a live selection in distance order
     * @throws NullPointerException     if {@code location} or its world is {@code null}
     * @throws IllegalArgumentException if {@code radius} is negative, NaN or infinite
     */
    public static LiveSelection<Player> near(Location location, double radius) {
        SelectionSupport.requireRadius(radius);
        SelectionSupport.SpatialAnchor anchor = SelectionSupport.SpatialAnchor.of(location);
        return new LiveSelectionImpl<>(() -> queryNear(anchor, radius));
    }

    /**
     * Selects online players that currently have the given permission, ordered by name.
     *
     * @param permission permission node
     * @return a live selection of matching players
     * @throws NullPointerException     if {@code permission} is {@code null}
     * @throws IllegalArgumentException if {@code permission} is blank
     */
    public static LiveSelection<Player> withPermission(String permission) {
        String node = SelectionSupport.requirePermission(permission);
        return new LiveSelectionImpl<>(() -> queryPermission(node));
    }

    /**
     * Returns a live handle for one player UUID. The handle is never {@code null}; it reports
     * itself absent while the player is offline.
     *
     * @param uuid player UUID
     * @return a live player handle
     * @throws NullPointerException if {@code uuid} is {@code null}
     */
    public static PlayerHandle of(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return new PlayerHandleImpl(uuid);
    }

    private static List<Player> queryOnline() {
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        players.sort(NAME_ORDER);
        return players;
    }

    private static List<Player> queryNear(SelectionSupport.SpatialAnchor anchor, double radius) {
        double limit = radius * radius;
        List<Player> result = new ArrayList<>();
        if (anchor.resolveWorld() == null) {
            return result;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!anchor.sameWorld(player.getWorld())) {
                continue;
            }
            if (anchor.distanceSquared(player.getLocation()) <= limit) {
                result.add(player);
            }
        }
        result.sort((left, right) -> {
            int byDistance = Double.compare(
                    anchor.distanceSquared(left.getLocation()),
                    anchor.distanceSquared(right.getLocation()));
            return byDistance != 0
                    ? byDistance
                    : left.getUniqueId().compareTo(right.getUniqueId());
        });
        return result;
    }

    private static List<Player> queryPermission(String permission) {
        List<Player> result = new ArrayList<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.hasPermission(permission)) {
                result.add(player);
            }
        }
        result.sort(NAME_ORDER);
        return result;
    }
}
