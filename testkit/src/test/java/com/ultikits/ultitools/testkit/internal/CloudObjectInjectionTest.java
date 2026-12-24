package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalFixturePlugin;
import fixture.inprocess.CloudAccess;
import fixture.inprocess.FixtureModule;

/** Modules and connected external plugins can inject the UltiCloud objects they otherwise get from the main class. */
@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class CloudObjectInjectionTest {
    @Autowired private CloudAccess moduleAccess;

    @Test
    void moduleReceivesTheFrameworksCloudObjects() {
        assertThat(moduleAccess.playerLinks).isNotNull().isSameAs(UltiTools.getInstance().getCloudPlayerLinks());
        assertThat(moduleAccess.sensitiveCommands).isNotNull()
                .isSameAs(UltiTools.getInstance().getSensitiveCommandRegistry());
    }

    @Test
    void externalPluginReceivesTheFrameworksCloudObjects(ServerMock server) {
        var probe = external(server).probe;
        assertThat(probe.playerLinks).isNotNull().isSameAs(UltiTools.getInstance().getCloudPlayerLinks());
        assertThat(probe.sensitiveCommands).isNotNull()
                .isSameAs(UltiTools.getInstance().getSensitiveCommandRegistry());
    }

    private static ExternalFixturePlugin external(ServerMock server) {
        return (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
    }
}
