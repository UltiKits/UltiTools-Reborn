package com.ultikits.ultitools.testkit.doubles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import com.ultikits.ultitools.testkit.doubles.TestEconomy.Operation;
import com.ultikits.ultitools.utils.EconomyUtils;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;

/** What EconomyUtils does with an installed TestEconomy, with and without a running framework. */
abstract class AbstractEconomyContract {
    private ServerMock server;
    private TestEconomy economy;
    private PlayerMock ann;
    private PlayerMock bob;

    void useServer(ServerMock running) {
        server = running;
    }

    @BeforeEach
    void installEconomy() {
        economy = new TestEconomy().install(server);
        ann = server.addPlayer();
        bob = server.addPlayer();
        economy.setBalance(ann, 100);
    }

    @Test
    void isFoundTheWayARealEconomyPluginIs() {
        assertThat(EconomyUtils.isAvailable()).isTrue();
        assertThat(EconomyUtils.getEconomy()).isSameAs(economy);
        assertThat(server.getServicesManager().getRegistration(Economy.class).getPlugin().getName()).isEqualTo("Vault");
    }

    @Test
    void installingAnotherReplacesTheFirst() {
        var second = new TestEconomy().install(server);

        assertThat(EconomyUtils.getEconomy()).isSameAs(second);
        assertThat(server.getServicesManager().getRegistrations(Economy.class)).hasSize(1);
        assertThat(EconomyUtils.getBalance(ann)).isZero();
    }

    @Test
    void movesMoneyAndRefusesWhatThePlayerDoesNotHave() {
        assertThat(EconomyUtils.withdraw(ann, 40)).isTrue();
        assertThat(EconomyUtils.deposit(ann.getUniqueId(), 5)).isTrue();
        assertThat(EconomyUtils.withdraw(ann, 66)).isFalse();
        assertThat(EconomyUtils.has(ann, 65)).isTrue();
        assertThat(EconomyUtils.has(ann, 65.01)).isFalse();
        assertThat(EconomyUtils.getBalance(ann)).isEqualTo(65);
        assertThat(economy.balanceOf(ann)).isEqualTo(65);
    }

    @Test
    void aRefusedDepositLetsTheTransferGiveTheMoneyBack() {
        economy.rule((operation, player, amount) ->
                operation == Operation.DEPOSIT && player.equals(bob.getUniqueId()) ? "Account frozen" : null);

        assertThat(EconomyUtils.transfer(ann, bob, 30)).isFalse();
        assertThat(economy.balanceOf(ann)).isEqualTo(100);
        assertThat(economy.balanceOf(bob)).isZero();

        economy.rule(null);
        assertThat(EconomyUtils.transfer(ann, bob, 30)).isTrue();
        assertThat(economy.balanceOf(bob)).isEqualTo(30);
    }

    @Test
    void aRuleThatThrowsReachesTheCallerAndMovesNothing() {
        var offline = new IllegalStateException("economy database offline");
        for (Operation broken : Operation.values()) {
            economy.rule((operation, player, amount) -> {
                if (operation == broken) {
                    throw offline;
                }
                return null;
            });
            // EconomyUtils reads the balance before a withdrawal.
            assertThatThrownBy(() -> {
                EconomyUtils.deposit(bob, 0.5);
                EconomyUtils.withdraw(ann, 10);
            }).isSameAs(offline);
            assertThat(economy.balanceOf(ann)).isEqualTo(100);
        }
    }

    @Test
    void theFormatCanBeReplaced() {
        assertThat(EconomyUtils.format(12.5)).isEqualTo("12.50");
        economy.format(amount -> "$" + (int) amount);
        assertThat(EconomyUtils.format(12.5)).isEqualTo("$12");
        economy.format(amount -> null);
        assertThat(economy.format(12.5)).isNull();
    }

    @Test
    @SuppressWarnings("deprecation")
    void behavesAsAVaultEconomyWhenUsedDirectly() {
        Economy vault = economy;

        var refused = vault.withdrawPlayer(ann, 101);
        assertThat(refused.type).isEqualTo(ResponseType.FAILURE);
        assertThat(refused.errorMessage).isEqualTo("Insufficient funds");
        assertThat(refused.balance).isEqualTo(100);
        assertThat(vault.depositPlayer(ann, -1).transactionSuccess()).isFalse();
        assertThat(vault.withdrawPlayer(ann, -1).transactionSuccess()).isFalse();
        assertThat(vault.depositPlayer(ann, Double.NaN).transactionSuccess()).isFalse();
        assertThat(vault.withdrawPlayer(ann, "world", 1).balance).isEqualTo(99);
        assertThat(vault.depositPlayer(ann.getName(), 1).balance).isEqualTo(100);
        assertThat(vault.getBalance(ann.getName(), "world")).isEqualTo(100);
        assertThat(vault.bankBalance("bank").type).isEqualTo(ResponseType.NOT_IMPLEMENTED);

        economy.rule((operation, player, amount) -> amount > 10 ? "At most 10" : null);
        assertThat(vault.depositPlayer(ann, 10).transactionSuccess()).isTrue();
        assertThat(vault.depositPlayer(ann, 11).errorMessage).isEqualTo("At most 10");

        economy.rule((operation, player, amount) -> "closed");
        assertThatThrownBy(() -> vault.getBalance(ann)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("throw from the rule");
    }
}
