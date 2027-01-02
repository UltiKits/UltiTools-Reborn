package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.StartProblems.why;

import java.io.File;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.UltiToolsException;
import com.ultikits.ultitools.utils.PluginYmlReader;

final class ModuleRegistration {
    private final Supplier<Logger> logger;
    private final Supplier<UltiTools> frameworkSupplier;
    private final Supplier<TabCompletionManager> completersSupplier;
    private final IntSupplier frameworkVersion;
    private final Supplier<ModuleDiscovery> discovery;
    private final Supplier<ModuleEntityDiscovery> entities;
    private final Supplier<ModuleLifecycle> lifecycle;

    ModuleRegistration(Supplier<Logger> logger, Supplier<UltiTools> frameworkSupplier,
            Supplier<TabCompletionManager> completersSupplier, IntSupplier frameworkVersion,
            Supplier<ModuleDiscovery> discovery, Supplier<ModuleEntityDiscovery> entities, Supplier<ModuleLifecycle> lifecycle) {
        this.logger = logger;
        this.frameworkSupplier = frameworkSupplier;
        this.completersSupplier = completersSupplier;
        this.frameworkVersion = frameworkVersion;
        this.discovery = discovery;
        this.entities = entities;
        this.lifecycle = lifecycle;
    }

    boolean register(PluginManager manager, Class<? extends UltiToolsPlugin> pluginClass) {
        return manager.startProblems.register(pluginClass, null, () -> registerDescribed(manager, pluginClass, manager.classLoader));
    }

    /** For a module whose classes come from a JAR outside the modules folder. */
    boolean register(PluginManager manager, Class<? extends UltiToolsPlugin> pluginClass, ClassLoader loader, File jar) {
        return manager.startProblems.register(pluginClass.getName() + " " + jar.getAbsolutePath(), pluginClass, null,
                () -> registerDescribed(manager, pluginClass, loader));
    }

    private boolean registerDescribed(PluginManager manager, Class<? extends UltiToolsPlugin> pluginClass, ClassLoader loader) {
        // #483: before construction only the class is known; a module's name is its plugin.yml
        // name: (the no-argument constructor refuses a module without one, D-16).
        PluginYmlReader.PluginYmlInfo pluginYml = PluginYmlReader.Startup.read(pluginClass);
        String name = pluginYml.getName();
        // #554: a module whose required plugin is not installed is refused before it is
        // initialized, constructed, extracted or scanned.
        if (discovery.get().refusesForUninstalledRequiredPlugin(pluginYml, pluginClass.getName(),
                () -> discovery.get().bootstrapRefusalHint(manager, ModuleEntityDiscovery.resolveOwnJarFile(pluginClass), true))) {
            return false;
        }
        pluginYml = moduleDescriptor(pluginClass, pluginYml);
        Integer declared = ModuleApiLevels.parse(pluginYml.getApiVersion());
        if (refusesApiLevel(pluginYml, declared)
                || (declared != null && !supportsApiLevel(declared, discovery.get().installedFrameworkApiVersion(),
                        () -> name != null ? name : pluginClass.getName()))) {
            return false;
        }
        Map.Entry<String, Class<? extends UltiToolsPlugin>> previous = beginRegistration(manager,
                name != null ? name : pluginClass.getSimpleName(), pluginClass);
        try {
            return registerClass(manager, pluginClass, pluginYml, loader);
        } finally {
            endRegistration(manager, previous);
        }
    }

    private boolean registerClass(PluginManager manager, Class<? extends UltiToolsPlugin> pluginClass,
            PluginYmlReader.PluginYmlInfo descriptor, ClassLoader loader) {
        try (var ignored = ConfigManager.beginModuleInitialization(pluginClass)) {
            UltiToolsPlugin plugin;
            try {
                plugin = manager.constructPlugin(pluginClass);
            } catch (Exception | Error failure) {
                logPluginInitializationFailure(pluginClass, pluginClass.getName(), failure);
                return false;
            }
            return manager.registerModule(plugin, pluginClass, loader, true, descriptor);
        }
    }

    boolean register(PluginManager manager, UltiToolsPlugin plugin) {
        Map.Entry<String, Class<? extends UltiToolsPlugin>> previous = beginRegistration(manager,
                plugin.getPluginName(), plugin.getClass());
        try {
            return manager.startProblems.register(plugin.getClass(), plugin, () -> registerInstance(manager, plugin));
        } finally {
            endRegistration(manager, previous);
        }
    }

