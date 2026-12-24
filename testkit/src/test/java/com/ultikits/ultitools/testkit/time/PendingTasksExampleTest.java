package com.ultikits.ultitools.testkit.time;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.scheduling.NotRunReason;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureModule;
import fixture.pending.PendingExternalPlugin;
import fixture.pending.Shop;

import static org.assertj.core.api.Assertions.assertThat;

/** The same author code runs on a module's scheduler and on a connected external plugin's scheduler. */
@UltiToolsTest(FixtureModule.class)
class PendingTasksExampleTest {
    @Autowired private Scheduler scheduler;

    @Test
    void moduleGreetsOnceAfterTheDeathScreenAndRefundsACancelledDelivery(ServerMock server) {
        assertThat(scheduler.owner()).isEqualTo("InProcessFixture");
        assertGreetsOnceAfterRespawn(server, new Shop(scheduler));
    }

    @Test
    void externalPluginGetsTheSameBehaviourAndRefundsWhenItDisconnects(ServerMock server) {
        var description = new PluginDescriptionFile("PendingExternal", "1.0", PendingExternalPlugin.class.getName());
        var plugin = MockBukkit.loadWith(PendingExternalPlugin.class, description);
        var shop = plugin.shop();
        try {
            assertGreetsOnceAfterRespawn(server, shop);
            var player = server.addPlayer();
            shop.greetSoon(player);
            shop.deliver(player);
            server.getPluginManager().disablePlugin(plugin);
            assertThat(shop.isGreetingPending(player)).isFalse();
            shop.deliver(player);
            assertThat(shop.refunds).containsExactly(NotRunReason.CANCELLED,
                    NotRunReason.OWNER_UNLOADED, NotRunReason.OWNER_UNLOADED);
            new TestTime(server).advanceTicks(20);
            assertThat(shop.greeted).hasSize(1);
            assertThat(shop.delivered).hasSize(1);
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    private static void assertGreetsOnceAfterRespawn(ServerMock server, Shop shop) {
        var time = new TestTime(server);
        var player = server.addPlayer();
        player.setHealth(0);
        shop.greetSoon(player);
        shop.greetSoon(player);
        time.advanceTicks(30);
        assertThat(shop.greeted).isEmpty();
        assertThat(shop.isGreetingPending(player)).isTrue();
        player.respawn();
        time.advanceTicks(1);
        assertThat(shop.greeted).containsExactly(player.getName());
        assertThat(shop.isGreetingPending(player)).isFalse();

        shop.deliver(player);
        shop.deliver(player).cancel();
        time.advanceTicks(1);
        assertThat(shop.delivered).containsExactly(player.getName());
        assertThat(shop.refunds).containsExactly(NotRunReason.CANCELLED);
    }
}
