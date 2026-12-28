package com.ultikits.ultitools.utils;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.RegisteredServiceProvider;

import javax.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.services.EconomyProvider;
import com.ultikits.ultitools.services.impl.VaultEconomyProvider;

/**
 * Utility class for economy operations using Vault.
 * Provides convenient static methods for common economy operations.
 * <p>
 * <b>{@code @ApiStatus.Internal} note (D-08/D-09, #451, 6.3.0):</b> this class's own PUBLIC
 * signatures — including {@link #getEconomy()}'s Vault-typed return — are frozen for backward
 * compatibility: six modules already call this façade directly, and this plan changes none of
 * their call sites. That is the one deliberate exception to the framework's structural guard
 * against soft-dependency types in reflected signatures
 * ({@code buildtools.SoftDependencySignatureInvariantTest}) — this class carries its own explicit
 * allowlist entry there, with this paragraph as the one-line reason required of every entry.
 * <p>
 * Internally, every operation now delegates to the internal {@link EconomyProvider} seam and
 * reports the economy's unavailability honestly (D-08): the server's console gets exactly one
 * {@code WARNING} per calling module per server session, naming the module, distinguishing
 * "Vault is not installed" from "Vault is installed but no provider is registered", stating this
 * is the server operator's environment rather than a framework or module defect, and giving the
 * install instruction. For a VaultUnlocked-only registration it names the plugin and suggests
 * enabling legacy Vault support instead. This is a server-console line — it is never routed to the panel, since it
 * names which modules are installed.
 *
 * @author wisdomme
 * @version 1.0.0
 * @since 6.2.0
 */
public final class EconomyUtils {

    /** Attribution key used when no registered module's package appears anywhere on the calling stack. */
    static final String UNKNOWN_MODULE = "an unknown caller";

    // The internal seam every operation below delegates to (D-08/D-09). Framework bootstrap
    // (DependenceManagers) replaces this with the same instance it registers into the IoC
    // container via setProvider(); the field starts non-null so a module calling EconomyUtils
    // before the framework finishes booting (or in a test with no live UltiTools instance) still
    // gets a safe, real answer rather than a NullPointerException.
    private static volatile EconomyProvider provider = new VaultEconomyProvider();

    private static final StackWalker WALKER = StackWalker.getInstance();
    private static volatile Attribution attribution;

    private static final Set<String> warnedModules = Collections.synchronizedSet(new LinkedHashSet<>());

    /** Frames skipped when locating an unattributed caller's own package (#489). */
    private static final String[] FRAMEWORK_AND_JDK_PREFIXES = {
            "com.ultikits.ultitools.", "java.", "javax.", "jdk.", "sun.", "com.sun."
    };

    private EconomyUtils() {
        // Utility class
    }

    /**
     * Framework-internal wiring point — called once by {@code DependenceManagers} at bootstrap
     * with the same {@link EconomyProvider} instance it registers into the IoC container. Not
     * meant to be called by module code; public only because {@code DependenceManagers} lives in
     * another package.
     *
     * @param provider the active economy provider
     */
    public static void setProvider(EconomyProvider provider) {
        EconomyUtils.provider = provider != null ? provider : new VaultEconomyProvider();
        attribution = null;
    }

    /**
     * Logs the framework's one start-up line naming the current economy service state (D-08).
     * Framework-internal — called once by {@code DependenceManagers} after {@link #setProvider}.
     */
    public static void logStartupState() {
        EconomyProvider.State state = provider.getState();
        String message;
        switch (state) {
            case VAULT_NOT_INSTALLED:
                message = "[UltiTools-API] Vault not installed - economy service unavailable.";
                break;
            case NO_PROVIDER_REGISTERED:
                String advice = vaultUnlockedAdvice();
                message = advice != null ? "[UltiTools-API] " + advice
                        : "[UltiTools-API] Vault detected, but no economy provider is registered - "
                        + "economy service unavailable.";
                break;
            case AVAILABLE:
            default:
                message = "[UltiTools-API] Hooked into Vault, economy provider: " + provider.getProviderName() + ".";
                break;
        }
        log(message, true);
    }

