package com.ultikits.ultitools.testkit.doubles;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.text.Messages;

import fixture.external.ExternalFixturePlugin;

/** The message contract on the instance a connected external plugin gets. */
@UltiToolsTest(externalPlugins = ExternalFixturePlugin.class)
class FrameworkExternalMessagesTest extends AbstractMessagesContract {
    private Messages injected;

    @BeforeEach
    void findMessages(ServerMock server) {
        var plugin = (JavaPlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        injected = UltiToolsAPI.getBeanRegistry(plugin).getBean(Messages.class);
    }

    @Override
    Messages messages() {
        return injected;
    }

    @Override
    String namespace() {
        return "kitexternalfixture";
    }
}
