package com.ultikits.ultitools.testkit.economy;

import java.util.concurrent.atomic.AtomicReference;

import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.time.TestTime;
import com.ultikits.ultitools.utils.FailedDelivery;
import com.ultikits.ultitools.utils.PurchaseResult;

import fixture.inprocess.FixtureModule;
import fixture.purchase.Kiosk;
import fixture.purchase.KioskPlugin;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The same author code sells through a module's scheduler and a connected external plugin's scheduler. */
@UltiToolsTest(FixtureModule.class)
class PurchaseExampleTest {
    @Autowired private Scheduler scheduler;
    private final AtomicReference<Double> balance = new AtomicReference<>(100.0);

    @BeforeEach
    void installEconomy(ServerMock server) {
        var vault = server.getPluginManager().getPlugin("Vault");
        if (vault == null) {
            vault = MockBukkit.createMockPlugin("Vault");
        }
        server.getServicesManager().unregisterAll(vault);
        var economy = mock(Economy.class);
        when(economy.getName()).thenReturn("Example Economy");
        when(economy.isEnabled()).thenReturn(true);
        when(economy.has(any(OfflinePlayer.class), anyDouble()))
                .thenAnswer(call -> balance.get() >= call.<Double>getArgument(1));
        when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenAnswer(call -> move(-call.<Double>getArgument(1)));
        when(economy.depositPlayer(any(OfflinePlayer.class), anyDouble())).thenAnswer(call -> move(call.getArgument(1)));
        server.getServicesManager().register(Economy.class, economy, vault, ServicePriority.Normal);
    }

    private EconomyResponse move(double amount) {
        return new EconomyResponse(Math.abs(amount), balance.updateAndGet(old -> old + amount), ResponseType.SUCCESS, null);
    }

    @Test
    void moduleSellsAndRefunds(ServerMock server) {
        assertThat(scheduler.owner()).isEqualTo("InProcessFixture");
        assertSells(server, new Kiosk(scheduler));
    }

    @Test
    void externalPluginSellsAndRefundsWhatWasWaitingWhenItWasDisabled(ServerMock server) {
        var description = new PluginDescriptionFile("Kiosk", "1.0", KioskPlugin.class.getName());
        var plugin = MockBukkit.loadWith(KioskPlugin.class, description);
        var kiosk = plugin.kiosk();
        try {
            assertSells(server, kiosk);
            var before = balance.get();
            kiosk.sell(server.addPlayer(), 10);
            assertThat(balance.get()).isEqualTo(before - 10);
            server.getPluginManager().disablePlugin(plugin);
            assertThat(balance.get()).isEqualTo(before);
            assertThat(kiosk.results).last().isEqualTo(PurchaseResult.REFUNDED);
            new TestTime(server).advanceTicks(5);
            assertThat(kiosk.delivered).hasSize(1);
        } finally {
            server.getPluginManager().disablePlugin(plugin);
        }
    }

    private void assertSells(ServerMock server, Kiosk kiosk) {
        var time = new TestTime(server);
        var player = server.addPlayer();
        kiosk.sell(player, 1000);
        kiosk.sell(player, 10);
        assertThat(kiosk.results).containsExactly(PurchaseResult.DECLINED);
        time.advanceTicks(1);
        kiosk.sellBroken(player, 10, FailedDelivery.REFUND);
        kiosk.sellBroken(player, 10, FailedDelivery.KEEP_CHARGE);
        time.advanceTicks(1);
        assertThat(kiosk.results).containsExactly(PurchaseResult.DECLINED, PurchaseResult.DELIVERED,
                PurchaseResult.REFUNDED, PurchaseResult.DELIVERY_FAILED);
        assertThat(kiosk.delivered).containsExactly(player.getName());
        assertThat(balance.get()).isEqualTo(80);
    }
}
