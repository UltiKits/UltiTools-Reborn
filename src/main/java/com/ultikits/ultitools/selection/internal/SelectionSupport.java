package com.ultikits.ultitools.selection.internal;

import java.util.Objects;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

/** Shared validation and thread-affinity helpers for the selection API. */
public final class SelectionSupport {

    private SelectionSupport() {
    }

    /**
     * Requires the calling thread to be the Paper server thread.
     *
     * @throws IllegalStateException when the server is not running or the caller is not on the
     *                               server thread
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

    /** Captured world and coordinates; never exposes the caller's mutable {@link Location}. */
    public record SpatialAnchor(World world, double x, double y, double z) {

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
            return new SpatialAnchor(world, location.getX(), location.getY(), location.getZ());
        }

        /**
         * Returns whether the given world is the anchor world.
         *
         * @param other world to compare
         * @return {@code true} when both worlds have the same UID
         */
        public boolean sameWorld(World other) {
            return other != null && world.getUID().equals(other.getUID());
        }

        /**
         * Returns the squared three-dimensional distance from this anchor to a location.
         *
         * @param location candidate location
         * @return squared distance
         */
        public double distanceSquared(Location location) {
            double dx = location.getX() - x;
            double dy = location.getY() - y;
            double dz = location.getZ() - z;
            return dx * dx + dy * dy + dz * dz;
        }

        /**
         * Returns a fresh location for Bukkit query calls.
         *
         * @return a copy of the anchor as a location
         */
        public Location toLocation() {
            return new Location(world, x, y, z);
        }
    }

    /** Captured world and chunk coordinates. */
    public record ChunkAnchor(World world, int chunkX, int chunkZ) {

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
            return new ChunkAnchor(world, location.getBlockX() >> 4, location.getBlockZ() >> 4);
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
