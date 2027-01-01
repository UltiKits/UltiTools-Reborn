package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.nio.file.Path;
import java.sql.DriverManager;
import com.ultikits.ultitools.UltiTools;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;
import fixture.inprocess.GreetingService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class MixedPluginsInProcessTest {
    @Autowired private FixtureModule module;
    @Autowired private GreetingService service;

    @Test
    void moduleRecordsItsStepAtTestBoot() throws Exception {
        assertStep(UltiTools.getInstance().getDataFolder().toPath().resolve("sqliteDB/InProcessFixture.db"),
                "module:InProcessFixture");
    }

    @Test
    void connectedPluginRecordsItsStepAtTestBoot(ServerMock server) throws Exception {
        var plugin = server.getPluginManager().getPlugin("KitExternalFixture");
        assertStep(plugin.getDataFolder().toPath().resolve("data.db"), "plugin:KitExternalFixture");
    }

    private static void assertStep(Path file, String owner) throws Exception {
        assertThat(file).isRegularFile();
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file);
             var statement = db.createStatement();
             var row = statement.executeQuery("SELECT owner,step_id FROM ultitools_data_steps")) {
            assertThat(row.next()).isTrue();
            assertThat(row.getString(1)).isEqualTo(owner);
            assertThat(row.getString(2)).isEqualTo("first");
            assertThat(row.next()).isFalse();
        }
    }

    @Test
    void bothKindsOfAuthorUseOptionalParametersAndWorldNames(ServerMock server) {
        server.addSimpleWorld("Lobby");
        var player = server.addPlayer();
        for (String label : List.of("kitfixture", "kitexternal")) {
            server.dispatchCommand(player, label + " deposit 5");
            player.assertSaid("deposit 5 null");
            server.dispatchCommand(player, label + " deposit 5 gold");
            player.assertSaid("deposit 5 gold");
            server.dispatchCommand(player, label + " visit LOBBY");
            player.assertSaid("visit Lobby");
            server.dispatchCommand(player, label + " visit missing");
            assertThat(player.nextComponentMessage())
                    .isEqualTo(Component.text("World not found: missing", NamedTextColor.RED));
            player.assertNoMoreSaid();
        }
    }

    @Test
    void keepsEachPluginsEntitiesSeparateInOneClassDirectory(ServerMock server) {
        assertThat(FixtureModule.class.getProtectionDomain().getCodeSource().getLocation())
                .isEqualTo(ExternalFixturePlugin.class.getProtectionDomain().getCodeSource().getLocation());
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        assertThat(service).isNotNull();
        assertExternalPluginConnected(plugin);

        assertThat(module.getDataOperator(FixtureModule.Visit.class)).isNotNull();
        assertThat(UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class)).isNotNull();
        assertThatThrownBy(() -> module.getDataOperator(ExternalEntry.class))
                .isInstanceOfSatisfying(DataAccessException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED);
                    assertThat(failure).hasMessage("Entity " + ExternalEntry.class.getName()
                            + " belongs to module 'KitExternalFixture', not '" + module.getPluginName()
                            + "' -- use KitExternalFixture's exposed service or the EventBus instead.");
                });
        assertThatThrownBy(() -> UltiToolsAPI.getDataOperator(plugin, FixtureModule.Visit.class))
                .isInstanceOfSatisfying(DataAccessException.class, failure -> {
                    String owner = module.getPluginName();
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED);
                    assertThat(failure).hasMessage("Entity " + FixtureModule.Visit.class.getName() + " belongs to module '"
                            + owner + "', not 'KitExternalFixture' -- use " + owner + "'s exposed service or the EventBus instead.");
                });
    }
}
