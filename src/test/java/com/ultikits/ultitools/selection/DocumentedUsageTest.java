package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

/** Compiles and runs the usage examples from the public documentation. */
class DocumentedUsageTest {

    private ServerMock server;
    private World world;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("usage-world");
        world.getChunkAt(0, 0);
        player = server.addPlayer("Usage");
        player.setLocation(new Location(world, 0, 64, 0));
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void selectionExampleGreetsOnlyNearbyVips() {
        PlayerMock regular = server.addPlayer("Regular");
        regular.setLocation(new Location(world, 0, 64, 0));
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        PermissionAttachment attachment = player.addAttachment(plugin, "vip", true);
        player.recalculatePermissions();

        Players.near(new Location(world, 0, 64, 0), 10)
                .filter(candidate -> candidate.hasPermission("vip"))
                .forEach(candidate -> candidate.sendMessage("Hello!"));

        assertThat(player.nextMessage()).isEqualTo("Hello!");
        assertThat(player.nextMessage()).isNull();
        assertThat(regular.nextMessage()).isNull();
        player.removeAttachment(attachment);
    }

    @Test
    void playerSelectionEntryPointsWork() {
        assertThat(Players.online().toList()).containsExactly(player);
        assertThat(Players.near(new Location(world, 0, 64, 0), 10).toList()).containsExactly(player);
        assertThat(Players.withPermission("not-granted").exists()).isFalse();
    }

    @Test
    void entitySelectionEntryPointsWork() {
        Entity zombie = world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);

        assertThat(Entities.near(new Location(world, 0, 64, 0), 20).toList())
                .containsExactlyInAnyOrder(player, zombie);
        assertThat(Entities.type(EntityType.ZOMBIE).toList()).containsExactly(zombie);
        assertThat(Entities.inWorld(world).toList()).containsExactlyInAnyOrder(player, zombie);
    }

    @Test
    void chunkSelectionEntryPointWorks() {
        assertThat(Chunks.inRadius(new Location(world, 0, 64, 0), 0).toList())
                .containsExactly(world.getChunkAt(0, 0));
    }

    @Test
    void handleExampleReadsAndUpdatesThePlayer() {
        PlayerHandle handle = Players.of(player.getUniqueId());

        assertThat(handle.name().get()).isEqualTo("Usage");
        handle.health().set(20);
        assertThat(handle.health().get()).isEqualTo(20);
        Location destination = new Location(world, 4, 64, 4);
        assertThat(handle.teleport(destination)).isTrue();
        assertThat(player.getLocation()).isEqualTo(destination);
    }
}
