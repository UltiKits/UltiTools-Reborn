package com.ultikits.ultitools.selection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.utils.MockBukkitHelper;

class PlayersSelectionTest {

    private ServerMock server;
    private World world;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = server.addSimpleWorld("selection-world");
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void onlineSelectsPlayersInNameOrder() {
        PlayerMock bob = server.addPlayer("Bob");
        PlayerMock alice = server.addPlayer("alice");
        alice.setLocation(new Location(world, 0, 64, 0));
        bob.setLocation(new Location(world, 0, 64, 0));

        assertThat(Players.online().toList()).containsExactly(alice, bob);
        assertThat(Players.online().count()).isEqualTo(2);
    }

    @Test
    void onlineIsTheOnlyFactoryForAllOnlinePlayers() {
        assertThat(Players.class.getDeclaredMethods()).extracting(Method::getName)
                .contains("online").doesNotContain("all");
    }

    @Test
    void nearUsesWorldRadiusAndDistanceOrder() {
        PlayerMock center = server.addPlayer("Center");
        PlayerMock near = server.addPlayer("Near");
        PlayerMock far = server.addPlayer("Far");
        PlayerMock otherWorld = server.addPlayer("OtherWorld");

        center.setLocation(new Location(world, 0, 64, 0));
        near.setLocation(new Location(world, 3, 64, 0));
        far.setLocation(new Location(world, 10, 64, 0));
        otherWorld.setLocation(new Location(server.addSimpleWorld("other"), 1, 64, 0));

        List<Player> result = Players.near(new Location(world, 0, 64, 0), 5).toList();

        assertThat(result).containsExactly(center, near);
        assertThat(Players.near(new Location(world, 0, 64, 0), 2.9).toList())
                .containsExactly(center);
    }

    @Test
    void nearReadsEachOnlinePlayerLocationOnlyOnce() {
        PlayerMock far = spy(new PlayerMock(server, "Far"));
        PlayerMock near = spy(new PlayerMock(server, "Near"));
        server.addPlayer(far);
        server.addPlayer(near);
        far.setLocation(new Location(world, 2, 64, 0));
        near.setLocation(new Location(world, 1, 64, 0));
        clearInvocations(far, near);

        assertThat(Players.near(new Location(world, 0, 64, 0), 3).toList())
                .containsExactly(near, far);
        verify(far).getLocation();
        verify(near).getLocation();
    }

    @Test
    void radiusZeroOnlySelectsPlayersAtTheExactPoint() {
        PlayerMock exact = server.addPlayer("Exact");
        PlayerMock almost = server.addPlayer("Almost");
        Location anchor = new Location(world, 0, 64, 0);
        exact.setLocation(anchor);
        almost.setLocation(anchor.clone().add(Double.MIN_VALUE, 0, 0));

        assertThat(Players.near(anchor, 0).toList()).containsExactly(exact);
    }

    @Test
    void nearCopiesTheAnchorLocation() {
        PlayerMock player = server.addPlayer("Anchor");
        player.setLocation(new Location(world, 0, 64, 0));
        Location anchor = new Location(world, 0, 64, 0);

        LiveSelection<Player> selection = Players.near(anchor, 5);
        anchor.setX(100);

        assertThat(selection.toList()).containsExactly(player);
    }

    @Test
    void nearRejectsInvalidArguments() {
        assertThatThrownBy(() -> Players.near(null, 1))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("location");
        assertThatThrownBy(() -> Players.near(new Location(null, 0, 0, 0), 1))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("location.world");
        assertThatThrownBy(() -> Players.near(new Location(world, 0, 0, 0), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Players.near(new Location(world, 0, 0, 0), Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void permissionSelectionIsLive() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        PlayerMock vip = server.addPlayer("Vip");
        PlayerMock regular = server.addPlayer("Regular");
        vip.setLocation(new Location(world, 0, 64, 0));
        regular.setLocation(new Location(world, 0, 64, 0));

        PermissionAttachment attachment = vip.addAttachment(plugin, "vip", true);
        vip.recalculatePermissions();

        LiveSelection<Player> selection = Players.withPermission("vip");
        assertThat(selection.toList()).containsExactly(vip);

        vip.removeAttachment(attachment);
        vip.recalculatePermissions();
        assertThat(selection.toList()).isEmpty();
    }

    @Test
    void permissionSelectionRejectsBlankNodes() {
        assertThatThrownBy(() -> Players.withPermission(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("permission");
        assertThatThrownBy(() -> Players.withPermission("  "))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void visibleToHidesWhatTheViewerCannotSeeAndFollowsChanges() {
        Plugin plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        PlayerMock viewer = server.addPlayer("Viewer");
        PlayerMock vanished = server.addPlayer("Vanished");
        PlayerMock other = server.addPlayer("Other");
        LiveSelection<Player> visible = Players.visibleTo(viewer);
        viewer.hidePlayer(plugin, vanished);

        assertThat(visible.toList()).containsExactly(other, viewer);
        assertThat(Players.visibleTo(vanished).toList()).containsExactly(other, vanished, viewer);
        assertThat(Players.visibleTo(server.getConsoleSender()).toList()).containsExactly(other, vanished, viewer);

        viewer.showPlayer(plugin, vanished);
        assertThat(visible.toList()).contains(vanished);
        viewer.disconnect();
        assertThat(visible.toList()).isEmpty();
        assertThatThrownBy(() -> Players.visibleTo(null)).isInstanceOf(NullPointerException.class).hasMessage("viewer");
    }

    @Test
    void handleFollowsPlayerPresence() {
        PlayerMock player = server.addPlayer("Handle");
        player.setLocation(new Location(world, 0, 64, 0));
        UUID uuid = player.getUniqueId();

        PlayerHandle handle = Players.of(uuid);
        assertThat(handle.uuid()).isEqualTo(uuid);
        assertThat(handle.isPresent()).isTrue();
        assertThat(handle.toOptional()).contains(player);
        assertThat(handle.name().get()).isEqualTo("Handle");

        player.disconnect();

        assertThat(handle.isPresent()).isFalse();
        assertThat(handle.toOptional()).isEmpty();
        assertThatCode(handle::name).doesNotThrowAnyException();
        assertThatThrownBy(() -> handle.name().get())
                .isInstanceOf(java.util.NoSuchElementException.class);
    }

    @Test
    void constructorRejectsNullUuid() {
        assertThatThrownBy(() -> Players.of(null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("uuid");
    }
}
