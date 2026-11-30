package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.FixtureModule;
import fixture.inprocess.GreetingService;

@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class MixedPluginsInProcessTest {
    @Autowired private GreetingService service;

    @Test
    void loadsBothProjectKinds(ServerMock server) {
        assertThat(service).isNotNull();
        assertExternalPluginConnected((ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture"));
    }
}