    /**
     * Checks whether the economy provider is currently set up.
     * <p>
     * [Rule 1 fix, CR-01, 16-07]: re-checks the live {@link #provider} on every call, exactly
     * like every sibling operation, instead of latching a failed first attempt forever — Vault
     * (or the economy plugin that registers a provider with it) can start after this framework's
     * own bootstrap runs, since Bukkit gives no ordering guarantee beyond declared dependencies.
     *
     * @return true if economy was set up successfully
     */
    public static boolean setup() {
        reportIfUnavailable();
        return provider.getState() == EconomyProvider.State.AVAILABLE;
    }

    /**
     * Checks if Vault economy is available.
     *
     * @return true if economy is available
     */
    public static boolean isAvailable() {
        // A caller may skip all balance operations after a negative availability check.
        // Report the missing provider here so that the request is still visible.
        reportIfUnavailable();
        return provider.getState() == EconomyProvider.State.AVAILABLE;
    }

    /**
     * Gets the economy instance.
     * <p>
     * [Rule 1 fix, CR-01, 16-07]: re-checks the live {@link #provider} on every call and reports
     * D-08's honest unavailability warning, exactly like every sibling operation, instead of
     * caching a failed first attempt for the rest of the server's uptime (the same defect class
     * reproduced by this seam's own two frozen-signature methods).
     *
     * @return the economy instance, or null if not available
     */
    @Nullable
    public static Economy getEconomy() {
        reportIfUnavailable();
        if (provider.getState() != EconomyProvider.State.AVAILABLE) {
            return null;
        }
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        return rsp == null ? null : rsp.getProvider();
    }

    /**
     * Gets the balance of a player.
     *
     * @param player the player
     * @return the balance, or 0 if economy is not available
     */
    public static double getBalance(OfflinePlayer player) {
        reportIfUnavailable();
        return provider.getBalance(player);
    }

    /**
     * Gets the balance of a player by UUID.
     *
     * @param uuid the player's UUID
     * @return the balance, or 0 if economy is not available
     */
    public static double getBalance(UUID uuid) {
        return getBalance(Bukkit.getOfflinePlayer(uuid));
    }

    /**
     * Checks if a player has at least the specified amount.
     *
     * @param player the player
     * @param amount the amount to check
     * @return true if the player has at least the amount
     */
    public static boolean has(OfflinePlayer player, double amount) {
        reportIfUnavailable();
        return provider.has(player, amount);
    }

    /**
     * Checks if a player has at least the specified amount.
     *
     * @param uuid   the player's UUID
     * @param amount the amount to check
     * @return true if the player has at least the amount
     */
    public static boolean has(UUID uuid, double amount) {
        return has(Bukkit.getOfflinePlayer(uuid), amount);
    }

    private static boolean isTransactionAmount(double amount) {
        return Double.isFinite(amount) && amount > 0;
    }

    /**
     * Deposits money into a player's account.
     *
     * @param player the player
     * @param amount the amount to deposit, finite and greater than zero
     * @return true if the deposit was successful; always false for zero, a negative amount, an infinity or NaN
     */
    public static boolean deposit(OfflinePlayer player, double amount) {
        reportIfUnavailable();
        return isTransactionAmount(amount) && provider.deposit(player, amount);
    }

    /**
     * Deposits money into a player's account.
     *
     * @param uuid   the player's UUID
     * @param amount the amount to deposit, finite and greater than zero
     * @return true if the deposit was successful; always false for zero, a negative amount, an infinity or NaN
     */
    public static boolean deposit(UUID uuid, double amount) {
        return deposit(Bukkit.getOfflinePlayer(uuid), amount);
    }

    /**
     * Withdraws money from a player's account.
     *
     * @param player the player
     * @param amount the amount to withdraw, finite and greater than zero
     * @return true if the withdrawal was successful; always false for zero, a negative amount, an infinity or NaN
     */
    public static boolean withdraw(OfflinePlayer player, double amount) {
        reportIfUnavailable();
        return isTransactionAmount(amount) && provider.withdraw(player, amount);
    }

