package com.ultikits.ultitools.manager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.UltiToolsException;

import lombok.SneakyThrows;

final class ModuleLifecycle {
    private final Supplier<Logger> logger;
    private final Supplier<org.bukkit.plugin.PluginManager> plugins;
    private final Supplier<UltiTools> frameworkSupplier;
    private final Supplier<TabCompletionManager> completersSupplier;
    private final Predicate<JavaPlugin> isConnected;
    private final Consumer<JavaPlugin> disableExternal;

    ModuleLifecycle(Supplier<Logger> logger, Supplier<org.bukkit.plugin.PluginManager> plugins,
            Supplier<UltiTools> frameworkSupplier, Supplier<TabCompletionManager> completersSupplier,
            Predicate<JavaPlugin> isConnected, Consumer<JavaPlugin> disableExternal) {
        this.logger = logger;
        this.plugins = plugins;
        this.frameworkSupplier = frameworkSupplier;
        this.completersSupplier = completersSupplier;
        this.isConnected = isConnected;
        this.disableExternal = disableExternal;
    }

    /**
     * Logs one WARNING for a host or framework teardown failure,
     * mirroring {@link ModuleRegistration#logPluginInitializationFailure(String, Throwable)}'s message shape
     * so both refusal classes (load-time, unload-time) read the same way in the console.
     * Package-private for the same reason as that method: a test-seam choice, not a widened
     * API surface.
     *
     * @param name the host or framework service, including the failed steps when known
     * @param thrown the teardown failure
     */
    void logPluginUnregistrationFailure(String name, Throwable thrown) {
        logger.get().log(
                Level.WARNING,
                String.format("[UltiTools-API] Failed to unregister plugin %s: %s", name, rootCauseMessage(thrown)),
                thrown
        );
    }

    /**
     * Walks {@code thrown}'s cause chain for the deepest {@link UltiToolsException}, returning
     * its message - or {@code thrown.getMessage()} if the chain holds none. Bounded via
     * identity-based cycle detection ({@link IdentityHashMap}) so a self-referential or cyclic
     * cause chain terminates instead of spinning.
     *
     * @param thrown the throwable whose cause chain is walked
     * @return the deepest {@link UltiToolsException}'s message, or {@code thrown}'s own message
     */
    static String rootCauseMessage(Throwable thrown) {
        Throwable deepest = null;
        Throwable current = thrown;
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        while (current != null && visited.add(current)) {
            if (current instanceof UltiToolsException) {
                deepest = current;
            }
            current = current.getCause();
        }
        return deepest != null ? deepest.getMessage() : thrown.getMessage();
    }

    @SneakyThrows
    static void unregister(PluginManager manager, UltiToolsPlugin plugin) {
        Throwable failure = detachModule(manager, plugin, manager.isNameInUseByAnotherLoadedCopy(plugin), true, plugin.getPluginName());
        if (failure != null) {
            throw failure;
        }
    }

    /**
     * The body of {@link PluginManager#unregister(UltiToolsPlugin)}.
     *
     * @param plugin         the module to unload
     * @param nameStillInUse whether another copy of the module -- listed, or being activated as
     *                       this copy's replacement -- shares its name, so that name-only
     *                       registrations must not be released by name (#506)
     * @param reportUnsaved  whether the module's never-saved configuration changes are named, once, before its
     *                       entities are released - at shutdown and at a normal unload or uninstall; a superseded
     *                       copy passes {@code false} because the replacement has already named them as dropped.
     *                       Nothing is written either way (17-65; review round 1 R65-I5)
     * @param logName        the host label used if teardown fails
     * @return the reported failure to propagate, if any
     */
    static @Nullable Throwable detachModule(PluginManager manager, UltiToolsPlugin plugin, boolean nameStillInUse, boolean reportUnsaved,
            String logName) {
        // A nested unregister can target an earlier module or one whose hook is still running.
        var unloading = manager.unloadingModules;
        if (unloading.isBound() && !unloading.get().add(plugin)) {
            return null;
        }
        HostAssembly assembly = manager.attachedModules.remove(plugin);
        if (assembly == null) {
            assembly = new HostAssembly(new ModuleHost(manager, plugin, plugin.getClass(), manager.classLoader), plugin.getContext());
            assembly.recordManualCleanup();
        }
        ((ModuleHost) assembly.host()).configureDetach(nameStillInUse, reportUnsaved);
        return assembly.detach(logName);
    }

    void recordModuleRegistryCleanup(UltiToolsPlugin plugin, BooleanSupplier nameStillInUse, RegistrationLedger ledger) {
        Supplier<UltiTools> frameworkLookup = frameworkSupplier;
        Supplier<TabCompletionManager> completersLookup = completersSupplier;
        ledger.pushForDetach("unregister panel responders", () -> releasePanelResponders(plugin, nameStillInUse.getAsBoolean(), frameworkLookup));
        ledger.pushForDetach("unregister EventBus handlers", () -> releaseEventHandlers(plugin, nameStillInUse.getAsBoolean(), frameworkLookup));
        ledger.pushForDetach("unregister tab-completion completers", () -> releaseCompleters(plugin, nameStillInUse.getAsBoolean(), completersLookup));
    }

