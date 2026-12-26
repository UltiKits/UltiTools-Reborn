package com.ultikits.ultitools.utils;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;

/**
 * Worlds for the scan tests, behaving as Paper 26.3's bytecode does where it matters: asking an unloaded chunk for its
 * block entities, or a block in it for its type, loads the chunk ({@link #chunkLoads}). Every server call the scan is
 * not meant to make throws. Calls that take time on a server move the fake clock.
 */
final class ScanWorldFixture {

    /** What reading one entity or one block entity costs. */
    static final long ITEM_NANOS = 1_000L;
    /** What opening one chunk costs. */
    static final long CHUNK_NANOS = 5_000L;

    final AtomicLong nanos = new AtomicLong(1L);
    final List<World> worlds = new ArrayList<>();
    /** How often a call would have loaded a chunk. */
    int chunkLoads;
    int openedChunks;

    /** One world whose chunks the test loads and unloads. */
    final class TestWorld {
        final Map<List<Integer>, TestChunk> loaded = new LinkedHashMap<>();
        final World world;
        /** Replaces the list of loaded chunks when set. */
        Chunk[] listed;

        TestWorld(String name) {
            world = proxy(World.class, (self, method, args) -> switch (method.getName()) {
                case "getName" -> name;
                case "getLoadedChunks" -> listed != null ? listed
                        : loaded.values().stream().map(chunk -> chunk.chunk).toArray(Chunk[]::new);
                case "isChunkLoaded" -> loaded.containsKey(List.of((Integer) args[0], (Integer) args[1]));
                default -> null;
            });
            worlds.add(world);
        }

        TestChunk chunk(int x, int z) {
            return loaded.computeIfAbsent(List.of(x, z), key -> new TestChunk(this, x, z));
        }
    }

    final class TestChunk {
        final List<Entity> entities = new ArrayList<>();
        final List<Block> blocks = new ArrayList<>();
        /** Replaces {@link #entities} when set. */
        Entity[] listed;
        final Chunk chunk;
        private final TestWorld world;
        private final int x;
        private final int z;

        TestChunk(TestWorld world, int x, int z) {
            this.world = world;
            this.x = x;
            this.z = z;
            chunk = proxy(Chunk.class, (self, method, args) -> switch (method.getName()) {
                case "getWorld" -> world.world;
                case "getX" -> x;
                case "getZ" -> z;
                case "getEntities" -> {
                    nanos.addAndGet(CHUNK_NANOS);
                    openedChunks++;
                    yield listed != null ? listed : entities.toArray(new Entity[0]);
                }
                case "getTileEntities" -> args != null && args.length == 2 ? filtered(args) : null;
                default -> null;
            });
        }

        @SuppressWarnings("unchecked")
        private Collection<Object> filtered(Object[] args) {
            touch();
            for (Block block : blocks) {
                if (((Predicate<Block>) args[0]).test(block)) {
                    throw new AssertionError("a block state was built");
                }
            }
            return new ArrayList<>();
        }

        private void touch() {
            if (!world.loaded.containsKey(List.of(x, z)) || !worlds.contains(world.world)) {
                chunkLoads++;
            }
        }

        TestChunk entities(EntityType type, int count) {
            for (int i = 0; i < count; i++) {
                entities.add(entity(type, x * 16 + 7.5, 64, z * 16 + 7.25));
            }
            return this;
        }

        TestChunk block(Material... type) {
            Material[] now = type;
            int index = blocks.size();
            blocks.add(proxy(Block.class, (self, method, args) -> switch (method.getName()) {
                case "getType" -> {
                    touch();
                    nanos.addAndGet(ITEM_NANOS);
                    yield now[0];
                }
                case "getX" -> x * 16 + index % 16;
                case "getY" -> 70;
                case "getZ" -> z * 16;
                default -> null;
            }));
            return this;
        }
    }

    Entity entity(EntityType type, double x, double y, double z) {
        return proxy(Entity.class, (self, method, args) -> switch (method.getName()) {
            case "getType" -> {
                nanos.addAndGet(ITEM_NANOS);
                yield type;
            }
            case "getX" -> x;
            case "getY" -> y;
            case "getZ" -> z;
            default -> null;
        });
    }

    TestWorld world(String name) {
        return new TestWorld(name);
    }

    /** A handler that answers {@code null} stands for a call the scan must not make. */
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (self, method, args) -> {
            switch (method.getName()) {
                case "hashCode":
                    return System.identityHashCode(self);
                case "equals":
                    return self == args[0];
                case "toString":
                    return type.getSimpleName();
                default:
                    Object answer = handler.invoke(self, method, args);
                    if (answer == null) {
                        throw new AssertionError("the scan must not call " + method);
                    }
                    return answer;
            }
        }));
    }
}
