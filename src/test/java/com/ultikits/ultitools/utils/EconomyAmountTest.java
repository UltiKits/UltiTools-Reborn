package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.concurrent.TimeUnit;

import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.services.EconomyProvider;
import com.ultikits.ultitools.services.impl.VaultEconomyProvider;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;

@DisplayName("Economy transactions take finite amounts greater than zero")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class EconomyAmountTest {
    private final OfflinePlayer from = mock(OfflinePlayer.class);
    private final OfflinePlayer to = mock(OfflinePlayer.class);

    @AfterEach
    void tearDown() {
        EconomyUtils.reset();
        MockBukkitHelper.safeUnmock();
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, -1})
    void otherAmountsNeverReachTheActiveProvider(double amount) {
        EconomyProvider provider = mock(EconomyProvider.class);
        when(provider.getState()).thenReturn(EconomyProvider.State.AVAILABLE);
        when(provider.has(any(), anyDouble())).thenReturn(true);
        when(provider.withdraw(any(), anyDouble())).thenReturn(true);
        when(provider.deposit(any(), anyDouble())).thenReturn(true);
        EconomyUtils.setProvider(provider);

        assertThat(EconomyUtils.deposit(to, amount)).isFalse();
        assertThat(EconomyUtils.withdraw(from, amount)).isFalse();
        assertThat(EconomyUtils.transfer(from, to, amount)).isFalse();
        verify(provider, never()).has(any(), anyDouble());
        verify(provider, never()).withdraw(any(), anyDouble());
        verify(provider, never()).deposit(any(), anyDouble());
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, -1})
    void otherAmountsNeverReachTheVaultEconomy(double amount) {
        Economy economy = registerEconomy();
        VaultEconomyProvider adapter = new VaultEconomyProvider();

        assertThat(adapter.deposit(to, amount)).isFalse();
        assertThat(adapter.withdraw(from, amount)).isFalse();
        verifyNoInteractions(economy);
    }

    @Test
    void aPositiveTransferReachesTheVaultEconomy() {
        Economy economy = registerEconomy();
        EconomyUtils.setProvider(new VaultEconomyProvider());

        assertThat(EconomyUtils.transfer(from, to, 2.5)).isTrue();
        verify(economy).withdrawPlayer(from, 2.5);
        verify(economy).depositPlayer(to, 2.5);
    }

    @ParameterizedTest
    @ValueSource(doubles = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0, -1})
    void balanceChecksPassTheAmountOnUnchanged(double amount) {
        Economy economy = registerEconomy();
        EconomyUtils.setProvider(new VaultEconomyProvider());

        assertThat(EconomyUtils.has(from, amount)).isTrue();
        verify(economy).has(from, amount);
    }

    private static Economy registerEconomy() {
        var server = MockBukkit.mock();
        Economy economy = mock(Economy.class);
        EconomyResponse success = new EconomyResponse(2.5, 10, ResponseType.SUCCESS, null);
        when(economy.has(any(OfflinePlayer.class), anyDouble())).thenReturn(true);
        when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble())).thenReturn(success);
        when(economy.depositPlayer(any(OfflinePlayer.class), anyDouble())).thenReturn(success);
        server.getServicesManager().register(Economy.class, economy, MockBukkit.createMockPlugin("Vault"),
                ServicePriority.Normal);
        return economy;
    }
}