    /**
     * Withdraws money from a player's account.
     *
     * @param uuid   the player's UUID
     * @param amount the amount to withdraw, finite and greater than zero
     * @return true if the withdrawal was successful; always false for zero, a negative amount, an infinity or NaN
     */
    public static boolean withdraw(UUID uuid, double amount) {
        return withdraw(Bukkit.getOfflinePlayer(uuid), amount);
    }

    /**
     * Transfers money from one player to another.
     *
     * @param from   the player to withdraw from
     * @param to     the player to deposit to
     * @param amount the amount to transfer, finite and greater than zero
     * @return true if the transfer was successful; always false for zero, a negative amount, an infinity or NaN
     */
    public static boolean transfer(OfflinePlayer from, OfflinePlayer to, double amount) {
        if (!isTransactionAmount(amount)) {
            return false;
        }
        if (!has(from, amount)) {
            return false;
        }
        if (!withdraw(from, amount)) {
            return false;
        }
        if (!deposit(to, amount)) {
            // Rollback
            deposit(from, amount);
            return false;
        }
        return true;
    }

    /**
     * Transfers money from one player to another.
     *
     * @param from   the UUID of the player to withdraw from
     * @param to     the UUID of the player to deposit to
     * @param amount the amount to transfer, finite and greater than zero
     * @return true if the transfer was successful; always false for zero, a negative amount, an infinity or NaN
     */
    public static boolean transfer(UUID from, UUID to, double amount) {
        return transfer(Bukkit.getOfflinePlayer(from), Bukkit.getOfflinePlayer(to), amount);
    }

    /**
     * Charges a player now, runs the delivery on the player's next tick, and gives the money back if the
     * delivery never started:
     *
     * <pre>{@code
     * EconomyUtils.purchase(scheduler, player, 100, FailedDelivery.REFUND, () -> give(player))
     *         .thenAccept(result -> {
     *             if (result == PurchaseResult.DECLINED) {
     *                 player.sendMessage("You cannot afford this.");
     *             }
     *         });
     * }</pre>
     *
     * <p>Pass the {@link Scheduler} injected into your module or into your connected external plugin; both
     * behave the same. The delivery runs as {@link com.ultikits.ultitools.scheduling.TaskContext#runOrElse}
     * describes. It does not start if the player leaves or has died and not respawned, if your module is unloaded
     * or your plugin disconnects, or if the server stops first. The player is then refunded, whatever
     * {@code onFailure} says. A delivery that starts and throws is logged, and {@code onFailure} decides about
     * the money. A delivery counts as done when it returns, so do not only start asynchronous work in it.
     *
     * <p>A charge is refunded at most once, and only into the economy that took it. Your code must not refund
     * as well.
     *
     * <p>Vault does not promise that an economy plugin may be called from other threads, so this method must
     * be called on the server thread, and charges and refunds on it too. The returned stage completes on it:
     * before this method returns if nothing was taken, otherwise when the delivery or refund is over. The one
     * exception is an owner that is unloaded on another thread, which the framework itself never does: the
     * stage then completes there, with {@link PurchaseResult#REFUND_UNCONFIRMED}. During
     * an unload your scheduler already refuses tasks, so do the work in the dependent action directly.
     * As of 7.11.0, {@link com.ultikits.ultitools.playerdata.PlayerData#change} still works there.
     *
     * <p><b>When the server stops.</b> A purchase whose delivery has not started is refunded while your
     * module or plugin is unloaded. If the economy plugin was disabled before that, the money cannot be given
     * back and the result is {@link PurchaseResult#REFUND_UNCONFIRMED}, with a warning in the log. An
     * external plugin avoids this by declaring the economy plugin in {@code softdepend}, because the server
     * disables dependents first. <b>A crash is not covered:</b> if the server process dies between the charge
     * and the end of the delivery, there is no refund and no record. Keep your own record if that matters.
     *
     * @param scheduler the scheduler of the module or external plugin that sells
     * @param player    the online player who pays and receives
     * @param price     the amount to take, finite and greater than zero; deliver free items without this method
     * @param onFailure what happens to the money if the delivery starts and then throws
     * @param delivery  gives the player what was bought; runs at most once
     * @return a stage that always completes normally, with how the purchase ended
     * @throws IllegalArgumentException if the price is not finite or not greater than zero
     * @throws IllegalStateException    if called off the server thread; nothing was taken
     * @since 7.10.0
     */
    public static CompletionStage<PurchaseResult> purchase(Scheduler scheduler, Player player, double price,
                                                           FailedDelivery onFailure, Runnable delivery) {
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(onFailure, "onFailure");
        Objects.requireNonNull(delivery, "delivery");
        if (!isTransactionAmount(price)) {
            throw new IllegalArgumentException("price must be finite and greater than zero: " + price);
        }
        if (!Purchase.onServerThread()) {
            throw new IllegalStateException("A purchase must start on the server thread");
        }
        reportIfUnavailable();
        return new Purchase(provider, scheduler, player, price, onFailure, delivery).start();
    }

