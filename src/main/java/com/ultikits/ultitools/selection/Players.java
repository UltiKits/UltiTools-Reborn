package com.ultikits.ultitools.selection;

import java.util.Comparator;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.selection.internal.PlayerHandleImpl;
import com.ultikits.ultitools.selection.internal.SelectionSupport;

/**
 * Entry points for selecting players.
 *
 * <p>Selection factories return live selections and may be called from any thread. Terminal
 * operations must be called on the thread that owns the queried worlds and entities; on Paper
 * this is the server thread. Use {@link Selection#snapshot()} there when the result is needed
 * later from another thread.
 *
 * <p>Queries never include offline players. Player names are sorted case-insensitively, with the
 * UUID as a tie-breaker, so that {@link Selection#limit(int)} is deterministic.
 *
 * @since 7.6.0
 */
@ApiStatus.Experimental
public final class Players {

    private record NamedPlayer(Player player, String name) {
        NamedPlayer(Player player) {
            this(player, player.getName().toLowerCase(Locale.ROOT));
        }
    }

    private static final Comparator<NamedPlayer> NAME_ORDER =
            Comparator.comparing(NamedPlayer::name).thenComparing(match -> match.player().getUniqueId());

    private Players() {
    }

    /**
     * Selects the players returned by {@link Bukkit#getOnlinePlayers()}, ordered by name.
     *
     * @return a live selection of online players
     */
    public static LiveSelection<Player> online() {
        return byName(player -> true);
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
        return OrderedSelection.near(anchor, radius, world -> Bukkit.getOnlinePlayers());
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
        return byName(player -> player.hasPermission(node));
    }

    /**
     * Selects the online players that {@code viewer} can see, ordered by name, for example for a list or a
     * recipient check that must not reveal a vanished player.
     *
     * <p>For a player this is {@link Player#canSee(Player)} and includes the viewer. The selection keeps only the
     * viewer's UUID and is empty while they are offline. Every other sender, such as the console, sees everyone.
     *
     * @param viewer who the players are shown to
     * @return a live selection of visible players
     * @throws NullPointerException if {@code viewer} is {@code null}
     * @since 7.10.0
     */
    public static LiveSelection<Player> visibleTo(CommandSender viewer) {
        Objects.requireNonNull(viewer, "viewer");
        if (!(viewer instanceof Player player)) {
            return online();
        }
        UUID uuid = player.getUniqueId();
        return byName(() -> {
            Player current = Bukkit.getPlayer(uuid);
            return current == null ? Stream.empty() : onlinePlayers().filter(current::canSee);
        });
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

    private static LiveSelection<Player> byName(Predicate<Player> include) {
        return byName(() -> onlinePlayers().filter(include));
    }

    private static LiveSelection<Player> byName(Supplier<Stream<Player>> players) {
        return OrderedSelection.ordered(players, NamedPlayer::new, NAME_ORDER, NamedPlayer::player);
    }

    private static Stream<Player> onlinePlayers() {
        return Bukkit.getOnlinePlayers().stream().map(Player.class::cast);
    }
}
