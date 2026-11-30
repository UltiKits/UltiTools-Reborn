package com.ultikits.ultitools.testkit.internal;

import java.util.Arrays;
import java.util.List;

import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

@UltiToolsTest(externalPlugins = ExternalFixturePlugin.class)
class ExternalPluginAssemblyTest {
    static ExternalFixturePlugin plugin(ServerMock server) {
        return (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
    }

    @Test
    void scanTimeServiceRollsBack(ServerMock server) {
        assertRollback(plugin(server));
    }

    static void assertRollback(ExternalFixturePlugin plugin) {
        var rows = UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class);
        var entry = new ExternalEntry();
        entry.setId("rollback");
        entry.setLabel("not committed");
        assertThatThrownBy(() -> plugin.probe.operations.writeThenFail(rows, entry))
                .isExactlyInstanceOf(IllegalStateException.class).hasMessage("after insert");
        assertThat(plugin.getDataFolder().toPath().resolve("data.db")).isRegularFile();
        assertThat(rows.getById(entry.getId())).as("SQLite row after the failing method").isNull();
    }

    @Test
    void scanTimeServiceHandlesException(ServerMock server) {
        assertRecovery(plugin(server));
    }

    static void assertRecovery(ExternalFixturePlugin plugin) {
        assertThat(plugin.probe.operations.recover()).isEqualTo("handled");
    }

    @Test
    void constructorAndFieldReceiveExternalPlugin(ServerMock server) {
        assertInjectedOwners(plugin(server));
    }

    static void assertInjectedOwners(ExternalFixturePlugin plugin) {
        assertAll(() -> assertThat(plugin.probe.constructorOwner).as("constructor").isSameAs(plugin),
                () -> assertThat(plugin.probe.fieldOwner).as("field").isSameAs(plugin));
    }

    @Test
    void taskAndListenerBelongToExternalPlugin(ServerMock server) {
        assertRegistrationOwners(server, plugin(server));
    }

    static void assertRegistrationOwners(ServerMock server, ExternalFixturePlugin plugin) {
        var task = plugin.probe.schedule();
        var listener = plugin.probe.listen();
        try {
            assertAll(() -> assertThat(task.getOwner()).as("task owner").isSameAs(plugin),
                    () -> assertThat(ownersOf(listener)).as("listener owners").containsExactly(plugin));
            server.getPluginManager().disablePlugin(plugin);
            // Paper's disable cleanup is outside MockBukkit's contract; observe, do not assert it.
            System.out.printf("After MockBukkit disable: task queued=%s; listener registrations=%d%n",
                    server.getScheduler().isQueued(task.getTaskId()), ownersOf(listener).size());
        } finally {
            task.cancel();
            HandlerList.unregisterAll(listener);
        }
    }

    private static List<Plugin> ownersOf(Listener listener) {
        return Arrays.stream(PlayerToggleSneakEvent.getHandlerList().getRegisteredListeners())
                .filter(registration -> registration.getListener() == listener)
                .map(RegisteredListener::getPlugin).toList();
    }
}