    /**
     * Formats an amount according to the economy's format. As of 7.10.0, an economy plugin whose own
     * formatting returns {@code null} or throws gets the plain two-decimal format instead, and one
     * warning names it. Errors from balance and payment calls are not hidden.
     *
     * @param amount the amount to format
     * @return the formatted amount string, never {@code null}
     */
    public static String format(double amount) {
        reportIfUnavailable();
        return provider.format(amount);
    }

    /**
     * Gets the singular currency name. Vault preserves empty names and substitutes {@code coins} for null.
     *
     * @return the currency name
     */
    public static String getCurrencyName() {
        reportIfUnavailable();
        return provider.getCurrencyNameSingular();
    }

    /**
     * Gets the plural currency name. Vault preserves empty names and substitutes {@code coins} for null.
     *
     * @return the currency name (plural)
     */
    public static String getCurrencyNamePlural() {
        reportIfUnavailable();
        return provider.getCurrencyNamePlural();
    }

    /**
     * Resets the economy setup state. Used primarily for testing.
     */
    public static void reset() {
        warnedModules.clear();
        attribution = null;
        provider = new VaultEconomyProvider();
    }

    // === D-08 honest reporting ===

    /**
     * Called by every public operation above before delegating to {@link #provider}. Reports at
     * most once per calling module per server session, when the economy is unavailable — a
     * request made while it IS available is always silent and never touches {@link #warnedModules}.
     */
    private static void reportIfUnavailable() {
        EconomyProvider.State state = provider.getState();
        if (state == EconomyProvider.State.AVAILABLE) {
            if (attribution != null) {
                attribution = null;
            }
            return;
        }
        Attribution index = currentAttribution(state);
        Caller caller = WALKER.walk(frames -> index.attribute(frames.map(StackWalker.StackFrame::getClassName).iterator()));
        if (caller.module != null) {
            reportEconomyStateIfUnavailable(caller.module);
        } else {
            reportUnattributedIfUnavailable(caller.callerPackage);
        }
    }

    record Caller(String module, String callerPackage) {}

    /**
     * The WARN/dedup logic, taking the calling module's name directly rather than resolving it
     * from the live call stack. Package-private so {@code EconomyUtilsReportingTest} can drive the
     * seven D-08 behaviours directly, without needing a fully-registered module fixture just to
     * exercise dedup/state-text logic that does not semantically depend on how the module's name
     * was obtained. {@link #reportIfUnavailable()} is the one real call site, which resolves the
     * module name from the live stack.
     *
     * @param moduleName the calling module's name, or {@code null} for an unattributed caller
     *                    (behavior: a request whose stack contains no registered module package
     *                    still logs once, attributed to {@link #UNKNOWN_MODULE}, and never throws)
     */
    static void reportEconomyStateIfUnavailable(String moduleName) {
        EconomyProvider.State state = provider.getState();
        if (state == EconomyProvider.State.AVAILABLE) {
            return;
        }
        String dedupKey = moduleName == null ? UNKNOWN_MODULE : moduleName;
        if (!warnedModules.add(dedupKey)) {
            return;
        }
        log(buildWarningMessage(dedupKey, state), false);
    }

