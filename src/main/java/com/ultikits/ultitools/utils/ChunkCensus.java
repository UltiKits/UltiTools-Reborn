package com.ultikits.ultitools.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.function.Supplier;
import org.bukkit.Chunk;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.jetbrains.annotations.ApiStatus;

/**
 * Counts the entities and block entities of every loaded chunk, one short {@link #step()} at a time; internal, not for
 * module use. {@link ServerScanHandler} decides how many steps a tick gets.
 *
 * <p><b>Never loads a chunk.</b> {@link World#getLoadedChunks()} and {@link Chunk#getEntities()} only read what is in
 * memory, but {@link Chunk#getTileEntities()} and {@link Block#getType()} load a chunk that is gone. A chunk cannot
 * unload in the middle of a scheduled task, so a chunk is checked when it is opened and again when a later tick goes on
 * with it ({@link #newTick()}).</p>
 *
 * <p>The world may change between ticks. A chunk or world that unloads before its turn counts as scanned and empty;
 * what was already counted stays.</p>
 *
 * <p>Not thread-safe: the owner guards it. The stepping methods run on the server thread.</p>
 */
@ApiStatus.Internal
final class ChunkCensus {

    static final int MAX_TYPES = 200;
    static final int MAX_CHUNKS = 25;
    static final int MAX_TOP = 5;
    static final long MAX_COUNT = 10_000_000L;
    /** Entities or block entities counted between two looks at the clock. */
    static final int BATCH = 32;

    private static final int MAX_NAME = 128;
    private static final int MAX_CHUNK_COORDINATE = 1_875_000;
    private static final double MAX_HORIZONTAL = 30_000_000.0;
    private static final double MIN_Y = -2048.0;
    private static final double MAX_Y = 4096.0;

    /** Most first; ties in a fixed order, so the same server state gives the same list. */
    private static final Comparator<Tally> FULLEST_FIRST = Comparator.comparingInt(Tally::total).reversed()
            .thenComparing(tally -> tally.world).thenComparingInt(tally -> tally.x).thenComparingInt(tally -> tally.z);

    private final Supplier<List<World>> worlds;
    private Set<World> loadedWorlds = Set.of();
    /** Worlds whose chunks are not listed yet; {@code null} before the first step. */
    private Queue<World> unlisted;
    private final Queue<Chunk> uncounted = new ArrayDeque<>();
    private Tally open;

    private int chunksTotal;
    private int chunksScanned;
    private final Map<Keyed, Integer> entityTypes = new HashMap<>();
    private final Map<Keyed, Integer> blockTypes = new HashMap<>();
    /** The fullest chunks so far, the least full of them at the head. */
    private final Queue<Tally> fullest = new PriorityQueue<>(FULLEST_FIRST.reversed());

    /** One chunk being counted, or the finished count of one. */
    private static final class Tally {
        private final Chunk chunk;
        private final String world;
        private final int x;
        private final int z;
        private Entity[] pendingEntities;
        /** {@code null} until the entities are counted. */
        private List<Block> pendingBlocks;
        private int next;
        private int entities;
        private int blocks;
        private final Map<Keyed, Integer> types = new HashMap<>();
        private JsonObject at;

        Tally(Chunk chunk) {
            this.chunk = chunk;
            this.world = chunk.getWorld().getName();
            this.x = chunk.getX();
            this.z = chunk.getZ();
            this.pendingEntities = chunk.getEntities();
            if (pendingEntities.length > 0) {
                Entity first = pendingEntities[0];
                at = position(first.getX(), first.getY(), first.getZ());
            }
        }

        int total() {
            return entities + blocks;
        }
    }

    /** @param worlds the worlds that are loaded now */
    ChunkCensus(Supplier<List<World>> worlds) {
        this.worlds = worlds;
    }

    /** Looks again at what is still loaded. Must run before the first step of every tick. */
    void newTick() {
        loadedWorlds = new HashSet<>(worlds.get());
        if (open != null && !isLoaded(open.chunk)) {
            close();
        }
    }

    /**
     * Does one short piece of work: lists one world's chunks, opens one chunk, or counts at most {@link #BATCH} of its
     * entities or block entities.
     *
     * @return whether anything is left to do
     */
    boolean step() {
        if (unlisted == null) {
            unlisted = new ArrayDeque<>(worlds.get());
        } else if (!unlisted.isEmpty()) {
            list(unlisted.remove());
        } else if (open != null) {
            count(open);
        } else if (!uncounted.isEmpty()) {
            Chunk chunk = uncounted.remove();
            if (isLoaded(chunk)) {
                open = new Tally(chunk);
            } else {
                chunksScanned++;
            }
        }
        return !unlisted.isEmpty() || open != null || !uncounted.isEmpty();
    }

    private void list(World world) {
        if (loadedWorlds.contains(world)) {
            Collections.addAll(uncounted, world.getLoadedChunks());
            chunksTotal = uncounted.size();
        }
    }

    private boolean isLoaded(Chunk chunk) {
        World world = chunk.getWorld();
        return loadedWorlds.contains(world) && world.isChunkLoaded(chunk.getX(), chunk.getZ());
    }