    static void recordCacheCleanup(PluginManager manager, SimpleContainer context, RegistrationLedger ledger) {
        if (manager.playerCacheManager != null && context != null) {
            RegistrationLedger beans = new RegistrationLedger();
            ledger.push("unregister player caches", () -> {
                for (Object bean : context.getSingletonValues()) {
                    beans.push("unregister player caches", () -> manager.playerCacheManager.unregisterBean(bean));
                }
                var summary = new IllegalStateException("Could not release manually registered caches");
                beans.unwind(summary);
                if (summary.getSuppressed().length != 0) {
                    throw summary;
                }
            });
        }
    }

    /**
     * Releases {@code plugin}'s tab-completion completers: those recorded against the instance,
     * then -- unless another copy of the module shares its name -- those recorded by name only
     * (#506).
     */
    private static void releaseCompleters(UltiToolsPlugin plugin, boolean nameStillInUse,
            Supplier<TabCompletionManager> completersLookup) {
        TabCompletionManager completions = completersLookup.get();
        completions.unregisterByOwnerInstance(plugin);
        if (!nameStillInUse) {
            completions.unregisterByOwner(plugin.getPluginName());
        }
    }

    /**
     * Releases {@code plugin}'s EventBus handlers, by instance and then, unless another copy of the
     * module shares its name, by name (#506).
     */
    private static void releaseEventHandlers(UltiToolsPlugin plugin, boolean nameStillInUse,
            Supplier<UltiTools> frameworkLookup) {
        EventBus eventBus = frameworkLookup.get().getEventBus();
        if (eventBus == null) {
            return;
        }
        eventBus.unregisterByOwnerInstance(plugin);
        if (!nameStillInUse) {
            eventBus.unregisterAll(plugin.getPluginName());
        }
    }

    /**
     * Releases {@code plugin}'s panel responders, by instance and then, unless another copy of the
     * module shares its name, by name (#506).
     */
    private static void releasePanelResponders(UltiToolsPlugin plugin, boolean nameStillInUse,
            Supplier<UltiTools> frameworkLookup) {
        PanelResponderRegistry panelResponderRegistry = frameworkLookup.get().getPanelResponderRegistry();
        if (panelResponderRegistry == null) {
            return;
        }
        panelResponderRegistry.unregisterByOwnerInstance(plugin);
        if (!nameStillInUse) {
            panelResponderRegistry.unregisterAll(plugin.getPluginName());
        }
    }

    /**
     * Removes the player-link handler {@code plugin} set, if it is the owner (plan 22-21). Null-safe while the
     * framework has no instance or no player-link API yet (an enable that failed before creating it).
     */
    void releasePlayerLinkHandler(UltiToolsPlugin plugin) {
        CloudPlayerLinks links = playerLinks();
        if (links != null) {
            links.removeHandler(plugin);
        }
    }

    void releasePlayerLinkHandler(ExternalPluginAdapter adapter) {
        CloudPlayerLinks links = playerLinks();
        if (links != null) {
            links.removeHandler(adapter.getJavaPlugin());
        }
    }

    private @Nullable CloudPlayerLinks playerLinks() {
        UltiTools framework = frameworkSupplier.get();
        return framework == null ? null : framework.getCloudPlayerLinks();
    }

    /**
     * Runs one {@link PluginManager#unregister(UltiToolsPlugin)} best-effort registry-cleanup step in
     * isolation: a throw from {@code step} is logged via {@link
     * #logPluginUnregistrationFailure(String, Throwable)}, not rethrown, so it can neither
     * skip nor mask any of {@code unregister}'s other steps (Codex review on #457, across
     * four rounds on the same method: listener cleanup surviving command-cleanup failure,
     * the context close surviving the unload hook throwing, mandatory cleanup surviving an
     * early registry failure, and finally every registry step surviving every other one).
     *
     * @param plugin          the plugin being unregistered, for the log message and step context
     * @param stepDescription a short, human-readable name for {@code step}, folded into the
     *                        WARNING log line if it throws
     * @param step            the cleanup action to attempt
     */
    void runUnregisterStep(UltiToolsPlugin plugin, String stepDescription, Runnable step) {
        try {
            step.run();
        } catch (Exception | Error e) {
            logPluginUnregistrationFailure(plugin.getPluginName() + " (" + stepDescription + ")", e);
        }
    }

    // An earlier unload hook can unregister another instance still in the iteration snapshot.
    static boolean isStillListed(PluginManager manager, UltiToolsPlugin plugin) {
        return manager.pluginList.stream().anyMatch(listed -> listed == plugin);
    }

