package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

class ChunksSelectionTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("chunk-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void radiusZeroSelectsOnlyTheContainingChunk() {
        loadChunk(0, 0);
        loadChunk(1, 0);

        Chunk center = world.getChunkAt(0, 0);

        assertThat(Chunks.inRadius(new Location(world, 8, 64, 8), 0).toList())
                .containsExactly(center);
    }

    @Test
    void squareRadiusIncludesOnlyLoadedChunks() {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                loadChunk(x, z);
            }
        }

        List<Chunk> result = Chunks.inRadius(new Location(world, 8, 64, 8), 1).toList();

        assertThat(result).hasSize(9);
        assertThat(result.get(0)).isEqualTo(world.getChunkAt(0, 0));
        assertThat(result).containsExactlyInAnyOrder(
                world.getChunkAt(-1, -1), world.getChunkAt(0, -1), world.getChunkAt(1, -1),
                world.getChunkAt(-1, 0), world.getChunkAt(0, 0), world.getChunkAt(1, 0),
                world.getChunkAt(-1, 1), world.getChunkAt(0, 1), world.getChunkAt(1, 1));
    }

    @Test
    void radiusOrdersNearestChunksFirst() {
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                loadChunk(x, z);
            }
        }

        List<Chunk> result = Chunks.inRadius(new Location(world, 8, 64, 8), 1).toList();

        assertThat(result.subList(0, 5)).extracting(chunk -> chunk.getX() + "," + chunk.getZ())
                .containsExactly("0,0", "-1,0", "0,-1", "0,1", "1,0");
    }

    @Test
    void unloadedChunksAreNotLoadedAsASideEffect() {
        Chunk loaded = loadChunk(0, 0);

        List<Chunk> result = Chunks.inRadius(new Location(world, 8, 64, 8), 2).toList();

        assertThat(result).containsExactly(loaded);
        assertThat(world.isChunkLoaded(1, 1)).isFalse();
        assertThat(world.isChunkLoaded(2, 2)).isFalse();
    }

    @Test
    void negativeCoordinatesUseFloorDivision() {
        for (int x = -2; x <= 0; x++) {
            for (int z = -2; z <= 0; z++) {
                loadChunk(x, z);
            }
        }

        List<Chunk> result = Chunks.inRadius(new Location(world, -8, 64, -8), 1).toList();

        assertThat(result).hasSize(9);
        assertThat(result.get(0)).isEqualTo(world.getChunkAt(-1, -1));
    }

    @Test
    void selectionIsLive() {
        LiveSelection<Chunk> selection = Chunks.inRadius(new Location(world, 8, 64, 8), 1);
        assertThat(selection.toList()).isEmpty();

        loadChunk(0, 0);
        assertThat(selection.count()).isEqualTo(1);

        loadChunk(1, 0);
        assertThat(selection.count()).isEqualTo(2);
    }

    @Test
    void snapshotDoesNotSeeLaterChunks() {
        loadChunk(0, 0);
        SnapshotSelection<Chunk> snapshot = Chunks.inRadius(new Location(world, 8, 64, 8), 1).snapshot();

        loadChunk(1, 0);

        assertThat(snapshot.count()).isEqualTo(1);
        assertThat(Chunks.inRadius(new Location(world, 8, 64, 8), 1).count()).isEqualTo(2);
    }

    @Test
    void selectionIsScopedToTheAnchorWorld() {
        World other = server.addSimpleWorld("other-chunk-world");
        Chunk local = loadChunk(0, 0);
        other.getChunkAt(0, 0);

        assertThat(Chunks.inRadius(new Location(world, 8, 64, 8), 1).toList())
                .containsExactly(local);
    }

    @Test
    void invalidArgumentsAreRejected() {
        assertThatThrownBy(() -> Chunks.inRadius(null, 1))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("location");
        assertThatThrownBy(() -> Chunks.inRadius(new Location(null, 0, 0, 0), 1))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("location.world");
        assertThatThrownBy(() -> Chunks.inRadius(new Location(world, 0, 0, 0), -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private Chunk loadChunk(int x, int z) {
        return world.getChunkAt(x, z);
    }
}
