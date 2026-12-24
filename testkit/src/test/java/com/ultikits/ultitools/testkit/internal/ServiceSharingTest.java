package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.bukkit.plugin.ServicesManager;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalFixturePlugin;
import fixture.external.Prices;
import fixture.inprocess.FixtureModule;
import fixture.inprocess.Quotes;

/**
 * A service published on Bukkit's ServicesManager from {@code @PostConstruct} and withdrawn in {@code @PreDestroy}
 * is available exactly while its module is loaded or its external plugin is connected.
 */
@UltiToolsTest(value = FixtureModule.class, externalPlugins = ExternalFixturePlugin.class)
class ServiceSharingTest {
    @Test
    void moduleServiceIsOfferedUntilTheModuleIsUnloaded(ServerMock server) {
        ServicesManager services = server.getServicesManager();
        assertThat(services.load(Quotes.class)).isNotNull()
                .extracting(Quotes::quoteOfTheDay).isEqualTo("Measure twice, cut once.");

        var manager = UltiTools.getInstance().getPluginManager();
        manager.unregister(manager.getPluginList().getFirst());

        assertThat(services.getRegistrations(Quotes.class)).isEmpty();
        assertThat(services.load(Prices.class)).as("another owner's service").isNotNull();
    }

    @Test
    void externalServiceIsOfferedUntilThePluginDisconnects(ServerMock server) {
        ServicesManager services = server.getServicesManager();
        ExternalFixturePlugin plugin = external(server);
        UltiToolsAPI.disconnect(plugin);
        assertThat(services.getRegistrations(Prices.class)).isEmpty();

        UltiToolsAPI.connect(plugin);

        assertThat(services.getRegistrations(Prices.class)).singleElement()
                .satisfies(registration -> assertThat(registration.getPlugin()).isSameAs(plugin));
        assertThat(services.load(Prices.class).priceOf("stone")).isEqualTo(5);
    }

    private static ExternalFixturePlugin external(ServerMock server) {
        return (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
    }
}