    private void count(Tally tally) {
        if (tally.pendingBlocks == null) {
            int end = Math.min(tally.next + BATCH, tally.pendingEntities.length);
            for (; tally.next < end; tally.next++) {
                tally.entities++;
                EntityType type = tally.pendingEntities[tally.next].getType();
                if (type != EntityType.UNKNOWN) { // it has no id to report
                    add(type, tally.types, entityTypes);
                }
            }
            if (end == tally.pendingEntities.length) {
                tally.pendingEntities = null;
                tally.pendingBlocks = blockEntities(tally.chunk);
                tally.next = 0;
            }
            return;
        }
        int end = Math.min(tally.next + BATCH, tally.pendingBlocks.size());
        for (; tally.next < end; tally.next++) {
            Block block = tally.pendingBlocks.get(tally.next);
            Material type = block.getType();
            if (type.isAir()) { // broken since the chunk was opened
                continue;
            }
            if (tally.at == null) {
                tally.at = position(block.getX(), block.getY(), block.getZ());
            }
            tally.blocks++;
            add(type, tally.types, blockTypes);
        }
        if (end == tally.pendingBlocks.size()) {
            close();
        }
    }

    /** The filter sees every block entity's block and turns all of them down, so the server builds no block states. */
    private static List<Block> blockEntities(Chunk chunk) {
        List<Block> blocks = new ArrayList<>();
        chunk.getTileEntities(block -> {
            blocks.add(block);
            return false;
        }, false);
        return blocks;
    }

    private static void add(Keyed type, Map<Keyed, Integer> chunk, Map<Keyed, Integer> server) {
        chunk.merge(type, 1, Integer::sum);
        server.merge(type, 1, Integer::sum);
    }

    private void close() {
        chunksScanned++;
        keep(open);
        open = null;
    }

    /** Keeps a chunk while it is among the fullest and the contract can carry its place. */
    private void keep(Tally tally) {
        tally.pendingEntities = null;
        tally.pendingBlocks = null;
        if (tally.total() == 0 || tally.world.isEmpty() || tally.world.length() > MAX_NAME
                || Math.abs(tally.x) > MAX_CHUNK_COORDINATE || Math.abs(tally.z) > MAX_CHUNK_COORDINATE) {
            return;
        }
        fullest.add(tally);
        if (fullest.size() > MAX_CHUNKS) {
            fullest.remove();
        }
    }

    int chunksTotal() {
        return chunksTotal;
    }

    int chunksScanned() {
        return chunksScanned;
    }

    /**
     * Ends the count and adds what it found to the contract's {@code data} object, inside the contract's limits. A
     * chunk that was only partly counted is included with what was counted, but not in {@code chunksScanned}.
     *
     * @param data the object to fill
     */
    void finish(JsonObject data) {
        if (open != null) {
            keep(open);
            open = null;
        }
        data.addProperty("chunksScanned", Math.min(chunksScanned, MAX_COUNT));
        data.addProperty("chunksTotal", Math.min(chunksTotal, MAX_COUNT));
        data.add("entities", types(entityTypes, MAX_TYPES));
        data.add("blockEntities", types(blockTypes, MAX_TYPES));
        JsonArray chunks = new JsonArray();
        fullest.stream().sorted(FULLEST_FIRST).forEach(tally -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("world", tally.world);
            entry.addProperty("x", tally.x);
            entry.addProperty("z", tally.z);
            entry.addProperty("entities", Math.min(tally.entities, MAX_COUNT));
            entry.addProperty("blockEntities", Math.min(tally.blocks, MAX_COUNT));
            entry.add("top", types(tally.types, MAX_TOP));
            entry.add("at", tally.at == null ? JsonNull.INSTANCE : tally.at);
            chunks.add(entry);
        });
        data.add("chunks", chunks);
    }

    /** The most frequent types, most first and then by id; a type whose id the contract cannot carry is left out. */
    private static JsonArray types(Map<Keyed, Integer> counts, int limit) {
        JsonArray types = new JsonArray();
        counts.entrySet().stream()
                .map(entry -> Map.entry(entry.getKey().getKey().toString(), entry.getValue()))
                .filter(entry -> entry.getKey().length() <= MAX_NAME)
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .forEach(entry -> {
                    JsonObject type = new JsonObject();
                    type.addProperty("type", entry.getKey());
                    type.addProperty("count", Math.min(entry.getValue(), MAX_COUNT));
                    types.add(type);
                });
        return types;
    }

    /** @return the position, or {@code null} when it is outside the contract's range or not a number */
    private static JsonObject position(double x, double y, double z) {
        if (!(Math.abs(x) <= MAX_HORIZONTAL && Math.abs(z) <= MAX_HORIZONTAL && y >= MIN_Y && y <= MAX_Y)) {
            return null;
        }
        JsonObject at = new JsonObject();
        at.addProperty("x", x);
        at.addProperty("y", y);
        at.addProperty("z", z);
        return at;
    }
}
