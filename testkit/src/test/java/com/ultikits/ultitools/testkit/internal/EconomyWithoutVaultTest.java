package com.ultikits.ultitools.testkit.internal;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.utils.EconomyUtils;

import fixture.inprocess.FixtureModule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The kit does not supply the Vault API, so UltiTools must not need it in a module's test. */
@UltiToolsTest(FixtureModule.class)
class EconomyWithoutVaultTest {
    @Test
    void economyHelpersAnswerWithoutTheVaultApi(ServerMock server) {
        assertThatThrownBy(() -> Class.forName("net.milkbowl.vault.economy.Economy"))
                .isInstanceOf(ClassNotFoundException.class);
        var player = server.addPlayer();
        assertThat(EconomyUtils.isAvailable()).isFalse();
        assertThat(EconomyUtils.getBalance(player)).isZero();
        assertThat(EconomyUtils.withdraw(player, 1)).isFalse();
    }
}
