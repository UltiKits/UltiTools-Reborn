package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.bukkit.Location;
import org.bukkit.World;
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
    void selectionExampleCompiles() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        PermissionAttachment attachment = player.addAttachment(plugin, "vip", true);
        player.recalculatePermissions();

        assertThatCode(() -> Players.near(new Location(world, 0, 64, 0), 10)
                .filter(candidate -> candidate.hasPermission("vip"))
                .forEach(candidate -> candidate.sendMessage("Hello!")))
                .doesNotThrowAnyException();

        player.removeAttachment(attachment);
    }

    @Test
    void playerSelectionEntryPointsWork() {
        assertThat(Players.all().exists()).isTrue();
        assertThat(Players.online().exists()).isTrue();
        assertThat(Players.near(new Location(world, 0, 64, 0), 10).exists()).isTrue();
        assertThat(Players.withPermission("not-granted").exists()).isFalse();
    }

    @Test
    void entitySelectionEntryPointsWork() {
        world.spawnEntity(new Location(world, 0, 64, 0), EntityType.ZOMBIE);

        assertThat(Entities.near(new Location(world, 0, 64, 0), 20).exists()).isTrue();
        assertThat(Entities.type(EntityType.ZOMBIE).exists()).isTrue();
        assertThat(Entities.inWorld(world).exists()).isTrue();
    }

    @Test
    void chunkSelectionEntryPointWorks() {
        assertThat(Chunks.inRadius(new Location(world, 0, 64, 0), 5).exists()).isTrue();
    }

    @Test
    void handleExampleCompiles() {
        PlayerHandle handle = Players.of(player.getUniqueId());

        assertThat(handle.name().get()).isEqualTo("Usage");
        handle.health().set(20);
        assertThat(handle.health().get()).isEqualTo(20);
        assertThat(handle.teleport(new Location(world, 4, 64, 4))).isTrue();
    }
}
