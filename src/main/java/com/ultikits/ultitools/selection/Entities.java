package com.ultikits.ultitools.selection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.selection.internal.EntityHandleImpl;
import com.ultikits.ultitools.selection.internal.LiveSelectionImpl;
import com.ultikits.ultitools.selection.internal.SelectionSupport;

/**
 * Entry points for selecting entities.
 *
 * <p>Selection factories return live selections. Queries inspect loaded entities only; entities
 * in unloaded chunks are not represented. Players are entities in Bukkit and are included by
 * {@link #near(Location, double)}, {@link #type(EntityType)} and {@link #inWorld(World)}; filter
 * them out with {@code filter(entity -> !(entity instanceof Player))} when only non-player
 * entities are wanted.
 *
 * <p>{@link #type(EntityType)} and {@link #inWorld(World)} return UUID order so that
 * {@link Selection#limit(int)} is deterministic. {@link #near(Location, double)} returns distance
 * order, then UUID order for ties.
 *
 * @since 7.6.0
 */
@ApiStatus.Experimental
public final class Entities {

    private static final Comparator<Entity> UUID_ORDER =
            Comparator.comparing(Entity::getUniqueId);

    /** Avoids an oversized bounding-box query for very large radii. */
    private static final double MAX_SPATIAL_RADIUS = 30_000_000.0;

    /** Candidate search extent for a point query, before exact position filtering. */
    private static final double POINT_QUERY_EXTENT = 1.0;

    private Entities() {
    }

    /**
     * Selects entities inside a sphere around the given location, nearest first.
     *
     * <p>Only entities in the same world as the location are considered, and players are
     * included. The radius is a three-dimensional distance; zero selects entities at exactly the
     * anchor position. The location is copied when this method is called, so later mutation of
     * the argument does not change the selection. The selection keeps
     * only the world's UID: while that world is not loaded the selection is empty (see
     * {@link LiveSelection}).
     *
     * @param location anchor location; it must have a world
     * @param radius   non-negative, finite radius
     * @return a live selection in distance order
     * @throws NullPointerException     if {@code location} or its world is {@code null}
     * @throws IllegalArgumentException if {@code radius} is negative, NaN or infinite
     */
    public static LiveSelection<Entity> near(Location location, double radius) {
        SelectionSupport.requireRadius(radius);
        SelectionSupport.SpatialAnchor anchor = SelectionSupport.SpatialAnchor.of(location);
        return new LiveSelectionImpl<>(() -> queryNear(anchor, radius));
    }

    /**
     * Selects entities of one type across every loaded world, in UUID order.
     *
     * @param type entity type
     * @return a live selection of matching entities
     * @throws NullPointerException if {@code type} is {@code null}
     */
    public static LiveSelection<Entity> type(EntityType type) {
        Objects.requireNonNull(type, "type");
        return new LiveSelectionImpl<>(() -> queryType(type));
    }

    /**
     * Selects all entities in one world, in UUID order.
     *
     * <p>The selection keeps only the world's UID, not the world object: while that world is not
     * loaded the selection is empty (see {@link LiveSelection}).
     *
     * @param world loaded world
     * @return a live selection of the world's entities
     * @throws NullPointerException if {@code world} is {@code null}
     */
    public static LiveSelection<Entity> inWorld(World world) {
        Objects.requireNonNull(world, "world");
        UUID worldId = world.getUID();
        return new LiveSelectionImpl<>(() -> queryWorld(worldId));
    }

    /**
     * Returns a live handle for one entity UUID. The handle is never {@code null}; it reports
     * itself absent while the entity is not loaded.
     *
     * @param uuid entity UUID
     * @return a live entity handle
     * @throws NullPointerException if {@code uuid} is {@code null}
     */
    public static EntityHandle of(UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        return new EntityHandleImpl(uuid);
    }

    private static List<Entity> queryType(EntityType type) {
        List<Entity> result = new ArrayList<>();
        for (World world : Bukkit.getWorlds()) {
            for (Entity entity : world.getEntities()) {
                if (entity.getType() == type) {
                    result.add(entity);
                }
            }
        }
        result.sort(UUID_ORDER);
        return result;
    }

    private static List<Entity> queryWorld(UUID worldId) {
        World world = SelectionSupport.resolveWorld(worldId);
        if (world == null) {
            return new ArrayList<>();
        }
        List<Entity> result = new ArrayList<>(world.getEntities());
        result.sort(UUID_ORDER);
        return result;
    }

    private static List<Entity> queryNear(SelectionSupport.SpatialAnchor anchor, double radius) {
        World world = anchor.resolveWorld();
        if (world == null) {
            return List.of();
        }
        double extent = radius == 0.0 ? POINT_QUERY_EXTENT : Math.nextUp(radius);
        Collection<Entity> candidates = extent > MAX_SPATIAL_RADIUS
                ? world.getEntities()
                : world.getNearbyEntities(anchor.toLocation(world), extent, extent, extent);
        return anchor.nearest(candidates, radius);
    }
}
