package com.ultikits.ultitools.testkit.doubles;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.DoubleFunction;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;

/**
 * Experimental economy plugin for tests, with balances in memory. Pass it to code that takes a Vault
 * {@link Economy}, or {@link #install} it for code that uses {@code EconomyUtils} or Bukkit's
 * services manager. Both work for module authors and external plugin developers, with or without
 * {@code @UltiToolsTest}.
 *
 * <p>Vault's API must be on the test class path; the test kit does not bring it.
 *
 * <p>Every player has an account, starting at zero. Worlds are ignored and banks are not implemented.
 * Methods that take a player name need a Bukkit server, such as {@code MockBukkit.mock()}.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
@SuppressWarnings("deprecation") // Vault still requires its name-based methods.
public final class TestEconomy extends AbstractEconomy {
    private static final Rule ALLOW = (operation, player, amount) -> null;
    private static final DoubleFunction<String> TWO_DECIMALS = amount -> String.format(Locale.ROOT, "%.2f", amount);

    private final Map<UUID, Double> balances = new HashMap<>();
    private volatile Rule rule = ALLOW;
    private volatile DoubleFunction<String> format = TWO_DECIMALS;

    /** What the code under test asked the economy to do. */
    public enum Operation {
        /** A balance was read, also by {@code has}. */
        BALANCE,
        /** Money is about to be taken. */
        WITHDRAW,
        /** Money is about to be given. */
        DEPOSIT
    }

    /** Decides whether a call goes through. See {@link TestEconomy#rule(Rule)}. */
    @FunctionalInterface
    public interface Rule {
        /**
         * Called before each balance read, withdrawal and deposit. Throw to make the call throw.
         *
         * @param operation the call being made
         * @param player    the account holder's id
         * @param amount    the amount, or zero for a balance read
         * @return the reason for refusing a withdrawal or deposit, or {@code null} to let the call through
         */
        @Nullable String refusal(Operation operation, UUID player, double amount);
    }

    /**
     * Registers this economy on the server as Vault's provider, replacing a {@code TestEconomy} installed
     * earlier. Adds a mock plugin named {@code Vault} if the server has none. Unmocking the server removes both.
     *
     * @param server the running MockBukkit server
     * @return this economy
     */
    public TestEconomy install(ServerMock server) {
        var services = server.getServicesManager();
        for (var registration : List.copyOf(services.getRegistrations(Economy.class))) {
            if (registration.getProvider() instanceof TestEconomy earlier) {
                services.unregister(Economy.class, earlier);
            }
        }
        Plugin vault = server.getPluginManager().getPlugin("Vault");
        services.register(Economy.class, this, vault == null ? MockBukkit.createMockPlugin("Vault") : vault,
                ServicePriority.Highest);
        return this;
    }

    /**
     * Sets a balance, regardless of the {@linkplain #rule(Rule) rule}.
     *
     * @param player the account holder
     * @param amount the new balance
     * @return this economy
     */
    public TestEconomy setBalance(OfflinePlayer player, double amount) {
        synchronized (balances) {
            balances.put(player.getUniqueId(), amount);
        }
        return this;
    }

    /**
     * Returns a balance for an assertion, regardless of the {@linkplain #rule(Rule) rule}.
     *
     * @param player the account holder
     * @return the current balance
     */
    public double balanceOf(OfflinePlayer player) {
        return stored(player.getUniqueId());
    }

    /**
     * Refuses or breaks calls until another rule replaces this one. For example, to refuse deposits
     * to one player, as an economy does with a frozen account:
     * <pre>{@code
     * economy.rule((operation, player, amount) ->
     *         operation == Operation.DEPOSIT && player.equals(bob.getUniqueId()) ? "Account frozen" : null);
     * }</pre>
     * A refused call moves no money and returns a Vault failure with the reason. A balance read
     * cannot be refused, only thrown from.
     *
     * @param newRule the rule, or {@code null} to let every call through again
     * @return this economy
     */
    public TestEconomy rule(@Nullable Rule newRule) {
        rule = newRule == null ? ALLOW : newRule;
        return this;
    }

    /**
     * Replaces the default format of two decimals. Some economy plugins return {@code null}:
     * {@code economy.format(amount -> null)}.
     *
     * @param newFormat formats an amount; it may return {@code null} or throw
     * @return this economy
     */
    public TestEconomy format(DoubleFunction<String> newFormat) {
        format = Objects.requireNonNull(newFormat, "newFormat");
        return this;
    }

    private double stored(UUID player) {
        synchronized (balances) {
            return balances.getOrDefault(player, 0.0);
        }
    }

    private EconomyResponse move(Operation operation, OfflinePlayer player, double amount) {
        UUID id = player.getUniqueId();
        String refusal = rule.refusal(operation, id, amount);
        synchronized (balances) {
            double before = stored(id);
            double after = operation == Operation.DEPOSIT ? before + amount : before - amount;
            if (refusal == null && (Double.isNaN(amount) || amount < 0)) {
                refusal = "Amount must not be negative or NaN";
            } else if (refusal == null && operation == Operation.WITHDRAW && after < 0) {
                refusal = "Insufficient funds";
            }
            if (refusal != null) {
                return new EconomyResponse(0, before, ResponseType.FAILURE, refusal);
            }
            balances.put(id, after);
            return new EconomyResponse(amount, after, ResponseType.SUCCESS, null);
        }
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        if (rule.refusal(Operation.BALANCE, player.getUniqueId(), 0) != null) {
            throw new IllegalStateException("A TestEconomy rule returned a refusal for a balance read. "
                    + "Vault has no refused balance: throw from the rule, or return null.");
        }
        return stored(player.getUniqueId());
    }

    @Override public boolean has(OfflinePlayer player, double amount) { return getBalance(player) >= amount; }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        return move(Operation.WITHDRAW, player, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        return move(Operation.DEPOSIT, player, amount);
    }

    @Override public @Nullable String format(double amount) { return format.apply(amount); }
    @Override public boolean isEnabled() { return true; }
    @Override public String getName() { return "TestEconomy"; }
    @Override public int fractionalDigits() { return -1; }
    @Override public String currencyNameSingular() { return "coin"; }
    @Override public String currencyNamePlural() { return "coins"; }

    // Every player has an account.
    @Override public boolean hasAccount(OfflinePlayer player) { return true; }
    @Override public boolean hasAccount(OfflinePlayer player, String world) { return true; }
    @Override public boolean hasAccount(String name) { return true; }
    @Override public boolean hasAccount(String name, String world) { return true; }
    @Override public boolean createPlayerAccount(OfflinePlayer player) { return true; }
    @Override public boolean createPlayerAccount(OfflinePlayer player, String world) { return true; }
    @Override public boolean createPlayerAccount(String name) { return true; }
    @Override public boolean createPlayerAccount(String name, String world) { return true; }

    // Worlds share one balance, and names lead to the same account as the player's id.
    @Override public double getBalance(OfflinePlayer player, String world) { return getBalance(player); }
    @Override public double getBalance(String name) { return getBalance(Bukkit.getOfflinePlayer(name)); }
    @Override public double getBalance(String name, String world) { return getBalance(name); }
    @Override public boolean has(OfflinePlayer player, String world, double amount) { return has(player, amount); }
    @Override public boolean has(String name, double amount) { return has(Bukkit.getOfflinePlayer(name), amount); }
    @Override public boolean has(String name, String world, double amount) { return has(name, amount); }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, String world, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(String name, double amount) {
        return withdrawPlayer(Bukkit.getOfflinePlayer(name), amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(String name, String world, double amount) {
        return withdrawPlayer(name, amount);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, String world, double amount) {
        return depositPlayer(player, amount);
    }

    @Override
    public EconomyResponse depositPlayer(String name, double amount) {
        return depositPlayer(Bukkit.getOfflinePlayer(name), amount);
    }

    @Override
    public EconomyResponse depositPlayer(String name, String world, double amount) {
        return depositPlayer(name, amount);
    }

    private static EconomyResponse noBanks() {
        return new EconomyResponse(0, 0, ResponseType.NOT_IMPLEMENTED, "TestEconomy has no banks");
    }

    @Override public boolean hasBankSupport() { return false; }
    @Override public List<String> getBanks() { return List.of(); }
    @Override public EconomyResponse createBank(String bank, String player) { return noBanks(); }
    @Override public EconomyResponse deleteBank(String bank) { return noBanks(); }
    @Override public EconomyResponse bankBalance(String bank) { return noBanks(); }
    @Override public EconomyResponse bankHas(String bank, double amount) { return noBanks(); }
    @Override public EconomyResponse bankWithdraw(String bank, double amount) { return noBanks(); }
    @Override public EconomyResponse bankDeposit(String bank, double amount) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String bank, String player) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String bank, String player) { return noBanks(); }
}
