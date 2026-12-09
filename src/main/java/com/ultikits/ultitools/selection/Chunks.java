package com.ultikits.ultitools.selection;

import java.util.ArrayList;
import java.util.List;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.selection.internal.LiveSelectionImpl;
import com.ultikits.ultitools.selection.internal.SelectionSupport;

/**
 * Entry points for selecting chunks.
 *
 * <p>Selections are live and only inspect already loaded chunks. A query never loads a chunk as
 * a side effect; unloaded chunks inside the radius are simply absent. Use Paper's chunk loading
 * APIs first when unloaded chunks must be included.
 *
 * @since 7.6.0
 */
@ApiStatus.Experimental
public final class Chunks {

    private Chunks() {
    }

    /**
     * Selects loaded chunks inside a square (Chebyshev) radius around the location's chunk.
     *
     * <p>Only chunks in the location's world are considered. Radius zero selects the containing
     * chunk. The center chunk is copied when this method is called, so later mutation of the
     * location does not change the selection. Results are ordered by squared chunk-coordinate
     * distance from the center, then by X and Z. The selection keeps only the world's UID: while
     * that world is not loaded the selection is empty (see {@link LiveSelection}).
     *
     * @param location anchor location; it must have a world
     * @param radius   non-negative chunk radius
     * @return a live selection of loaded chunks
     * @throws NullPointerException     if {@code location} or its world is {@code null}
     * @throws IllegalArgumentException if {@code radius} is negative
     */
    public static LiveSelection<Chunk> inRadius(Location location, int radius) {
        if (radius < 0) {
            throw new IllegalArgumentException("radius must not be negative: " + radius);
        }
        SelectionSupport.ChunkAnchor anchor = SelectionSupport.ChunkAnchor.of(location);
        return new LiveSelectionImpl<>(() -> query(anchor, radius));
    }

    private static List<Chunk> query(SelectionSupport.ChunkAnchor anchor, int radius) {
        List<Chunk> result = new ArrayList<>();
        World world = anchor.resolveWorld();
        if (world == null) {
            return result;
        }
        long width = 2L * radius + 1;
        if (radius == 0 || width <= world.getChunkCount() / width) {
            for (int chunkX = anchor.chunkX() - radius; chunkX <= anchor.chunkX() + radius; chunkX++) {
                for (int chunkZ = anchor.chunkZ() - radius; chunkZ <= anchor.chunkZ() + radius; chunkZ++) {
                    if (world.isChunkLoaded(chunkX, chunkZ)) {
                        result.add(world.getChunkAt(chunkX, chunkZ, false));
                    }
                }
            }
        } else {
            for (Chunk chunk : world.getLoadedChunks()) {
                if (anchor.contains(chunk.getX(), chunk.getZ(), radius)) {
                    result.add(chunk);
                }
            }
        }
        result.sort((left, right) -> {
            int byDistance = Long.compare(
                    anchor.distanceSquared(left.getX(), left.getZ()),
                    anchor.distanceSquared(right.getX(), right.getZ()));
            if (byDistance != 0) {
                return byDistance;
            }
            int byX = Integer.compare(left.getX(), right.getX());
            return byX != 0 ? byX : Integer.compare(left.getZ(), right.getZ());
        });
        return result;
    }
}
