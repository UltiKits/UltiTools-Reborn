package com.ultikits.ultitools.selection.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.jetbrains.annotations.Nullable;

/** Shared validation and thread-affinity helpers for the selection API. */
public final class SelectionSupport {

    private SelectionSupport() {
    }

    /**
     * Enforces the requirement that calls run on the thread that owns the queried worlds and
     * entities; on Paper this is the server thread.
     *
     * @throws IllegalStateException when the server is not running or the caller does not own
     *                               the queried worlds and entities
     */
    public static void requireServerThread() {
        if (Bukkit.getServer() == null) {
            throw new IllegalStateException("Server is not running");
        }
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("Selection access must run on the server thread");
        }
    }

    /**
     * Rejects a radius that is negative, NaN or infinite.
     *
     * @param radius radius to validate
     * @throws IllegalArgumentException when the radius is not a finite non-negative number
     */
    public static void requireRadius(double radius) {
        if (!Double.isFinite(radius) || radius < 0) {
            throw new IllegalArgumentException("radius must be finite and non-negative: " + radius);
        }
    }

    /**
     * Rejects a null or blank permission string.
     *
     * @param permission permission to validate
     * @return the validated permission
     * @throws NullPointerException     when {@code permission} is {@code null}
     * @throws IllegalArgumentException when {@code permission} is blank
     */
    public static String requirePermission(String permission) {
        Objects.requireNonNull(permission, "permission");
        if (permission.isBlank()) {
            throw new IllegalArgumentException("permission must not be blank");
        }
        return permission;
    }

    /**
     * Resolves a captured world UID to the currently loaded world.
     *
     * @param worldId captured world UID
     * @return the loaded world, or {@code null} while no world with that UID is loaded
     */
    public static @Nullable World resolveWorld(UUID worldId) {
        return Bukkit.getWorld(worldId);
    }

    /**
     * Captured world UID and coordinates; never exposes the caller's mutable {@link Location}.
     * Only the world UID is kept, so a stored live selection does not keep an unloaded world in
     * memory; the world is resolved again on every query.
     */
    public record SpatialAnchor(UUID worldId, double x, double y, double z) {

        /**
         * Copies a location into an immutable anchor.
         *
         * @param location source location
         * @return the captured anchor
         * @throws NullPointerException when the location or its world is {@code null}
         */
        public static SpatialAnchor of(Location location) {
            Objects.requireNonNull(location, "location");
            World world = Objects.requireNonNull(location.getWorld(), "location.world");
            return new SpatialAnchor(
                    world.getUID(), location.getX(), location.getY(), location.getZ());
        }

        /**
         * Resolves the anchor world now.
         *
         * @return the loaded world, or {@code null} while it is not loaded
         */
        public @Nullable World resolveWorld() {
            return SelectionSupport.resolveWorld(worldId);
        }

        /**
         * Finds candidates in the same world and radius, ordered by distance and then UUID.
         *
         * @param candidates objects to check
         * @param radius validated non-negative, finite radius
         * @param <T> candidate entity type
         * @return matching entities in distance order
         */
        public <T extends Entity> List<T> nearest(Iterable<? extends T> candidates, double radius) {
            double limit = radius * radius;
            List<DistanceMatch<T>> matches = new ArrayList<>();
            for (T candidate : candidates) {
                if (!sameWorld(candidate.getWorld())) {
                    continue;
                }
                Location location = candidate.getLocation();
                double distance = distanceSquared(location);
                if (radius == 0.0 ? atAnchor(location) : distance <= limit) {
                    matches.add(new DistanceMatch<>(candidate, distance));
                }
            }
            matches.sort(Comparator.comparingDouble(DistanceMatch<T>::distanceSquared)
                    .thenComparing(match -> match.entity().getUniqueId()));
            return matches.stream().map(DistanceMatch::entity).toList();
        }

        private boolean sameWorld(@Nullable World other) {
            return other != null && worldId.equals(other.getUID());
        }

        private boolean atAnchor(Location location) {
            return location.getX() == x && location.getY() == y && location.getZ() == z;
        }

        private double distanceSquared(Location location) {
            double dx = location.getX() - x;
            double dy = location.getY() - y;
            double dz = location.getZ() - z;
            return dx * dx + dy * dy + dz * dz;
        }

        /**
         * Returns a fresh location in the given (resolved) world for Bukkit query calls.
         *
         * @param world the resolved anchor world
         * @return a copy of the anchor as a location
         */
        public Location toLocation(World world) {
            return new Location(world, x, y, z);
        }

        private record DistanceMatch<T extends Entity>(T entity, double distanceSquared) {
        }
    }

    /**
     * Captured world UID and chunk coordinates. Only the world UID is kept; the world is resolved
     * again on every query.
     */
    public record ChunkAnchor(UUID worldId, int chunkX, int chunkZ) {

        /**
         * Captures the chunk containing a location.
         *
         * @param location source location
         * @return the captured chunk anchor
         * @throws NullPointerException when the location or its world is {@code null}
         */
        public static ChunkAnchor of(Location location) {
            Objects.requireNonNull(location, "location");
            World world = Objects.requireNonNull(location.getWorld(), "location.world");
            return new ChunkAnchor(
                    world.getUID(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
        }

        /**
         * Resolves the anchor world now.
         *
         * @return the loaded world, or {@code null} while it is not loaded
         */
        public @Nullable World resolveWorld() {
            return SelectionSupport.resolveWorld(worldId);
        }

        /**
         * Returns whether a chunk is inside the given square (Chebyshev) radius.
         *
         * @param candidateX candidate chunk X
         * @param candidateZ candidate chunk Z
         * @param radius     non-negative radius
         * @return {@code true} when both coordinate deltas are at most {@code radius}
         */
        public boolean contains(int candidateX, int candidateZ, int radius) {
            long dx = (long) candidateX - chunkX;
            long dz = (long) candidateZ - chunkZ;
            return Math.abs(dx) <= radius && Math.abs(dz) <= radius;
        }

        /**
         * Returns the squared chunk-coordinate distance from this anchor.
         *
         * @param candidateX candidate chunk X
         * @param candidateZ candidate chunk Z
         * @return squared chunk-coordinate distance
         */
        public long distanceSquared(int candidateX, int candidateZ) {
            long dx = (long) candidateX - chunkX;
            long dz = (long) candidateZ - chunkZ;
            return dx * dx + dz * dz;
        }
    }
}
