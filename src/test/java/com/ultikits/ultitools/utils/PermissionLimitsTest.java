package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class PermissionLimitsTest {
    private ServerMock server;
    private PlayerMock player;
    private Plugin owner;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        player = server.addPlayer("Settler");
        owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void returnsTheHighestGrantedNumberByValue() {
        grant("home.max.3", true);
        grant("home.max.10", true);
        grant("home.max.9", true);
        assertThat(PermissionLimits.highest(player, "home.max")).hasValue(10);
    }

    @Test
    void skipsADeniedNumberWithoutCappingTheOthers() {
        grant("home.max.3", true);
        grant("home.max.10", false);
        assertThat(PermissionLimits.highest(player, "home.max")).hasValue(3);
        grant("home.max.20", true);
        assertThat(PermissionLimits.highest(player, "home.max")).hasValue(20);
    }

    @ParameterizedTest
    @ValueSource(strings = {"home.max", "home.max.*", "home.max.-5", "home.max.5.extra", "home.max.5a", "home.maximum.5", "home.max.\u0665"})
    void ignoresWhatIsNotANumberUnderTheNode(String permission) {
        grant(permission, true);
        assertThat(PermissionLimits.highest(player, "home.max")).isEmpty();
    }

    @Test
    void ignoresCaseInTheNodeAndTheGrant() {
        grant("Home.Max.4", true);
        assertThat(PermissionLimits.highest(player, "HOME.max")).hasValue(4);
    }

    @Test
    void countsAnOversizedNumberAsTheLargestInt() {
        grant("home.max.99999999999999999999", true);
        assertThat(PermissionLimits.highest(player, "home.max")).hasValue(Integer.MAX_VALUE);
    }

    @Test
    void countsAChildOfAnotherPermission() {
        server.getPluginManager().addPermission(new Permission("rank.vip", PermissionDefault.FALSE, Map.of("home.max.7", true)));
        grant("rank.vip", true);
        assertThat(PermissionLimits.highest(player, "home.max")).hasValue(7);
    }

    @Test
    void anOperatorWithoutAGrantedNumberHasNone() {
        player.setOp(true);
        assertThat(PermissionLimits.highest(player, "home.max")).isEmpty();
    }

    @Test
    void aDeclaredNumberCountsForThePlayersItsDefaultCovers() {
        server.getPluginManager().addPermission(new Permission("home.max.1"));
        assertThat(PermissionLimits.highest(player, "home.max")).isEmpty();
        player.setOp(true);
        assertThat(PermissionLimits.highest(player, "home.max")).as("the default of a declared permission is op").hasValue(1);
        server.getPluginManager().addPermission(new Permission("home.max.2", PermissionDefault.TRUE));
        player.setOp(false);
        assertThat(PermissionLimits.highest(player, "home.max")).hasValue(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "home.max."})
    void refusesANodeThatCouldNeverMatch(String node) {
        assertThatThrownBy(() -> PermissionLimits.highest(player, node)).isInstanceOf(IllegalArgumentException.class);
    }

    private void grant(String permission, boolean value) {
        player.addAttachment(owner, permission, value);
        player.recalculatePermissions();
    }
}