    void close(PluginManager manager) {
        if (manager.uiManager != null) {
            closeStep("framework UI", manager.uiManager::beginShutdown);
        }
        for (HostAssembly assembly : ExternalPluginLifecycle.externalAssemblies(manager)) {
            ExternalPluginAdapter adapter = ((ExternalHost) assembly.host()).adapter();
            closeStep(adapter.getPluginName(), () -> {
                if (isConnected.test(adapter.getJavaPlugin())) {
                    disableExternal.accept(adapter.getJavaPlugin());
                } else {
                    manager.detachExternal(adapter, assembly);
                }
            });
        }
        logger.get().log(Level.INFO, "[UltiTools-API] Unregistering all plugins...");
        for (UltiToolsPlugin plugin : new ArrayList<>(manager.pluginList).reversed()) {
            if (!isStillListed(manager, plugin)) {
                continue;
            }
            closeStep(plugin.getPluginName(),
                    () -> detachModule(manager, plugin, manager.isNameInUseByAnotherLoadedCopy(plugin), true, plugin.getPluginName()));
        }
        synchronized (manager.errorReportOrigins) {
            manager.pluginList.clear();
            manager.errorReportOrigins.clear();
        }
        manager.pluginClassList.clear();
        if (manager.taskManager != null) {
            closeStep("framework tasks", manager.taskManager::cancelAllCore);
        }
    }

    private void closeStep(String name, Runnable cleanup) {
        try {
            cleanup.run();
        } catch (Throwable failure) {
            logPluginUnregistrationFailure(name, failure);
        }
    }

    /**
     * Register the {@code @Scheduled} methods of every framework-owned object.
     * <p>
     * Called from {@link PluginManager#init(ClassLoader)} once {@code taskManager} and the owner instances
     * exist. Cancellation is the mirror of this, in {@link PluginManager#close()}.
     *
     * @throws IllegalStateException if the instances offered do not match {@link
     *         PluginManager#FRAMEWORK_SCHEDULED_OWNER_TYPES}. This is reachable only by editing one of the two
     *         without the other, which the guard test already fails the build for; it is a
     *         belt-and-braces check on an invariant, and cannot be triggered by user
     *         configuration. Failing loudly here is deliberate -- degrading quietly to "some of
     *         the tasks got registered" is the exact behaviour this whole change exists to remove.
     * @since 6.3.0
     */
    static void registerFrameworkScheduledOwners(PluginManager manager) {
        List<Object> owners = frameworkScheduledOwners(manager);
        Set<Class<?>> offered = new LinkedHashSet<>();
        for (Object owner : owners) {
            offered.add(owner.getClass());
        }
        if (!offered.equals(PluginManager.FRAMEWORK_SCHEDULED_OWNER_TYPES)) {
            throw new IllegalStateException(
                    "Framework @Scheduled wiring is inconsistent: declared "
                            + PluginManager.FRAMEWORK_SCHEDULED_OWNER_TYPES + " but frameworkScheduledOwners() offered "
                            + offered + ". Update both together.");
        }
        for (Object owner : owners) {
            manager.taskManager.registerScheduledMethodsCore(owner);
        }
    }

    /**
     * The live instances corresponding to {@link PluginManager#FRAMEWORK_SCHEDULED_OWNER_TYPES}, in the same
     * order.
     *
     * @return the framework-owned objects to scan for {@code @Scheduled} methods
     * @since 6.3.0
     */
    private static List<Object> frameworkScheduledOwners(PluginManager manager) {
        return Collections.<Object>singletonList(manager.playerCacheManager);
    }

    /**
     * Register the listeners that clean up @PlayerCache maps and that load and drop player data.
     */
    void registerPlayerQuitListener(PluginManager manager) {
        plugins.get().registerEvents(new Listener() {
            @EventHandler
            public void onPlayerQuit(PlayerQuitEvent event) {
                try {
                    CommandRuntime.playerQuit(event.getPlayer());
                } finally {
                    // A failing command refusal must not let eviction run without a save.
                    if (manager.playerCacheManager != null) {
                        manager.playerCacheManager.saveOnQuit(event.getPlayer().getUniqueId());
                    }
                }
            }

            // Lower-priority quit listeners can still read the entries (#2108).
            @EventHandler(priority = EventPriority.MONITOR)
            public void onPlayerQuitEnd(PlayerQuitEvent event) {
                if (manager.playerCacheManager != null) {
                    manager.playerCacheManager.removeOnQuit(event.getPlayer().getUniqueId());
                }
            }
        }, plugins.get().getPlugin("UltiTools"));
        plugins.get().registerEvents(manager.playerData, plugins.get().getPlugin("UltiTools"));
        plugins.get().registerEvents(manager.playerToggles, plugins.get().getPlugin("UltiTools"));
        // Always: the module that took something may be gone. After the UI's own MONITOR quit listener.
        plugins.get().registerEvents(manager.playerHolds, plugins.get().getPlugin("UltiTools"));
    }

    /**
     * Register a Bukkit listener for PluginDisableEvent to auto-disconnect external plugins.
     *
     * @since 6.2.2
     */
    void registerPluginDisableListener() {
        Consumer<JavaPlugin> onDisable = disableExternal;
        plugins.get().registerEvents(new Listener() {
            @EventHandler
            public void onPluginDisable(PluginDisableEvent event) {
                if (event.getPlugin() instanceof JavaPlugin) {
                    onDisable.accept((JavaPlugin) event.getPlugin());
                }
            }
        }, plugins.get().getPlugin("UltiTools"));
    }
}
