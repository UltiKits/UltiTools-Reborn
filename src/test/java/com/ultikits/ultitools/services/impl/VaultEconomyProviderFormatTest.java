package com.ultikits.ultitools.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.utils.EconomyUtils;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;

/** An economy plugin's broken {@code format} must not interrupt a payment (#1879). */
@Timeout(30)
class VaultEconomyProviderFormatTest {
    private static final double AMOUNT = 1234.5;
    private static final String PLAIN = String.format("%.2f", AMOUNT);

    private final List<LogRecord> warnings = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override public void publish(LogRecord entry) {
            if (Level.WARNING.equals(entry.getLevel()) && entry.getMessage().contains("format")) {
                warnings.add(entry);
            }
        }
        @Override public void flush() {
            // Records are kept in memory.
        }
        @Override public void close() {
            // Nothing to release.
        }
    };
    private Plugin vault;
    private Economy economy;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        vault = MockBukkit.createMockPlugin("Vault");
        economy = register("Broken Economy");
        EconomyUtils.reset();
        Bukkit.getLogger().addHandler(capture);
    }

    @AfterEach
    void tearDown() {
        Bukkit.getLogger().removeHandler(capture);
        EconomyUtils.reset();
        MockBukkitHelper.safeUnmock();
    }

    @Test
    void providerText_isReturnedUnchangedWithoutAWarning() {
        when(economy.format(AMOUNT)).thenReturn("$1,234.50");
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo("$1,234.50");
        assertThat(warnings).isEmpty();
    }

    @Test
    void nullText_fallsBackAndWarnsOnce() {
        when(economy.format(anyDouble())).thenReturn(null);
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo(PLAIN);
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo(PLAIN);
        assertThat(warnings).singleElement().satisfies(entry ->
                assertThat(entry.getMessage()).contains("'Broken Economy'", "registered by 'Vault'", "returned null"));
    }

    @Test
    void thrownException_fallsBackAndWarnsOnceWithTheCause() {
        IllegalStateException failure = new IllegalStateException("no currency loaded");
        when(economy.format(anyDouble())).thenThrow(failure);
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo(PLAIN);
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo(PLAIN);
        assertThat(warnings).singleElement().satisfies(entry -> assertThat(entry.getThrown()).isSameAs(failure));
    }

    @Test
    void linkageErrorFromAnOutdatedProvider_fallsBack() {
        when(economy.format(anyDouble())).thenThrow(new NoSuchMethodError("removed method"));
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo(PLAIN);
        assertThat(warnings).hasSize(1);
    }

    @Test
    void providerWhoseNameAlsoFails_stillFallsBack() {
        when(economy.format(anyDouble())).thenThrow(new IllegalStateException("broken"));
        when(economy.getName()).thenThrow(new IllegalStateException("broken too"));
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo(PLAIN);
        assertThat(warnings).singleElement().satisfies(entry ->
                assertThat(entry.getMessage()).contains("registered by 'Vault'"));
    }

    @Test
    void secondBrokenProvider_getsItsOwnWarning() {
        when(economy.format(anyDouble())).thenReturn(null);
        EconomyUtils.format(AMOUNT);
        Bukkit.getServicesManager().unregister(Economy.class, economy);
        Economy replacement = register("Other Economy");
        when(replacement.format(anyDouble())).thenReturn(null);
        assertThat(EconomyUtils.format(AMOUNT)).isEqualTo(PLAIN);
        assertThat(warnings).hasSize(2);
        assertThat(warnings.get(1).getMessage()).contains("'Other Economy'");
    }

    @Test
    void balanceAndWithdrawalErrors_stillReachTheCaller() {
        OfflinePlayer player = mock(OfflinePlayer.class);
        when(economy.getBalance(any(OfflinePlayer.class))).thenThrow(new IllegalStateException("balance failed"));
        when(economy.has(any(OfflinePlayer.class), anyDouble())).thenReturn(true);
        when(economy.withdrawPlayer(any(OfflinePlayer.class), anyDouble()))
                .thenThrow(new IllegalStateException("withdrawal failed"));
        assertThatThrownBy(() -> EconomyUtils.getBalance(player)).hasMessage("balance failed");
        assertThatThrownBy(() -> EconomyUtils.withdraw(player, 1)).hasMessage("withdrawal failed");
    }

    private Economy register(String name) {
        Economy provider = mock(Economy.class);
        when(provider.getName()).thenReturn(name);
        Bukkit.getServicesManager().register(Economy.class, provider, vault, ServicePriority.Normal);
        return provider;
    }
}
