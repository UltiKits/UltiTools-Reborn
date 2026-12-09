package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.selection.internal.SelectionSupport;
import com.ultikits.ultitools.utils.MockBukkitHelper;

/**
 * Live selections anchored to a world resolve the world by UID on every query and select nothing
 * while that world is not loaded.
 */
class LiveSelectionWorldTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        server.addSimpleWorld("keep-world");
        world = server.addSimpleWorld("unload-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void anchorsKeepTheWorldUidNotTheWorld() {
        for (Class<?> anchor : new Class<?>[] {
                SelectionSupport.SpatialAnchor.class, SelectionSupport.ChunkAnchor.class}) {
            assertThat(Arrays.stream(anchor.getRecordComponents()).map(RecordComponent::getType))
                    .as(anchor.getSimpleName())
                    .doesNotContain(World.class)
                    .contains(UUID.class);
        }
    }

    @Test
    void anchorResolvesTheLoadedWorldByUid() {
        SelectionSupport.SpatialAnchor spatial =
                SelectionSupport.SpatialAnchor.of(new Location(world, 1, 2, 3));
        SelectionSupport.ChunkAnchor chunk =
                SelectionSupport.ChunkAnchor.of(new Location(world, 1, 2, 3));

        assertThat(spatial.worldId()).isEqualTo(world.getUID());
        assertThat(spatial.resolveWorld()).isSameAs(world);
        assertThat(chunk.worldId()).isEqualTo(world.getUID());
        assertThat(chunk.resolveWorld()).isSameAs(world);
    }

    @Test
    void selectionsAreEmptyAfterTheirWorldIsUnloaded() {
        Location anchor = new Location(world, 0, 64, 0);
        world.spawnEntity(anchor, EntityType.ZOMBIE);
        world.getChunkAt(0, 0).load();

        LiveSelection<Entity> inWorld = Entities.inWorld(world);
        LiveSelection<Entity> entitiesNear = Entities.near(anchor, 16);
        LiveSelection<org.bukkit.Chunk> chunks = Chunks.inRadius(anchor, 1);
        LiveSelection<org.bukkit.entity.Player> playersNear = Players.near(anchor, 16);
        assertThat(inWorld.exists()).isTrue();
        assertThat(entitiesNear.exists()).isTrue();
        assertThat(chunks.exists()).isTrue();

        assertThat(server.unloadWorld(world, false)).isTrue();

        assertThat(inWorld.toList()).isEmpty();
        assertThat(entitiesNear.toList()).isEmpty();
        assertThat(chunks.toList()).isEmpty();
        assertThat(playersNear.toList()).isEmpty();
        assertThat(inWorld.first().isPresent()).isFalse();
        assertThat(entitiesNear.count()).isZero();
    }
}
