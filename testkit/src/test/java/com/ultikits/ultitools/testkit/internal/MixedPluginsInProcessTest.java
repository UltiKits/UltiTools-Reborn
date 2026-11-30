package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class MixedPluginsInProcessTest {
    @Autowired private FixtureModule module;
    @Autowired private GreetingService service;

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