    private boolean registerInstance(PluginManager manager, UltiToolsPlugin plugin) {
        // #554: the caller constructed this instance; nothing more of it runs -- no gate, no
        // container, no scan -- when a plugin it requires is not installed.
        var pluginYml = PluginYmlReader.read(plugin.getClass());
        var descriptor = moduleDescriptor(plugin.getClass(), pluginYml);
        Integer declared = ModuleApiLevels.parse(descriptor.getApiVersion());
        if (discovery.get().refusesForUninstalledRequiredPlugin(pluginYml, plugin.getPluginName())
                || refusesApiLevel(descriptor, declared)) {
            // The constructor already registered this instance's configuration entities; like
            // every other refusal of a constructed instance, release them (framework cleanup only,
            // no module code runs).
            releaseRejectedConfigs(manager, plugin);
            return false;
        }
        return manager.registerModule(plugin, plugin.getClass(), manager.classLoader, false, descriptor);
    }

    private static PluginYmlReader.PluginYmlInfo moduleDescriptor(Class<?> type, PluginYmlReader.PluginYmlInfo metadata) {
        // A connector can share a JAR with a JavaPlugin whose api-version belongs to Paper.
        String main = metadata.getMain();
        if (main != null && !main.equals(type.getName())) {
            try {
                if (JavaPlugin.class.isAssignableFrom(type.getClassLoader().loadClass(main))) {
                    return PluginYmlReader.PluginYmlInfo.EMPTY;
                }
            } catch (ClassNotFoundException | LinkageError ignored) {
                // An unresolved main is not evidence of a Paper plugin.
            }
        }
        return metadata;
    }

    private boolean refusesApiLevel(PluginYmlReader.PluginYmlInfo metadata, Integer declared) {
        // Descriptorless connectors supply their own minimum through the constructor.
        if (metadata == PluginYmlReader.PluginYmlInfo.EMPTY || ModuleApiLevels.isLoadable(declared)) {
            return false;
        }
        String raw = metadata.getApiVersion();
        String requirement = raw == null ? "has no api-version" : "requires api-version " + raw;
        logger.get().log(Level.SEVERE, why(new Diagnostic(declared == null
                ? ErrorCode.MODULE_API_LEVEL_INVALID : ErrorCode.MODULE_API_LEVEL_TOO_LOW,
                "Module '" + metadata.getName() + "' " + requirement + " in plugin.yml, but an integer of at least "
                        + ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL + " is required; refusing to load.")).render());
        return true;
    }

    /**
     * Logs a module's initialization failure (#554): when the failure is a class-not-found kind
     * ({@link NoClassDefFoundError} or {@link ClassNotFoundException} anywhere in the cause chain)
     * and at least one plugin the module lists under {@code depend:} is not installed or not
     * enabled, one WARNING names the module and those plugins, without the raw trace -- the
     * missing class belongs to the missing plugin and the trace says nothing more. In every other
     * case, including a class-not-found failure while every {@code depend:} plugin is present,
     * {@link #logPluginInitializationFailure(String, Throwable)} logs the existing message and
     * trace unchanged.
     * <p>
     * A plugin that is not installed at all is refused earlier, before construction, by {@link
     * ModuleDiscovery#refusesForUninstalledRequiredPlugin}; this late check still serves a required plugin that is
     * installed but not enabled, which the early check deliberately leaves alone.
     *
     * @param pluginClass the module's main class, whose own jar's {@code plugin.yml} is read
     * @param moduleName  the module refusing to load, however the caller identifies it
     * @param thrown      the throwable caught at the registration boundary
     */
    void logPluginInitializationFailure(Class<?> pluginClass, String moduleName, Throwable thrown) {
        if (isClassNotFoundKind(thrown)) {
            PluginYmlReader.PluginYmlInfo pluginYml = PluginYmlReader.Startup.read(pluginClass);
            List<String> missing = new ArrayList<>();
            for (String required : pluginYml.getDepend()) {
                if (entities.get().isPluginAbsentOrDisabled(required)) {
                    missing.add(required);
                }
            }
            if (!missing.isEmpty()) {
                discovery.get().logMissingRequiredPlugins(pluginYml.getName() != null ? pluginYml.getName() : moduleName, missing);
                return;
            }
        }
        logPluginInitializationFailure(moduleName, thrown);
    }

