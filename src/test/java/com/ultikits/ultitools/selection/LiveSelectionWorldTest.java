package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.UUID;

import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import com.ultikits.ultitools.selection.internal.SelectionSupport;
import com.ultikits.ultitools.utils.MockBukkitHelper;

/**
 * Live selections anchored to a world resolve the world by UID on every query and select nothing
 * while that world is not loaded.
 */
class LiveSelectionWorldTest {

    private ServerMock server;
    private World keepWorld;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        keepWorld = server.addSimpleWorld("keep-world");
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
        PlayerMock player = server.addPlayer("UnloadProbe");
        player.setLocation(anchor);

        LiveSelection<Entity> inWorld = Entities.inWorld(world);
        LiveSelection<Entity> entitiesNear = Entities.near(anchor, 16);
        LiveSelection<Chunk> chunks = Chunks.inRadius(anchor, 1);
        LiveSelection<Player> playersNear = Players.near(anchor, 16);
        assertThat(inWorld.exists()).isTrue();
        assertThat(entitiesNear.exists()).isTrue();
        assertThat(chunks.exists()).isTrue();
        assertThat(playersNear.toList()).containsExactly(player);

        // Bukkit refuses to unload a world with players; the playersNear assertion checks same-world filtering.
        player.setLocation(keepWorld.getSpawnLocation());
        assertThat(server.unloadWorld(world, false)).isTrue();

        assertThat(inWorld.toList()).isEmpty();
        assertThat(entitiesNear.toList()).isEmpty();
        assertThat(chunks.toList()).isEmpty();
        assertThat(playersNear.toList()).isEmpty();
        assertThat(inWorld.first().isPresent()).isFalse();
        assertThat(entitiesNear.count()).isZero();
    }

    @Test
    void liveSelectionsQueryTheReplacementWorldWithTheSameUid() {
        Location anchor = new Location(world, 0, 64, 0);
        Entity original = world.spawnEntity(anchor, EntityType.ZOMBIE);
        Chunk originalChunk = world.getChunkAt(0, 0);
        LiveSelection<Entity> inWorld = Entities.inWorld(world);
        LiveSelection<Entity> entitiesNear = Entities.near(anchor, 16);
        LiveSelection<Chunk> chunks = Chunks.inRadius(anchor, 0);
        LiveSelection<Player> playersNear = Players.near(anchor, 16);

        assertThat(inWorld.toList()).containsExactly(original);
        assertThat(entitiesNear.toList()).containsExactly(original);
        assertThat(chunks.toList()).containsExactly(originalChunk);
        assertThat(server.unloadWorld(world, false)).isTrue();

        UUID worldId = world.getUID();
        WorldMock replacement = new WorldMock() {
            @Override
            public UUID getUID() {
                return worldId;
            }
        };
        replacement.setName(world.getName());
        server.addWorld(replacement);
        Location replacementAnchor = new Location(replacement, 0, 64, 0);
        Entity reloaded = replacement.spawnEntity(replacementAnchor, EntityType.SKELETON);
        replacement.getChunkAt(0, 0).load();
        PlayerMock player = server.addPlayer("ReloadProbe");
        player.setLocation(replacementAnchor);

        assertThat(server.getWorld(worldId)).isSameAs(replacement);
        assertThat(inWorld.toList()).containsExactlyInAnyOrder(reloaded, player);
        assertThat(entitiesNear.toList()).containsExactlyInAnyOrder(reloaded, player);
        assertThat(chunks.toList()).singleElement().satisfies(chunk ->
                assertThat(chunk.getWorld()).isSameAs(replacement));
        assertThat(playersNear.toList()).containsExactly(player);
    }
}