    /**
     * The WARN/dedup logic for a request attribution could not name (#489): the warning still
     * names {@link #UNKNOWN_MODULE}, exactly as before, but its once-per-session dedup is keyed by
     * the package of the closest calling frame outside the framework and the JDK, so a second
     * unattributable caller in a different package gets its own warning instead of none. The
     * number of keys is bounded by the number of distinct calling packages. Package-private for
     * the same reason as {@link #reportEconomyStateIfUnavailable(String)}.
     *
     * @param callerPackage the closest calling frame's package, or {@code null} when none could be
     *                      determined (then the single {@link #UNKNOWN_MODULE} slot is used)
     */
    static void reportUnattributedIfUnavailable(String callerPackage) {
        EconomyProvider.State state = provider.getState();
        if (state == EconomyProvider.State.AVAILABLE) {
            return;
        }
        String dedupKey = callerPackage == null ? UNKNOWN_MODULE : UNKNOWN_MODULE + " in " + callerPackage;
        if (!warnedModules.add(dedupKey)) {
            return;
        }
        log(buildWarningMessage(UNKNOWN_MODULE, state), false);
    }

    private static boolean isFrameworkOrJdkClass(String className) {
        for (String prefix : FRAMEWORK_AND_JDK_PREFIXES) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static String vaultUnlockedAdvice() {
        if (Bukkit.getServer() == null) return null;
        var services = Bukkit.getServicesManager();
        for (Class<?> service : services.getKnownServices()) {
            if (!"net.milkbowl.vault2.economy.Economy".equals(service.getName())) continue;
            var registration = services.getRegistration(service);
            if (registration != null) {
                return registration.getPlugin().getName() + " registered only a VaultUnlocked economy. "
                        + "Enable legacy Vault support in that plugin to make economy features available.";
            }
        }
        return null;
    }

    private static String buildWarningMessage(String moduleName, EconomyProvider.State state) {
        if (state == EconomyProvider.State.NO_PROVIDER_REGISTERED) {
            String advice = vaultUnlockedAdvice();
            if (advice != null) {
                return "[UltiTools-API] Module '" + moduleName + "' requested the unavailable economy service. " + advice;
            }
        }
        String cause = state == EconomyProvider.State.VAULT_NOT_INSTALLED
                ? "Vault is not installed on this server"
                : "Vault is installed, but no economy provider is registered with it";
        return "[UltiTools-API] Module '" + moduleName + "' requested the economy service, but "
                + cause + ". This is the server's environment, not a defect in UltiTools or in '"
                + moduleName + "'. Install Vault and an economy plugin (e.g. EssentialsX) that "
                + "registers a Vault economy provider to enable economy features.";
    }

    /** Logs one warning with its cause, by the same route as {@link #log}. */
    static void warn(String message, @Nullable Throwable cause) {
        UltiTools instance = UltiTools.getInstance();
        if (instance != null && instance.getLogger() != null) {
            instance.getLogger().log(Level.WARNING, message, cause);
        } else if (Bukkit.getServer() != null) {
            Bukkit.getLogger().log(Level.WARNING, message, cause);
        }
    }

    private static void log(String message, boolean info) {
        UltiTools instance = UltiTools.getInstance();
        if (instance != null && instance.getLogger() != null) {
            if (info) {
                instance.getLogger().info(message);
            } else {
                instance.getLogger().warning(message);
            }
            return;
        }
        // No live UltiTools instance -- fall back to Bukkit's own logger, but only when a live
        // Server actually exists (Bukkit.getLogger() dereferences it internally too). Without
        // either, there is nowhere safe left to log to; silently drop rather than throw --
        // "never throws" is one of D-08's own truths. Measured: DependenceManagersTest invokes
        // the real initCoreServices() against a bare Mockito JavaPlugin with no live Server at
        // all, exactly this case.
        if (Bukkit.getServer() == null) {
            return;
        }
        if (info) {
            Bukkit.getLogger().info(message);
        } else {
            Bukkit.getLogger().warning(message);
        }
    }

    // Hold no module, loader or Class strongly. Reuse each live instance's roots across changes
    // to other hosts. A registration in progress is visible only on the registering thread.
    private record ModuleRoots(WeakReference<UltiToolsPlugin> module, Map<String, String> roots) {}

    record Attribution(List<ModuleRoots> modules, Map<String, String> external,
                               EconomyProvider.State state, Map<String, String> roots,
                               Map<String, FrameMatch> frames) {
        static Attribution unavailable(EconomyProvider.State state) {
            return new Attribution(List.of(), Map.of(), state, Map.of(), Map.of());
        }

        boolean matches(List<UltiToolsPlugin> loaded, Map<String, String> connected, EconomyProvider.State current) {
            if (current != state || loaded.size() != modules.size() || !external.equals(connected)) {
                return false;
            }
            for (int i = 0; i < loaded.size(); i++) {
                if (!modules.get(i).module.refersTo(loaded.get(i))) {
                    return false;
                }
            }
            return true;
        }

        // A shared root ends module attribution even when a more distant frame has a unique owner.
        Caller attribute(Iterator<String> stack) {
            String fallback = null;
            boolean unknown = roots.isEmpty();
            while (stack.hasNext()) {
                String name = stack.next();
                if (fallback == null && !isFrameworkOrJdkClass(name)) {
                    fallback = name;
                }
                // Cache each frame, never the whole stack: two hosts can call the same helper.
                if (!unknown) {
                    FrameMatch match = match(name);
                    if (match.kind == MatchKind.RESOLVED) {
                        return new Caller(match.module, null);
                    }
                    unknown = match.kind == MatchKind.AMBIGUOUS;
                }
                if (unknown && fallback != null) {
                    break;
                }
            }
            int dot = fallback == null ? -1 : fallback.lastIndexOf('.');
            return new Caller(null, dot > 0 ? fallback.substring(0, dot) : null);
        }

        private FrameMatch match(String name) {
            return frames.computeIfAbsent(name, key -> matchFrame(key, roots));
        }
    }

    private static Attribution currentAttribution(EconomyProvider.State state) {
        UltiTools framework = UltiTools.getInstance();
        PluginManager manager = framework == null ? null : framework.getPluginManager();
        if (manager == null) {
            attribution = null;
            return Attribution.unavailable(state);
        }
        Attribution previous = attribution;
        List<UltiToolsPlugin> loaded = manager.getPluginList();
        Map<String, String> external = manager.getConnectedExternalScanPackages();
        var registering = manager.getModuleBeingRegistered();
        if (registering == null && previous != null && previous.matches(loaded, external, state)) {
            return previous;
        }
        var modules = new ArrayList<ModuleRoots>();
        Map<String, String> roots = new LinkedHashMap<>();
        try {
            if (registering != null) {
                addModuleRoots(roots, manager, registering.getValue(), registering.getKey());
            }
            for (UltiToolsPlugin plugin : loaded) {
                ModuleRoots entry = rootsFor(previous, manager, plugin);
                modules.add(entry);
                entry.roots.forEach((pkg, owner) -> mergeScanPackageOwner(roots, pkg, owner));
            }
            addExternalPluginRoots(roots, external);
        } catch (ConcurrentModificationException | NullPointerException unavailable) {
            // A custom manager can still supply a live or incomplete list. Never cache that view.
            return Attribution.unavailable(state);
        }
        var result = new Attribution(modules, external, state, roots,
                Collections.synchronizedMap(new WeakHashMap<>()));
        if (registering == null) {
            attribution = result;
        }
        return result;
    }

    private static ModuleRoots rootsFor(Attribution previous, PluginManager manager, UltiToolsPlugin plugin) {
        if (previous != null) {
            for (ModuleRoots entry : previous.modules) {
                if (entry.module.refersTo(plugin)) {
                    return entry;
                }
            }
        }
        Map<String, String> roots = new LinkedHashMap<>();
        addModuleRoots(roots, manager, plugin.getClass(), plugin.getPluginName());
        return new ModuleRoots(new WeakReference<>(plugin), roots);
    }

    /**
     * Merges one (scan package, module name) declaration into {@code prefixToModule}, in place.
     * Two or more DIFFERENT modules declaring the identical scan-package string is recorded as
     * ambiguous ownership by setting that entry's value to {@code null} — GREEN fix, Codex P2,
     * PR #463, gate-2 finding on this branch's own code, {@code EconomyUtils.java:440}. The
     * previous behaviour ({@code Map#putIfAbsent}, now replaced) silently kept only the
     * FIRST-registered module for a shared root and discarded every later one, so which module a
     * shared root's frames got attributed to depended on module <b>load order</b>, not on which
     * module the request actually came from — the D-08 warning could name the wrong module, and
     * the wrongly-named module's dedup slot silently absorbed the true caller's one-per-session
     * warning, suppressing it entirely.
     * <p>
     * An ambiguous winning prefix stops the search, so the request cannot be attributed to
     * an unrelated outer frame.
     * <p>
     * <b>Why not resolve ownership from the calling class's {@code ClassLoader}/code source
     * instead:</b> every module in this framework is loaded by the same shared
     * {@code ultiToolsClassLoader} (see {@code UltiTools}'s bootstrap sequence), so neither signal
     * cleanly separates two modules sharing one package in this codebase — building attribution on
     * it would be the string-matching-on-a-third-party-convention mistake this project already
     * removed once (see {@code SecurityPolicy}'s deleted name-based classload filters) in a new
     * position. Keeping every owner seen for a root and reporting an honest "unknown" when a root
     * has more than one is reliable regardless of classloader topology, and costs nothing the
     * normal (single-owner) case was already paying.
     *
     * @param prefixToModule the map being built, mutated in place; an existing {@code null} value
     *                       (already-ambiguous) is left as {@code null} — one differing later
     *                       owner is enough to mark a root ambiguous permanently for this build
     * @param pkg            the scan package being registered
     * @param owner          the module declaring it
     */
    static void mergeScanPackageOwner(Map<String, String> prefixToModule, String pkg, String owner) {
        if (prefixToModule.containsKey(pkg)) {
            String existingOwner = prefixToModule.get(pkg);
            if (existingOwner != null && !existingOwner.equals(owner)) {
                prefixToModule.put(pkg, null);
            }
        } else {
            prefixToModule.put(pkg, owner);
        }
    }

    /**
     * Merges one module's attribution roots into {@code prefixToModule}: every declared scan root
     * ({@link PluginManager#getPluginScanPackages(Class)}), plus the module main class's own
     * package as an implicit root (#489) -- a module whose declared roots do not cover its own
     * package used to be unattributable for callers in that package. The implicit root goes
     * through {@link #mergeScanPackageOwner} like a declared one, so the same rules apply: the
     * longest matching prefix wins, and the same prefix claimed by two different modules is
     * ambiguous. A root equal to one of the module's own declared roots changes nothing.
     *
     * @param prefixToModule the map being built, mutated in place
     * @param pluginManager  source of the declared roots
     * @param pluginClass    the module's main class
     * @param owner          the module's name
     */
    static void addModuleRoots(Map<String, String> prefixToModule, PluginManager pluginManager,
                               Class<? extends UltiToolsPlugin> pluginClass, String owner) {
        for (String pkg : pluginManager.getPluginScanPackages(pluginClass)) {
            mergeScanPackageOwner(prefixToModule, pkg, owner);
        }
        Package ownPackage = pluginClass.getPackage();
        if (ownPackage != null && !ownPackage.getName().isEmpty()) {
            mergeScanPackageOwner(prefixToModule, ownPackage.getName(), owner);
        }
    }

    /**
     * The three possible outcomes of matching one stack frame against {@code prefixToModule}
     * (Codex P2, PR #463, round 3): a bare {@code null} return collapsed "this frame belongs to no
     * registered module" and "this frame's closest root is claimed by two or more DIFFERENT
     * modules" into the same value, and the last two review rounds both found a defect that traces
     * straight back to that conflation — a {@code NONE} frame must let the per-frame walk continue
     * outward (a real non-match, no evidence either way), while an {@code AMBIGUOUS} frame must
     * terminate the walk immediately (real evidence that a module frame exists here, but WHICH
     * module cannot be determined). See {@link Attribution#attribute(Iterator)}.
     */
    private enum MatchKind {
        /** No registered scan root matched this frame's class name at all. */
        NONE,
        /** The closest (longest) matching scan root for this frame has 2+ distinct owners. */
        AMBIGUOUS,
        /** The closest (longest) matching scan root has exactly one owner. */
        RESOLVED
    }

    /**
     * One frame's match outcome: the {@link MatchKind}, plus the resolved module name when (and
     * only when) {@code kind == RESOLVED}. Immutable, package-visible only through
     * {@link #matchFrame(String, Map)}'s return type.
     */
    private static final class FrameMatch {
        private static final FrameMatch NO_MATCH = new FrameMatch(MatchKind.NONE, null);
        private static final FrameMatch AMBIGUOUS_MATCH = new FrameMatch(MatchKind.AMBIGUOUS, null);

        private final MatchKind kind;
        private final String module;

        private FrameMatch(MatchKind kind, String module) {
            this.kind = kind;
            this.module = module;
        }

        private static FrameMatch resolved(String module) {
            return new FrameMatch(MatchKind.RESOLVED, module);
        }
    }

    /**
     * Matches a single frame's class name against every entry in {@code prefixToModule}, applying
     * the longest matching prefix rule used by {@link Attribution#attribute(Iterator)},
     * and reports the outcome as a {@link FrameMatch} rather than a bare, ambiguity-erasing
     * {@code String}.
     *
     * @param className      the frame's fully-qualified class name
     * @param prefixToModule package prefix to sole owner, or to {@code null} when 2+ distinct
     *                       modules declared it (see {@link #mergeScanPackageOwner})
     * @return {@link FrameMatch#NO_MATCH} when nothing matches, {@link FrameMatch#AMBIGUOUS_MATCH}
     *         when the closest (longest) matching entry's value is {@code null}, or a
     *         {@link FrameMatch#resolved} result carrying that entry's sole owner otherwise
     */
    private static FrameMatch matchFrame(String className, Map<String, String> prefixToModule) {
        String bestPrefix = null;
        String bestModule = null;
        boolean bestHasSingleOwner = false;
        for (Map.Entry<String, String> entry : prefixToModule.entrySet()) {
            String pkg = entry.getKey();
            // [Rule 1 fix, Codex P2, 16-07]: a raw String#startsWith("com.example.foo") also
            // matches the unrelated sibling package "com.example.foobar" -- require an actual
            // package boundary (either an exact match, or the prefix followed by '.').
            boolean matches = className.equals(pkg) || className.startsWith(pkg + ".");
            if (matches && (bestPrefix == null || pkg.length() > bestPrefix.length())) {
                // [Rule 1 fix, Codex P2, PR #463/#482]: when this frame also matches a
                // shorter/broader prefix already seen (e.g. "com.example" vs
                // "com.example.shop"), keep the longer one -- the most specific package is the
                // frame's actual owner, regardless of which entry the map iterates first.
                bestPrefix = pkg;
                bestModule = entry.getValue();
                bestHasSingleOwner = bestModule != null;
            }
        }
        if (bestPrefix == null) {
            return FrameMatch.NO_MATCH;
        }
        return bestHasSingleOwner ? FrameMatch.resolved(bestModule) : FrameMatch.AMBIGUOUS_MATCH;
    }

    /**
     * Merges every connected External Plugin API consumer's scan package into {@code
     * prefixToModule} under the plugin's name (#462), by the same rules as a module's roots. An
     * empty scan package (a plugin main class in the default package) contributes nothing.
     *
     * @param prefixToModule the map being built, mutated in place
     * @param connected      connected external plugin names and their scan packages
     */
    private static void addExternalPluginRoots(Map<String, String> prefixToModule, Map<String, String> connected) {
        for (Map.Entry<String, String> external : connected.entrySet()) {
            String scanPackage = external.getValue();
            if (scanPackage != null && !scanPackage.isEmpty()) {
                mergeScanPackageOwner(prefixToModule, scanPackage, external.getKey());
            }
        }
    }
}