    /**
     * Whether {@code thrown}'s cause chain holds a {@link NoClassDefFoundError} or a {@link
     * ClassNotFoundException}. Bounded by identity-based cycle detection, like {@link
     * ModuleLifecycle#rootCauseMessage(Throwable)}.
     */
    static boolean isClassNotFoundKind(Throwable thrown) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = thrown; current != null && visited.add(current); current = Diagnostic.causeOf(current)) {
            if (current instanceof NoClassDefFoundError || current instanceof ClassNotFoundException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Records the module being registered on this thread (#483) and returns the record it replaces
     * (a registration started from inside another module's registration), for {@link
     * #endRegistration} to restore.
     */
    private static Map.Entry<String, Class<? extends UltiToolsPlugin>> beginRegistration(PluginManager manager, String name,
            Class<? extends UltiToolsPlugin> pluginClass) {
        Map.Entry<String, Class<? extends UltiToolsPlugin>> previous = manager.moduleBeingRegistered.get();
        manager.moduleBeingRegistered.set(new AbstractMap.SimpleImmutableEntry<>(name, pluginClass));
        return previous;
    }

    /** Restores the record {@link #beginRegistration} replaced, or clears it; runs in a {@code finally}. */
    private static void endRegistration(PluginManager manager, Map.Entry<String, Class<? extends UltiToolsPlugin>> previous) {
        if (previous == null) {
            manager.moduleBeingRegistered.remove();
        } else {
            manager.moduleBeingRegistered.set(previous);
        }
    }

    static UltiToolsPlugin findRegistrationOwner(PluginManager manager, String moduleName) {
        if (moduleName == null) {
            return null;
        }
        for (UltiToolsPlugin listed : manager.pluginList) {
            if (moduleName.equals(listed.getPluginName())) {
                return listed;
            }
        }
        return null;
    }

    /**
     * Logs one refusal WARNING for a module that failed to initialize, surfacing the innermost
     * {@link UltiToolsException}'s message (module/file/field/value/constraint, per e.g.
     * {@code ConfigurationException.validationFailed(...)}) instead of an outer wrapper's
     * generic text. Module registration refusal-log sites route
     * through here so the message shape has exactly one place it is built.
     * <p>
     * Package-private, not private: {@code PluginManagerTest} lives in this same package and
     * drives this method directly with a real multi-level chain, without reflection or
     * {@code setAccessible(true)}. This is a test-seam choice, not an API widening - it is not
     * {@code public}, so it never enters the published surface.
     *
     * @param moduleName the module refusing to load, however the caller identifies it
     * @param thrown     the throwable caught at the registration boundary
     */
    void logPluginInitializationFailure(String moduleName, Throwable thrown) {
        why(Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED, "Cannot initialize plugin for " + moduleName, thrown), thrown)
                .log(logger.get(), Level.WARNING, thrown);
    }

    /**
     * Compatibility gates that must run before the module's bean graph is built.
     * <p>
     * These two gates originally ran after {@code initializePlugin}, i.e. after the container's
     * {@code refresh()} -- the whole bean graph plus {@code @PostConstruct} -- had already
     * completed. The consequence of that inversion landed exactly on the one scenario where it
     * mattered: a module compiled against a newer API, precisely the kind of module whose beans
     * reference nonexistent methods, would die inside {@code refresh()} first and get reported by
     * the generic catch block as a plain initialization failure -- so the friendly "UltiTools
     * version too old" message never got the chance to be said. See issue #184.
     * <p>
     * The API level, version and main class (or its implementation class fallback) are all
     * available once the instance is constructed and need no container.
     *
     * @param plugin freshly constructed plugin instance, context not yet attached
     * @return true if the module may proceed to context construction
     */
    boolean passesCompatibilityGates(PluginManager manager, UltiToolsPlugin plugin, Integer declared) {
        return passesVersionCheck(manager, plugin) && isUltiToolsVersionCompatible(declared, plugin);
    }

    // A missing descriptor main is exposed as "unknown", and a connector can supply null.
    // Neither denotes a shared module. Keep the public metadata intact for callers.
    static String registrationMainClass(UltiToolsPlugin plugin) {
        String main = plugin.getMainClass();
        return main == null || "unknown".equals(main) ? plugin.getClass().getName() : main;
    }

    /**
     * A replacement must supersede every loaded copy of the same main class. Use the same
     * strict comparison as handover and unload, including when either version is missing.
     * <p>
     * Unloading the old version this load supersedes is a separate concern, see {@link
     * #unregisterSupersededVersions}. The two are split apart because the determination must
     * happen ahead of bean construction, while the unload cannot -- unloading early would turn
     * "the new version failed to initialize" into "the server is left with neither version".
     */
    private boolean passesVersionCheck(PluginManager manager, UltiToolsPlugin plugin) {
        String main = registrationMainClass(plugin);
        for (UltiToolsPlugin existing : manager.pluginList) {
            if (!main.equals(registrationMainClass(existing)) || plugin.isNewerVersionThan(existing)) {
                continue;
            }
            String prefix = "Cannot load module '" + plugin.getPluginName() + "' (version " + plugin.getVersion() + "): ";
            String registered = main + " is already registered (version " + existing.getVersion() + ").";
            String reason;
            if (plugin.getVersion() == null || existing.getVersion() == null) {
                reason = "a missing version prevents comparison. ";
            } else if (existing.isNewerVersionThan(plugin)) {
                reason = "a newer copy of ";
            } else {
                reason = "the same version of ";
            }
            logger.get().log(Level.WARNING, why(new Diagnostic(ErrorCode.MODULE_DUPLICATE_COPY,
                    prefix + reason + registered)).renderWithFix(
                    "The replacement version must be strictly higher than the registered version."));
            return false;
        }
        return true;
    }

    /**
     * Unloads the old version this load supersedes, through the full {@link
     * PluginManager#unregister(UltiToolsPlugin)} path (#506): its tasks are cancelled, its container closed, its
     * registrations released and it is delisted. When the incoming copy shares its name, it has
     * already registered under it, so only the registrations recorded against the old instance are
     * released and name-only ones stay with the incoming copy; a successor under a different name
     * leaves the old name unused, and its name-only registrations are released too.
     * <p>
     * Each old copy's unload is isolated (#528): a failure thrown by its unload hook is logged
     * against that copy's name and version and does not abort the incoming registration. The
     * isolation is {@link PluginManager#close()}'s: every {@code Exception} or {@code Error} counts. Rethrowing an
     * {@code Error} here would blame the incoming version and leave neither copy listed.
     * <p>
     * <b>May only be called after the new module's {@code registerSelf()} returns true</b> -- not
     * "after the container is built". The two are one step apart: the container being built only
     * means the bean graph could be constructed, the module is not yet active; and when {@code
     * registerSelf()} returns false or throws, the caller closes the new container. If the old
     * version had already been unloaded before that point, the module would be left with neither
     * version -- while it was originally running fine.
     * <p>
     * Registrations (#562): every registration recorded against an old copy -- panel responders,
     * EventBus handlers, tab completers, recipes -- was already released before the new copy's container
     * refresh, by {@link #releaseSupersededRegistrations(PluginManager, UltiToolsPlugin)}, so the new copy could
     * claim the types and keys the old copy held. If loading fails before the new copy's
     * {@code registerSelf()} returns {@code true}, the framework releases the new copy's entries
     * and restores the old copies' entries. Once the hook returns {@code true}, the framework
     * discards the restore actions and unloads the old copies here. A later resource, command or
     * listener registration failure can leave both versions unloaded. No two copies hold the same
     * key, and a copy never keeps a registration recorded against another copy: every release and
     * restore matches the recorded instance, not the shared name. Which copy a registration is
     * recorded against is decided when it is made: a registration made by name outside every load
     * scope -- in the new copy's constructor, for example -- is recorded against the copy listed
     * under that name at the time, which during a replacement is the old copy (see {@link
     * PluginManager#findRegistrationOwner(String)}).
     */
    void unregisterSupersededVersions(PluginManager manager, UltiToolsPlugin plugin) {
        var incoming = new ArrayList<>(manager.incomingModules.orElse(List.of()));
        incoming.add(plugin);
        ScopedValue.where(manager.incomingModules, incoming).run(() -> unloadOlderCopies(manager, plugin));
    }

    private void unloadOlderCopies(PluginManager manager, UltiToolsPlugin plugin) {
        String main = registrationMainClass(plugin);
        for (UltiToolsPlugin existing : manager.pluginList) {
            if (!main.equals(registrationMainClass(existing))) {
                continue;
            }
            if (plugin.isNewerVersionThan(existing) && ModuleLifecycle.isStillListed(manager, existing)) {
                ConfigManager configs = frameworkSupplier.get().getConfigManager();
                List<String> dropped = configs == null ? Collections.emptyList() : configs.unsavedPaths(existing);
                if (!dropped.isEmpty()) {
                    logger.get().log(Level.WARNING, new Diagnostic(ErrorCode.CONFIG_UNSAVED_CHANGES_DROPPED,
                            "Superseded module " + existing.getPluginName()
                                    + " configuration changes dropped (incoming copy already read its files): "
                                    + String.join(", ", dropped)).render());
                }
                boolean nameStillInUse = manager.isNameInUseByAnotherLoadedCopy(existing);
                String incomingVersion = plugin.getVersion();
                String logName = String.format("%s version %s, superseded by version %s",
                        existing.getPluginName(), existing.getVersion(), incomingVersion);
                Throwable failure;
                try {
                    failure = ModuleLifecycle.detachModule(manager, existing, nameStillInUse, false, logName);
                } catch (Exception | Error unexpectedFailure) {
                    // #528: recorded steps report their own failures; isolate exceptions outside
                    // those steps too, such as retrieving the container for an untracked copy.
                    lifecycle.get().logPluginUnregistrationFailure(logName, unexpectedFailure);
                    failure = unexpectedFailure;
                }
                if (failure != null) {
                    logger.get().log(Level.INFO, String.format("[UltiTools-API] Version %s of %s continues to load.",
                            incomingVersion, plugin.getPluginName()));
                }
            }
        }
    }

    /**
     * The loaded copies {@code plugin} supersedes: same main class, older version. The same
     * determination {@link #unregisterSupersededVersions(PluginManager, UltiToolsPlugin)} unloads by.
     */
    private static List<UltiToolsPlugin> copiesSupersededBy(PluginManager manager, UltiToolsPlugin plugin) {
        List<UltiToolsPlugin> superseded = new ArrayList<>();
        String main = registrationMainClass(plugin);
        for (UltiToolsPlugin existing : manager.pluginList) {
            if (main.equals(registrationMainClass(existing)) && plugin.isNewerVersionThan(existing)) {
                superseded.add(existing);
            }
        }
        return superseded;
    }

    /**
     * Releases every registration recorded against each copy {@code incoming} supersedes -- panel
     * responders, EventBus handlers, tab completers, recipes -- before {@code incoming}'s container refresh
     * and {@code registerSelf()} (#562). Called only after the compatibility gates accepted {@code
     * incoming}. From here until {@code incoming} activates or fails, the superseded copies hold no
     * entries in these registries, so {@code incoming} can claim the panel message types, completer keys and recipe keys
     * they held, and nothing it publishes while it loads reaches their code. Each registry hands back the
     * action that restores what it released; they are kept until {@link
     * #discardSupersededRegistrations(PluginManager, UltiToolsPlugin)} or {@link
     * #restoreSupersededRegistrations(PluginManager, UltiToolsPlugin)}. Registrations filed under a module name only
     * are not touched: they belong to whichever copy is listed under that name.
     * <p>
     * Commands are the exception to "hold no entries": only their labels are freed (#1961). The superseded copy's
     * commands keep answering until it is unloaded, so there is no moment at which neither copy has them.
     */
    void releaseSupersededRegistrations(PluginManager manager, UltiToolsPlugin incoming) {
        List<UltiToolsPlugin> superseded = copiesSupersededBy(manager, incoming);
        if (superseded.isEmpty()) {
            return;
        }
        List<Runnable> restores = new ArrayList<>();
        manager.supersedeHandovers.put(incoming, restores);
        UltiTools framework = frameworkSupplier.get();
        EventBus eventBus = framework == null ? null : framework.getEventBus();
        PanelResponderRegistry panelResponders = framework == null ? null : framework.getPanelResponderRegistry();
        CommandManager commands = framework == null ? null : framework.getCommandManager();
        for (UltiToolsPlugin existing : superseded) {
            if (commands != null) {
                restores.add(commands.releaseForSupersede(existing));
            }
            restores.add(completersSupplier.get().releaseForSupersede(existing));
            if (eventBus != null) {
                restores.add(eventBus.releaseForSupersede(existing));
            }
            if (panelResponders != null) {
                restores.add(panelResponders.releaseForSupersede(existing));
            }
            if (manager.recipeManager != null) {
                restores.add(manager.recipeManager.releaseForSupersede(existing));
            }
        }
    }

    /**
     * {@code incoming} activated: the registrations released from the copies it supersedes stay
     * released, and those copies are unloaded next (#562).
     */
    static void discardSupersededRegistrations(PluginManager manager, UltiToolsPlugin incoming) {
        manager.supersedeHandovers.remove(incoming);
    }

    /** Restores the registrations relinquished by still-loaded copies before a failed handover. */
    void restoreSupersededRegistrations(PluginManager manager, UltiToolsPlugin incoming) {
        List<Runnable> restores = manager.supersedeHandovers.remove(incoming);
        if (restores == null) {
            return;
        }
        for (Runnable restore : restores) {
            lifecycle.get().runUnregisterStep(incoming, "give a superseded copy its registrations back", restore);
        }
    }

    boolean isUltiToolsVersionCompatible(Integer declared, UltiToolsPlugin plugin) {
        int requiredLevel = plugin.getMinUltiToolsVersion();
        // The instance getter alone can lose a quoted integer from plugin.yml.
        if (declared != null) {
            requiredLevel = Math.max(requiredLevel, declared);
        }
        return supportsApiLevel(requiredLevel, frameworkVersion.getAsInt(), plugin::getPluginName);
    }

    boolean supportsApiLevel(int requiredLevel, Integer runningLevel, Supplier<String> name) {
        // An unreadable level defers to the original mandatory check on the instance.
        if (runningLevel != null && ModuleDiscovery.requiresNewerFramework(requiredLevel, runningLevel)) {
            logger.get().log(Level.WARNING, why(new Diagnostic(ErrorCode.MODULE_API_LEVEL_TOO_HIGH,
                    "Module '" + name.get() + "' requires api-version " + requiredLevel
                            + " in plugin.yml, but the running UltiTools-API level is " + runningLevel
                            + "; refusing to load.")).render());
            return false;
        }
        return true;
    }

    boolean logModuleRefusal(UltiToolsPlugin plugin, boolean active) {
        if (!active) {
            logger.get().log(Level.WARNING, why(new Diagnostic(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Module '" + plugin.getPluginName() + "' (version " + plugin.getVersion()
                            + ") did not load because registerSelf() returned false.")).render());
        }
        return active;
    }

    void logModuleRegistrationFailure(UltiToolsPlugin plugin, Throwable failure) {
        why(Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED,
                "Module '" + plugin.getPluginName() + "' failed during registration", failure), failure)
                .log(logger.get(), Level.WARNING, failure);
        logger.get().log(Level.WARNING, "Module '" + plugin.getPluginName()
                + "' was not loaded; see the preceding registration diagnostic.");
    }

    void logSuppressedCleanup(Throwable failure) {
        for (Throwable cleanup : failure.getSuppressed()) {
            logger.get().log(Level.WARNING, cleanup, () -> "A failed registration could not be fully rolled back.");
        }
    }

    static void listModule(PluginManager manager, UltiToolsPlugin plugin) {
        synchronized (manager.errorReportOrigins) {
            manager.pluginList.add(plugin);
            manager.errorReportOrigins.clear();
        }
    }

    void releaseRejectedConfigs(PluginManager manager, UltiToolsPlugin plugin) {
        // A caller can pass the live instance itself. Its configuration still belongs to it.
        if (!ModuleLifecycle.isStillListed(manager, plugin)) {
            releaseConfigEntities(plugin);
        }
    }

    void releaseConfigEntities(UltiToolsPlugin plugin) {
        ConfigManager configs = frameworkSupplier.get().getConfigManager();
        if (configs != null) { configs.unregisterAll(plugin); }
    }

    static IllegalStateException moduleAssemblyFailure(Class<?> type, Throwable failure) {
        return new IllegalStateException(
                Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED,
                        "Failed to initialize plugin " + type.getName(), failure).render(), failure);
    }
}
