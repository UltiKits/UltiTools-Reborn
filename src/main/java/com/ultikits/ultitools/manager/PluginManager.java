package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;
import static com.ultikits.ultitools.manager.ModuleRegistration.moduleAssemblyFailure;
import static com.ultikits.ultitools.manager.StartProblems.why;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.ModuleTexts;
import com.ultikits.ultitools.text.internal.TextEngine;

import java.io.File;
import java.io.IOException;
import java.lang.invoke.MethodHandles.Lookup;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.stream.Stream;

import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.bootstrap.BootstrapResult;
import com.ultikits.ultitools.compat.FileChecks;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.context.InvalidTestBeanReplacement;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.utils.ClassLoaderUtils;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.ModuleIds;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.SecurityPolicy;
import com.ultikits.ultitools.ui.UiService;

import lombok.Getter;
import lombok.SneakyThrows;

/**
 * UltiTools plugin manager.
 */
public class PluginManager {
    /**
     * The loaded modules, in load order. Only this manager changes it: a module is listed by
     * {@link #listModule(UltiToolsPlugin)} and delisted by {@link #unregister(UltiToolsPlugin)}.
     * <p>
     * A {@link CopyOnWriteArrayList} because it is read from other threads (the asynchronous
     * {@code /upm list}, the economy facade's module attribution) while the main thread loads and
     * unloads modules. Every mutation replaces the backing array under the list's own lock, and
     * both {@link #getPluginList()}'s snapshot and every loop over this field read one whole array,
     * so a reader never sees a half-applied change and a loop that unloads modules while it
     * iterates cannot fail (#507).
     */
    final List<UltiToolsPlugin> pluginList = new CopyOnWriteArrayList<>();

    // Unload hooks can unregister another copy before the incoming module is listed.
    final ScopedValue<List<UltiToolsPlugin>> incomingModules = ScopedValue.newInstance();

    /** Weak class keys and string-only values for the current loaded-module set, including misses. */
    final Map<Class<?>, ErrorReportOrigin> errorReportOrigins = new WeakHashMap<>();

    final List<Class<? extends UltiToolsPlugin>> pluginClassList = new ArrayList<>();

    /**
     * Module JARs the last discovery tried and could not turn into a module class (18-41): refused
     * while its declared main class was read -- no {@code main:}, not an {@code UltiToolsPlugin}, a
     * main class from another JAR, a linkage failure, a failed JAR validation. A second copy of a
     * module whose classes load from another JAR is not one of them; the duplicate-copies warning
     * reports it.
     */
    int discoveryRefusals;

    /** Copies skipped by discovery because their module's classes load from another JAR. */
    int duplicateCopiesSkipped;

    final StartProblems startProblems = new StartProblems();

    ReferenceCheck referenceCheck = new ReferenceCheck(this);

    private final PluginsFolderModules pluginsFolderModules = new PluginsFolderModules(this);

    /**
     * What the start-up scan read: per declared main class, every JAR in the modules folder that
     * declares it, and the JAR its class was loaded from (#516). {@code /upm uninstall} reads it to
     * find every file of a loaded module.
     */
    @Getter
    final ModuleJarIndex moduleJarIndex = new ModuleJarIndex();

    /**
     * The module being registered on each thread, name and main class (#483); see {@link
     * #getModuleBeingRegistered()}. A {@link ThreadLocal} so it can never be read by, or leak
     * into, another thread.
     */
    final ThreadLocal<Map.Entry<String, Class<? extends UltiToolsPlugin>>> moduleBeingRegistered =
            new ThreadLocal<>();

    /**
     * Incoming copy -&gt; the actions that give the copies it supersedes back their registrations
     * (#562). Filled by {@link #releaseSupersededRegistrations(UltiToolsPlugin)} before the incoming
     * copy's container refresh, emptied by {@link #discardSupersededRegistrations(UltiToolsPlugin)}
     * when it activates or by {@link #restoreSupersededRegistrations(UltiToolsPlugin)} when it fails.
     * Keyed by identity: two copies of one module may be equal to nothing but themselves.
     */
    final Map<UltiToolsPlugin, List<Runnable>> supersedeHandovers =
            Collections.synchronizedMap(new IdentityHashMap<>());
    final ModuleJarAdmission moduleJarAdmission;
    /** Present only on the manager created from an in-process bootstrap handover. */
    final @Nullable BootstrapResult testBoot;
    ClassLoader classLoader;
    @Getter
    TaskManager taskManager;
    UiManager uiManager;
    RecipeManager recipeManager;
    final OwedItemManager owedItems = new OwedItemManager();
    final PlayerDataManager playerData = new PlayerDataManager();
    final PlayerHoldManager playerHolds = new PlayerHoldManager(this);
    final PlayerToggleManager playerToggles = new PlayerToggleManager(playerData);
    private final PlayerSettingsCommand playerSettings = new PlayerSettingsCommand(playerToggles,
            new PlayerSettingsPage(playerToggles, this::frameworkUi));
    @Getter
    PlayerCacheManager playerCacheManager;

    /**
     * Entity class -&gt; owning plugin name and its number of reserved scopes. Same-name
     * module versions can overlap during replacement; the last scope releases the class key.
     * {@link DataScope#refusalFor(Class)} uses the name to identify the owner of a conflicting claim.
     */
    final Map<Class<?>, EntityClaim> entityOwnership = new ConcurrentHashMap<>();

    /**
     * External plugin data folder (canonical path) -&gt; its {@link DataScope} claims, oldest first.
     * The latest claim answers {@link #findScopeForDataFolder}; all claims must have the same name.
     * (Before 6.4.0 it also let the removed {@code DataStore.getOperator(File, Class)} overload
     * resolve its caller back to a scope, D-18.)
     */
    final Map<String, List<DataScope>> externalScopesByFolder = new ConcurrentHashMap<>();

    final ScopedValue<Set<UltiToolsPlugin>> unloadingModules = ScopedValue.newInstance();

    final Map<UltiToolsPlugin, HostAssembly> attachedModules =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /** An empty value marks a used adapter without an attached assembly or a strong reference to the plugin. */
    final Map<ExternalPluginAdapter, Optional<HostAssembly>> externalHosts =
            Collections.synchronizedMap(new MapMaker().weakKeys().makeMap());

    // String-only snapshot, invalidated under the externalHosts lock on attach or detach.
    Map<String, String> externalScanPackages;

    /**
     * The framework-owned types whose {@link com.ultikits.ultitools.annotations.Scheduled} methods
     * this manager registers.
     * <p>
     * <b>This set is the wiring, not a description of it.</b>
     * {@code ModuleLifecycle.registerFrameworkScheduledOwners} registers exactly the instances whose types appear here
     * and fails fast if the two disagree, and {@code FrameworkScheduledWiringTest} fails the build
     * if a framework class carries {@code @Scheduled} without appearing here. Adding a type to
     * this set and wiring its task are therefore the same act -- which is the point.
     * <p>
     * The defect this prevents (#384): {@code TaskManager}'s two original entry points both
     * iterate a {@code SimpleContainer}'s beans, so an object the framework constructs directly
     * was reached by neither. {@code PlayerCacheManager.sweepExpiredEntries()} carried a
     * {@code @Scheduled(period = 5 minutes)} annotation, and its javadoc explained at length why a
     * clock-driven sweep was chosen over a hand-rolled {@code BukkitRunnable} -- and it never ran
     * once. Nothing reported an error, because nothing had looked.
     *
     * @since 6.3.0
     */
    static final Set<Class<?>> FRAMEWORK_SCHEDULED_OWNER_TYPES = Collections.unmodifiableSet(
            new LinkedHashSet<>(Collections.<Class<?>>singletonList(PlayerCacheManager.class)));

    record EntityClaim(String pluginName, int scopes) {}

    /** The service that shows the framework's own pages. */
    @ApiStatus.Internal
    public UiService frameworkUi() {
        return uiManager.serviceFor(playerToggles, "UltiTools");
    }

    /**
     * Whether an unmodified reload summary's indexed line is a per-host detail already logged
     * by that host. Internal command-output metadata, not a module API. Unknown lists keep all
     * their replies; localized message text is never parsed to decide whether to suppress output.
     *
     * @param summary the list returned by {@link #reloadAllAndReport()}
     * @param index the line being sent
     * @return whether this line is already logged as a host's partial-reload summary
     */
    @ApiStatus.Internal
    public static boolean isLoggedPartialReloadLine(List<String> summary, int index) {
        return ModuleReload.isLoggedPartialReloadLine(summary, index);
    }

    /**
     * The lines {@code /ul reload} replies to the native console: the headlines of an unmodified
     * reload summary, without each host's partial details already logged there (#665).
     * For each host group with omitted details, only the last headline introducing those details
     * drops its trailing colon (#824). Unknown lists carry no metadata and are returned unchanged.
     * Internal command-output metadata, not a module API.
     *
     * @param summary the list returned by {@link #reloadAllAndReport()}
     * @return the lines to send to the native console
     * @since 6.4.0
     */
    @ApiStatus.Internal
    public static List<String> nativeConsoleReloadReply(List<String> summary) {
        return ModuleReload.nativeConsoleReloadReply(summary);
    }

    void rememberAssembly(HostAssembly assembly) {
        ExternalPluginLifecycle.rememberAssembly(this, assembly);
    }

    @FunctionalInterface
    interface ModuleMessages {
        String render(MessageKey key, Arg... args);
    }

    static ModuleDiscovery moduleDiscovery() {
        return new ModuleDiscovery(Bukkit::getLogger, Bukkit::getPluginManager,
                UltiTools::getPluginVersion, Boolean::getBoolean, FrameworkMessages::plain);
    }

    static ModuleEntityDiscovery moduleEntityDiscovery() {
        return new ModuleEntityDiscovery(Bukkit::getLogger, Bukkit::getPluginManager,
                ModuleScanDiagnostics::recordSkippedClass, ModuleScanDiagnostics::emitSummary);
    }

    static ModuleLifecycle moduleLifecycle() {
        return new ModuleLifecycle(Bukkit::getLogger, Bukkit::getPluginManager, UltiTools::getInstance,
                TabCompletionManager::getInstance, UltiToolsAPI::isConnected, UltiToolsAPI::onPluginDisable);
    }

    static ModuleRegistration moduleRegistration() {
        return new ModuleRegistration(Bukkit::getLogger, UltiTools::getInstance, TabCompletionManager::getInstance,
                UltiTools::getPluginVersion, PluginManager::moduleDiscovery, PluginManager::moduleEntityDiscovery,
                PluginManager::moduleLifecycle);
    }

    private static ModuleReload moduleReload() {
        return new ModuleReload(Bukkit::getLogger, UltiToolsAPI::reload, FrameworkMessages::plain);
    }

    static HostConfigBindings hostConfigBindings() {
        return new HostConfigBindings(() -> Bukkit.getServer() != null && !Bukkit.isPrimaryThread(),
                () -> Thread.currentThread().getName(), Bukkit::getLogger, FrameworkMessages::plain, ConfigBindings::reloadReason);
    }

    private static PluginHostWiring pluginHostWiring() {
        return new PluginHostWiring(() -> UltiTools.getInstance().getDataStore(), Bukkit::getLogger);
    }

    private static ExternalPluginLifecycle externalPluginLifecycle() {
        return new ExternalPluginLifecycle(() -> UltiTools.getInstance().getDependenceManagers().getContext(),
                UltiToolsAPI::isConnected, PluginManager::moduleLifecycle);
    }

    /** Creates a standalone manager with its own admission snapshot. */
    public PluginManager() {
        this(new ModuleJarAdmission());
    }

    /**
     * Uses the admission snapshot that built this start's module class path.
     *
     * @param moduleJarAdmission metadata and decisions from class-path collection
     */
    @ApiStatus.Internal
    public PluginManager(ModuleJarAdmission moduleJarAdmission) {
        this(moduleJarAdmission, null);
    }

    /** Only the in-process manager carries a test handover; on Paper it is absent. */
    private PluginManager(ModuleJarAdmission moduleJarAdmission, @Nullable BootstrapResult testBoot) {
        this.moduleJarAdmission = moduleJarAdmission;
        this.testBoot = testBoot;
    }

    /**
     * Creates a manager capable of consuming the in-process replacement snapshot. Paper uses the
     * admission-only constructor, and a Paper handover cannot create a test manager.
     *
     * @param testBoot the handover from in-process bootstrap
     * @return the module manager for that boot
     */
    @ApiStatus.Internal
    public static PluginManager forTestBoot(BootstrapResult testBoot) {
        if (!testBoot.isTestBoot()) {
            throw new IllegalArgumentException("Module bean replacements require an in-process test boot");
        }
        return new PluginManager(testBoot.admission(), testBoot);
    }

    /**
     * Returns the modules currently loaded, in load order, as an unmodifiable snapshot.
     * <p>
     * The returned list is a copy taken at the moment of the call. It does not change when a
     * module is loaded or unloaded afterwards, and every attempt to add, remove or clear throws
     * {@link UnsupportedOperationException}. Only this manager changes which modules are loaded:
     * {@code register(...)} lists a module and {@link #unregister(UltiToolsPlugin)} delists it.
     * <p>
     * Since 6.3.0 (#507). Before, this returned the manager's live internal {@code ArrayList}, so
     * callers delisted unloaded modules by removing from it, and a reader on another thread could
     * fail with a {@link java.util.ConcurrentModificationException} or see a trailing {@code null}
     * while the main thread unloaded a module. The signature and return type are unchanged.
     *
     * @return an unmodifiable snapshot of the loaded modules
     */
    public List<UltiToolsPlugin> getPluginList() {
        return Collections.unmodifiableList(new ArrayList<>(pluginList));
    }

    /**
     * The modules and external plugins that did not start since the server started, in the order they failed.
     * One that starts later is no longer in the list. Read only, and safe from any thread.
     *
     * @return an immutable snapshot
     * @since 7.13.0
     */
    @ApiStatus.Internal
    public List<StartProblem> getStartProblems() {
        return startProblems.list();
    }

    /**
     * Records a connection that failed before {@link #registerExternal(ExternalPluginAdapter)} could be called.
     *
     * @param plugin  the external plugin
     * @param failure what {@code UltiToolsAPI.connect} throws
     * @since 7.13.0
     */
    @ApiStatus.Internal
    public void connectionFailed(JavaPlugin plugin, Throwable failure) {
        startProblems.connectionFailed(plugin, failure);
    }

    /**
     * Initialize plugin manager. Please do not call this method manually.
     *
     * @throws IOException IO exception
     */
    public void init(ClassLoader classLoader) throws IOException {
        this.classLoader = classLoader;
        this.taskManager = new TaskManager(UltiTools.getInstance());
        DependenceManagers dependencies = UltiTools.getInstance().getDependenceManagers();
        if (dependencies != null) { this.uiManager = dependencies.getUiManager(); }
        this.recipeManager = new RecipeManager();
        Bukkit.getPluginManager().registerEvents(recipeManager, UltiTools.getInstance());
        this.playerCacheManager = new PlayerCacheManager();
        ModuleLifecycle.registerFrameworkScheduledOwners(this);
        moduleLifecycle().registerPlayerQuitListener(this);
        moduleLifecycle().registerPluginDisableListener();
        // #517: the same folder the module class loader was built over, from the one method that
        // computes it -- not the JVM's working directory, which a launcher may set anywhere.
        File pluginFolder = com.ultikits.ultitools.utils.ModuleFileTransactions.modulesFolder(
                UltiTools.getInstance().getDataFolder());
        if (!discoverModuleClasses(pluginFolder)) {
            return;
        }
        loadDiscoveredModules();
    }

    void loadDiscoveredModules() {
        moduleDiscovery().loadDiscoveredModules(this);
    }

    boolean discoverModuleClasses(File pluginFolder) {
        return moduleDiscovery().discoverModuleClasses(this, pluginFolder);
    }

    /**
     * Register plugin.
     *
     * @param pluginClass Plugin class
     * @return Register result
     */
    public boolean register(Class<? extends UltiToolsPlugin> pluginClass) {
        return moduleRegistration().register(this, pluginClass);
    }

    /**
     * @param plugin UltiTools plugin instance
     * @return Register result
     */
    public boolean register(UltiToolsPlugin plugin) {
        return moduleRegistration().register(this, plugin);
    }

    /**
     * Starts the module in a JAR that the server loaded from {@code plugins/}. Called by {@code ModulePlugin}.
     *
     * @param plugin the plugin the server loaded
     * @param jar    its file
     * @return whether the module runs; the reason is logged and listed when it does not
     * @since 7.19.0
     */
    @ApiStatus.Internal
    public boolean startFromPluginsFolder(JavaPlugin plugin, File jar) { return pluginsFolderModules.start(plugin, jar); }

    /**
     * Ends the module {@link #startFromPluginsFolder} started for this plugin, if it still runs.
     *
     * @param plugin the plugin being disabled
     * @since 7.19.0
     */
    @ApiStatus.Internal
    public void stopFromPluginsFolder(JavaPlugin plugin) { pluginsFolderModules.stop(plugin); }

    /**
     * Which file in {@code plugins/} a module runs from.
     *
     * @param module a loaded module
     * @return the JAR, or {@code null} for a module from the modules folder
     * @since 7.19.0
     */
    @ApiStatus.Internal
    public @Nullable File pluginsFolderJar(UltiToolsPlugin module) { return pluginsFolderModules.jarOf(module); }

    /**
     * Which file in {@code plugins/} holds a module, whether or not it started.
     *
     * @param identifier the module's identifier
     * @param name       the module's name
     * @return the JAR, or {@code null} if there is none
     * @since 7.19.0
     */
    @ApiStatus.Internal
    public @Nullable File pluginsFolderJar(String identifier, String name) { return PluginsFolderModules.find(identifier, name); }

    /**
     * The warning that a running module uses something this server or UltiTools does not have.
     *
     * @param module a loaded module
     * @return the warning in the log, or {@code null} if there is none
     * @since 7.19.0
     */
    @ApiStatus.Internal
    public @Nullable Text missingOnServer(UltiToolsPlugin module) { return referenceCheck.of(module); }

    final boolean registerModule(UltiToolsPlugin plugin, Class<? extends UltiToolsPlugin> type, ClassLoader loader,
            boolean constructedHere, PluginYmlReader.PluginYmlInfo descriptor) {
        var assembly = new HostAssembly(new ModuleHost(this, plugin, type, loader, descriptor.getPermissions()),
                new SimpleContainer());
        try {
            if (!moduleRegistration().passesCompatibilityGates(this, plugin,
                    ModuleApiLevels.parse(descriptor.getApiVersion()))) {
                moduleRegistration().releaseRejectedConfigs(this, plugin);
                return false;
            }
            boolean registered = moduleRegistration().logModuleRefusal(plugin, assembly.attach());
            if (registered && MergedAnnotationResolver.find(type, EnableAutoRegister.class) == null) {
                Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.PLUGIN_ERROR,
                        "Module '" + plugin.getPluginName() + "' main class " + type.getName()
                                + " has neither @UltiToolsModule nor @EnableAutoRegister. "
                                + "Commands, listeners, and @ConfigEntity classes are not registered automatically. "
                                + "Bean scanning still runs.")
                        .renderWithFix("To enable automatic registration, add @UltiToolsModule or @EnableAutoRegister "
                                + "to the main class. For manual registration, use @EnableAutoRegister(cmdExecutor = false, "
                                + "eventListener = false, config = false) to explicitly keep automatic registration disabled "
                                + "and silence this warning. Rebuild the module JAR and restart."));
            }
            return registered;
        } catch (InvalidTestBeanReplacement invalid) {
            throw invalid;
        } catch (Exception | Error failure) {
            if (assembly.isAssembled()) {
                moduleRegistration().logModuleRegistrationFailure(plugin, failure);
            } else if (constructedHere) {
                logPluginInitializationFailure(type, type.getName(),
                        failure instanceof Error ? failure : moduleAssemblyFailure(type, failure));
            } else {
                moduleRegistration().logPluginInitializationFailure(type, plugin.getPluginName(), failure);
            }
            moduleRegistration().logSuppressedCleanup(failure);
            return false;
        }
    }

    static void logPluginInitializationFailure(Class<?> pluginClass, String moduleName, Throwable thrown) {
        moduleRegistration().logPluginInitializationFailure(pluginClass, moduleName, thrown);
    }

    /**
     * The module being registered on the calling thread, as name and main class, or {@code null}
     * (#483). Set by both {@code register} entry points before the module is constructed or
     * assembled and cleared when the attempt ends, successful or not, so a module requesting the
     * economy from its constructor, a {@code @PostConstruct} method or {@code registerSelf()} --
     * before it is in {@code getPluginList()} -- can still be named. Per thread: another thread,
     * even one the module starts during registration, never sees it. Not part of the module-facing
     * API; public only because economy attribution lives in another package.
     *
     * @return the module being registered on this thread, or {@code null} when none is
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public Map.Entry<String, Class<? extends UltiToolsPlugin>> getModuleBeingRegistered() {
        return moduleBeingRegistered.get();
    }

    /**
     * The module copy a registration filed under {@code moduleName} only belongs to when it is made
     * outside every module's load scope -- for example from a module's scheduled task after it
     * loaded (#562 item 1): the copy listed as loaded under that name; when more than one copy is
     * listed under it, the first listed, the one loaded earliest. A copy the framework is still
     * loading is not listed yet; what it registers on the loading thread is attributed by its load
     * scope instead, which the registries consult first. So while a newer copy replaces an older
     * one, a registration made by name from any other thread belongs to the older copy and leaves
     * with it. Not part of the module-facing API; public only because the registries live in other
     * packages.
     *
     * @param moduleName the name the registration is filed under; {@code null} matches nothing
     * @return the listed copy, or {@code null} when no copy is listed under {@code moduleName}, in
     *         which case the registration stays filed under the name only, as before 6.3.0
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public UltiToolsPlugin findRegistrationOwner(String moduleName) {
        return ModuleRegistration.findRegistrationOwner(this, moduleName);
    }

    static void logPluginInitializationFailure(String moduleName, Throwable thrown) {
        moduleRegistration().logPluginInitializationFailure(moduleName, thrown);
    }

    static void logPluginUnregistrationFailure(String name, Throwable thrown) {
        moduleLifecycle().logPluginUnregistrationFailure(name, thrown);
    }

    static String rootCauseMessage(Throwable thrown) {
        return ModuleLifecycle.rootCauseMessage(thrown);
    }

    /**
     * Unloads a module: releases everything the framework registered for it, runs its unload hook
     * through {@link UltiToolsPlugin#unregisterSelf()}, closes its container and removes it from the
     * loaded modules.
     * <p>
     * The last two always run, in that order, even when the unload hook throws; the hook's failure
     * is then rethrown to the caller. Since 6.3.0 (#507) this method delists the module itself, by
     * identity, so no caller has to. After the container is closed and before the module is
     * delisted, the configuration layer releases the module's configuration entities through
     * {@link ConfigManager#unregisterAll(UltiToolsPlugin)} (#507); when the unload is part of
     * {@link #close()}, their never-saved changes are first named in one warning and dropped - nothing is
     * written at stop, unload or replacement as of 6.3.0.
     *
     * <p>
     * The three registries a module can file registrations in by name -- tab-completion
     * completers, EventBus handlers and panel responders -- are released by instance first: every
     * registration recorded against this module instance goes, whatever name it was filed under.
     * As of 6.3.0 that covers what the module registered while it loaded (its load scope, #506)
     * and what was registered by its name after it loaded, while it was the copy listed under that
     * name (#562 item 1, see {@link #findRegistrationOwner(String)}). Registrations filed under the
     * module's name only -- made while no copy was listed under it -- are then released by name,
     * unless another loaded copy of the module shares that name; they cannot be told apart from
     * that copy's, so they stay until the last copy of the name is unloaded (#506).
     *
     * @param plugin UltiTools plugin instance
     */
    @SneakyThrows
    public void unregister(UltiToolsPlugin plugin) {
        ModuleLifecycle.unregister(this, plugin);
    }

    /**
     * Whether a listed or incoming module other than {@code plugin} itself carries {@code plugin}'s name.
     *
     * @param plugin the module about to be unloaded
     * @return {@code true} if releasing by name would also release another loaded copy's registrations
     */
    final boolean isNameInUseByAnotherLoadedCopy(UltiToolsPlugin plugin) {
        String name = plugin.getPluginName();
        return name != null && Stream.concat(pluginList.stream(), incomingModules.orElse(List.of()).stream())
                .anyMatch(copy -> copy != plugin && name.equals(copy.getPluginName()));
    }

    void recordModuleRegistryCleanup(UltiToolsPlugin plugin, BooleanSupplier nameStillInUse, RegistrationLedger ledger) {
        moduleLifecycle().recordModuleRegistryCleanup(plugin, nameStillInUse, ledger);
    }

    void recordCacheCleanup(SimpleContainer context, RegistrationLedger ledger) {
        ModuleLifecycle.recordCacheCleanup(this, context, ledger);
    }

    static void releasePlayerLinkHandler(UltiToolsPlugin plugin) {
        moduleLifecycle().releasePlayerLinkHandler(plugin);
    }

    static void releasePlayerLinkHandler(ExternalPluginAdapter adapter) {
        moduleLifecycle().releasePlayerLinkHandler(adapter);
    }

    /**
     * Unregister all plugins, logging each host's teardown failure without skipping other hosts.
     */
    public void close() {
        runBulkUnload(() -> moduleLifecycle().close(this));
    }

    /** Prepares the page on which players change the toggles of all modules and external plugins. */
    @ApiStatus.Internal
    public void startPlayerSettings(LifecycleEventManager<Plugin> lifecycle, ConfigurationSection config) {
        playerSettings.start(lifecycle, config);
    }

    /**
     * Applies {@code player-settings.fixed} again.
     *
     * @return what is wrong with the settings or needs a restart, for the reply of {@code /ul reload}
     */
    @ApiStatus.Internal
    public List<String> reloadPlayerSettings(ConfigurationSection config) { return playerSettings.reload(config); }

    /**
     * Waits a bounded time until the choices of players are stored. Called after the last module and external
     * plugin ended, because they can still store some, and before the data stores close.
     */
    @ApiStatus.Internal
    public void finishPlayerToggles() { playerToggles.close(); }

    /**
     * Waits a bounded time until items owed to players are stored. Called after the last module and
     * session ended, because they can still hand items over, and before the data stores close.
     */
    @ApiStatus.Internal
    public void finishOwedItems() { owedItems.close(); }

    /** Gives online players back what modules and external plugins had taken. Called after the last of them was unloaded. */
    @ApiStatus.Internal
    public void giveBackHolds() { playerHolds.giveBackAll(); }

    @ApiStatus.Internal
    public OwedItemManager getOwedItems() { return owedItems; }

    private void runBulkUnload(Runnable unload) {
        if (unloadingModules.isBound()) {
            unload.run();
        } else {
            ScopedValue.where(unloadingModules, Collections.newSetFromMap(new IdentityHashMap<>())).run(unload);
        }
    }

    /**
     * Applies a module's reloaded configuration to its config-bound {@code @Scheduled} tasks and
     * {@code @CmdCD} cooldowns (#531). Called by {@code UltiToolsPlugin.reloadSelf()} after its
     * configuration reload succeeded and before the module's own {@code onReload()}; a refused
     * configuration reload throws before this step, so the running timings stay.
     * <p>
     * Bound {@code @Scheduled} tasks are rescheduled by {@link TaskManager#rescheduleBound} (see
     * there for the phase-preserving rule). Each bound {@code @CmdCD} value is re-read from the
     * config field it was resolved to at load -- never resolved again -- and merged into every
     * {@code CooldownValidator} that holds it. That cache changes only here after load, so a panel
     * save, or a refused reload that left a new value in the config field, is never enforced until
     * a reload succeeds. An out-of-range value keeps the running one and logs one WARNING. A
     * cooldown already running keeps the end time it was stamped with.
     * <p>
     * <b>Failure isolation (gate-1 IN-01, IN-02).</b> This step runs only on the main thread, where
     * the task registry lives; called from any other thread it touches nothing and logs a WARNING,
     * because a deferred copy could apply a value a later, refused reload wrote. Each half's own
     * failure is logged against the module and swallowed, so one module's binding problem never
     * aborts {@code /ul reload} for the modules after it, and never skips this module's
     * {@code onReload()}.
     * <p>
     * <b>Reported, not only logged (#595).</b> Every value kept in place of a refused one, every half
     * that failed, and a call refused off the main thread is also recorded as one partial reason in
     * {@code report}, so {@code /ul reload}, {@code /ul reload <name>} and a module's own reload
     * command do not reply plain success while a timing was not updated.
     *
     * @param plugin the module whose configuration was just reloaded
     * @param report the module's reload report, receiving one partial reason per value not applied
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public void applyReloadedConfigBindings(UltiToolsPlugin plugin, ReloadReport report) {
        applyReloadedConfigBindings(UltiToolsPlugin.configOwner(plugin), report);
    }

    void applyReloadedConfigBindings(ConfigOwner owner, ReloadReport report) {
        hostConfigBindings().applyReloadedConfigBindings(this, owner, report);
    }

    /**
     * {@link #applyReloadedConfigBindings(UltiToolsPlugin, ReloadReport)} with a report nobody reads:
     * the values not applied are only logged.
     *
     * @param plugin the module whose configuration was just reloaded
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public void applyReloadedConfigBindings(UltiToolsPlugin plugin) {
        applyReloadedConfigBindings(plugin, new ReloadReport());
    }

    static void validateConfigBindings(UltiToolsPlugin plugin, SimpleContainer pluginContext) {
        HostConfigBindings.validateConfigBindings(plugin, pluginContext);
    }

    static void validateConfigBindings(ConfigOwner owner, SimpleContainer pluginContext) {
        HostConfigBindings.validateConfigBindings(owner, pluginContext);
    }

    /** Reloads configuration and message overrides. See {@link #reloadAllAndReport()}. */
    public void reload() {
        reloadAllAndReport();
    }

    /**
     * Entry point for the module and external plugin APIs to run the same host reload sequence.
     * The module hook is absent for external plugins.
     */
    @ApiStatus.Internal
    public static ReloadReport reloadHost(ConfigOwner owner, Runnable reloadMessages,
            @Nullable Consumer<ReloadReport> moduleHook) {
        return HostReload.perform(owner, reloadMessages, moduleHook);
    }

    List<JavaPlugin> getConnectedExternalPlugins() {
        return externalPluginLifecycle().getConnectedExternalPlugins(this);
    }

    /**
     * Reloads loaded modules and then connected external plugins, each isolated from the
     * others' failures. A partial reload logs its own details once; independent command
     * senders also receive those details in the returned summary (#509, #529).
     * <p>
     * As in {@link #close()}, an {@code Exception} or {@code Error} from one host is counted
     * as that host's failure, not as a failure of the whole operation.
     *
     * @return the localized summary, with each group's headlines followed by its partial reload details
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public List<String> reloadAllAndReport() {
        return moduleReload().reloadAllAndReport(this);
    }

    /**
     * Load module main class.
     * <p>
     * Resolves the main class from the module jar's own {@code plugin.yml} {@code main:} entry --
     * the same shape Bukkit/Paper's own {@code PluginDescriptionFile} uses to find a plugin's main
     * class -- and loads exactly that one declared class, rather than the pre-6.3.0-plan-17-30
     * approach of loading every class entry in the jar, in entry order, until one happened to be
     * assignable to {@code UltiToolsPlugin}. That approach linked classes with nothing to do with
     * main-class discovery: a class that exists only for an optional soft-dependency plugin (e.g.
     * a PlaceholderAPI expansion) failed to link on every server where that optional plugin is
     * absent, logging a misleading "skipped class" SEVERE line that blamed the UltiTools-API version for a
     * module that was compatible with it. See the framework issue this
     * fixes for the full real-machine reproduction.
     * <p>
     * Every refusal path here logs a specific, actionable SEVERE naming the module and the exact
     * reason (no {@code plugin.yml}/no {@code main:}, an invalid or below-minimum API declaration,
     * the declared class failed to load, the
     * declared class is not a concrete {@code UltiToolsPlugin}, or -- because every module shares
     * one classloader over the whole module directory -- the declared class resolved but actually
     * belongs to a different, already-installed module's jar) and returns {@code null} -- never a
     * silent skip, consistent with this milestone's core value that a declared surface must either
     * work or say plainly that it does not. {@code null} is not fatal to the caller: {@link
     * #init(ClassLoader)} simply omits the module from {@code pluginClassList}, so one refused jar
     * never prevents any other jar in the same directory from loading.
     *
     * @param classLoader Class loader
     * @param pluginJar   Plugin jar file
     * @return Plugin main class, or {@code null} if the module is refused
     */
    final Class<? extends UltiToolsPlugin> loadPluginMainClass(ClassLoader classLoader, File pluginJar) { // NOPMD - classLoader used implicitly by Class.forName
        return loadPluginMainClass(pluginJar, moduleJarIndex, ClassLoaderUtils::loadClass);
    }

    @FunctionalInterface
    interface MainClassLoader {
        Class<?> load(String name) throws ClassNotFoundException;
    }

    /**
     * @param index  where the files of this main class are noted; {@code /upm uninstall} deletes what {@link
     *               #moduleJarIndex} names, so a JAR outside the modules folder must come with an index of its own
     * @param loader how the declared main class is found
     */
    @SuppressWarnings("PMD.NPathComplexity") // Each refusal is checked and reported separately.
    final Class<? extends UltiToolsPlugin> loadPluginMainClass(File pluginJar, ModuleJarIndex index, MainClassLoader loader) {
        String bootstrapHint = moduleDiscovery().bootstrapRefusalHint(this, pluginJar, false);
        // Validate jar file security
        if (!SecurityPolicy.isValidModuleJar(pluginJar)) {
            Bukkit.getLogger().log(Level.SEVERE, why(new Diagnostic(ErrorCode.MODULE_JAR_INVALID,
                    "Module JAR '" + pluginJar.getName() + "' failed validation; refusing to load." + bootstrapHint)).render());
            return null;
        }

        ModuleJarAdmission.Entry admission = moduleJarAdmission.inspect(pluginJar);
        PluginYmlReader.PluginYmlInfo ymlInfo = admission.getMetadata();
        String mainClassName = ymlInfo.getMain();
        if (mainClassName == null || mainClassName.trim().isEmpty()) {
            Bukkit.getLogger().log(Level.SEVERE, why(new Diagnostic(ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                    "Module '" + pluginJar.getName() + "' has no readable plugin.yml, "
                            + "or its plugin.yml has no 'main:' entry -- refusing to load." + bootstrapHint)).render());
            return null;
        }
        // #516: kept per main class, whether or not the class loads, so an uninstall can find every
        // JAR that declares a loaded module -- the loader's own read, not a second scan.
        index.record(mainClassName, pluginJar);
        if (!admission.isApiAllowed()) {
            UltiTools framework = UltiTools.getInstance();
            String frameworkVersion = framework.getDescription().getVersion();
            if (admission.getApiLevel() == null) {
                String raw = ymlInfo.getApiVersion();
                Text read = raw == null ? Text.of(MODULE_API_VERSION_UNREADABLE) : Text.plain("'" + raw + "'");
                Bukkit.getLogger().log(Level.SEVERE, why(new Diagnostic(ErrorCode.MODULE_API_LEVEL_INVALID,
                        FrameworkMessages.plain(MODULE_API_VERSION_INVALID,
                                Arg.string("module", pluginJar.getName()), Arg.text("read", read),
                                Arg.string("framework_version", String.valueOf(frameworkVersion)),
                                Arg.number("min_level", ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL)))).render());
            } else {
                Bukkit.getLogger().log(Level.SEVERE, why(new Diagnostic(ErrorCode.MODULE_API_LEVEL_TOO_LOW,
                        FrameworkMessages.plain(MODULE_API_VERSION_TOO_LOW,
                                Arg.string("module", pluginJar.getName()), Arg.number("level", admission.getApiLevel()),
                                Arg.number("min_level", ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL),
                                Arg.string("framework_version", String.valueOf(frameworkVersion))))).render());
            }
            return null;
        }

        if (admission.getBootstrapFailure() != null) {
            if (ModuleRegistration.isClassNotFoundKind(admission.getBootstrapFailure())
                    && !moduleRegistration().supportsApiLevel(admission.getApiLevel(), moduleDiscovery().installedFrameworkApiVersion(),
                            () -> ymlInfo.getName() != null ? ymlInfo.getName() : pluginJar.getName())) {
                return null;
            }
            // The line below points at the earlier report of this failure; the reason itself is in the exception.
            StartProblems.note(() -> Diagnostic.fromFailure(ErrorCode.MODULE_BOOTSTRAP_FAILED, "Module '" + pluginJar.getName()
                    + "' failed in its bootstrap phase", admission.getBootstrapFailure()), admission.getBootstrapFailure());
            Bukkit.getLogger().log(Level.SEVERE, "[UltiTools-API] "
                    + FrameworkMessages.plain(MODULE_BOOTSTRAP_FAILED, Arg.string("module", pluginJar.getName())));
            return null;
        }

        try {
            // Validate the main class name format, then check the module hierarchy below.
            // Do not use loadPluginClass: its com.ultikits. prefix check would reject third-party modules.
            Class<?> aClass = loader.load(mainClassName);
            if (!UltiToolsPlugin.class.isAssignableFrom(aClass)
                    || aClass.isInterface()
                    || Modifier.isAbstract(aClass.getModifiers())) {
                Bukkit.getLogger().log(Level.SEVERE, why(new Diagnostic(ErrorCode.MODULE_MAIN_TYPE_INVALID,
                        "Module '" + pluginJar.getName() + "' declares main: '" + mainClassName
                                + "' in plugin.yml, but that class is not a concrete UltiToolsPlugin -- refusing to load." + bootstrapHint))
                        .render());
                return null;
            }
            // Codex review, PR #549 round 1: every module shares one classloader over the whole
            // module directory (see UltiTools.getJavaPluginClassLoader()'s javadoc), so
            // ClassLoaderUtils.loadClass above can succeed by resolving mainClassName from a
            // DIFFERENT, already-installed module's jar -- e.g. a malformed or malicious jar
            // whose plugin.yml names another module's main class verbatim. The pre-plan-17-30 scan
            // could not do this: it only ever tried names it had itself enumerated out of
            // pluginJar's own entries, so "the candidate class is an entry in this jar" held for
            // free. Reading main: from plugin.yml drops that free guarantee, so it is re-checked
            // explicitly here: resolveOwnJarFile(aClass) is null-safe by design (a directory code
            // source -- the common dev/test-classpath case -- returns null and is not a
            // comparable jar, so it is not treated as a mismatch, mirroring
            // validateAdditionalEntity's own "no confirmed jar, no refusal" posture below); a
            // mismatch is a confirmed cross-jar class and is refused.
            File actualJarFile = ModuleEntityDiscovery.resolveOwnJarFile(aClass);
            if (actualJarFile != null && !ModuleEntityDiscovery.canonicalPath(actualJarFile).equals(ModuleEntityDiscovery.canonicalPath(pluginJar))) {
                if (index == moduleJarIndex && ModuleDiscovery.isDuplicateCopy(this, pluginJar, actualJarFile, mainClassName)) {
                    // UltiTools-Dev-Doc#96: another copy of the same module -- the JAR the class
                    // came from declares this very main: too. It is still not loaded twice, and it
                    // is reported once for every copy together after the scan
                    // (warnOnDuplicateModuleJars), not here once per copy.
                    index.record(mainClassName, actualJarFile);
                    index.recordSupplier(mainClassName, actualJarFile);
                    // Not a refusal: the load summary does not count it as failed (18-41).
                    duplicateCopiesSkipped++;
                    Bukkit.getLogger().log(Level.FINE, "[UltiTools-API] Module '" + pluginJar.getName()
                            + "' is another copy of " + mainClassName + ", whose classes load from '"
                            + actualJarFile.getName() + "'");
                    return null;
                }
                Bukkit.getLogger().log(Level.SEVERE, why(new Diagnostic(ErrorCode.MODULE_MAIN_CLASS_FOREIGN,
                        "Module '" + pluginJar.getName() + "' declares main: '" + mainClassName
                                + "', but that class belongs to a different module JAR ('" + actualJarFile.getName()
                                + "') -- refusing to load." + bootstrapHint)).render());
                return null;
            }
            if (actualJarFile != null) {
                index.recordSupplier(mainClassName, actualJarFile);
            }
            return aClass.asSubclass(UltiToolsPlugin.class);
        } catch (ClassNotFoundException | LinkageError e) {
            Throwable frameworkFailure = ModuleDiscovery.frameworkLinkageFailure(e);
            if (frameworkFailure != null) {
                // The usual cause of this branch on a real server: the operator upgraded the
                // framework but not the module (or, less often, installed a module newer than the
                // framework). One plain line says what happened and what to do; the stack trace
                // tells an operator nothing more, so it moves to FINE. Carrying no Throwable at
                // SEVERE also keeps SystemLogHandler from filing this as a framework error report
                // -- the defect is a version mismatch, not a framework fault.
                Bukkit.getLogger().log(Level.SEVERE,
                        why(new Diagnostic(ErrorCode.MODULE_API_LINKAGE_MISMATCH,
                                moduleDiscovery().frameworkApiMismatchRefusal(pluginJar, ymlInfo, mainClassName, frameworkFailure) + bootstrapHint)).render());
                Bukkit.getLogger().log(Level.FINE,
                    "[UltiTools-API] Linkage failure behind the refusal of module '" + pluginJar.getName() + "'", e);
                return null;
            }
            Text newerJava = StartProblems.newerJava(e);
            if (newerJava != null) {
                Diagnostic skipped = new Diagnostic(ErrorCode.MODULE_MAIN_CLASS_UNLOADABLE,
                        FrameworkMessages.plain(MODULE_SKIPPED_NEWER_JAVA, Arg.string("module", pluginJar.getName())) + bootstrapHint);
                StartProblems.remember(new StartProblems.Refusal(skipped, StartProblem.Kind.JAVA, newerJava));
                Bukkit.getLogger().log(Level.SEVERE, skipped.renderWithFix(FrameworkMessages.plain(newerJava)));
                return null;
            }
            Diagnostic diagnostic = Diagnostic.fromFailure(ErrorCode.MODULE_MAIN_CLASS_UNLOADABLE,
                    "Module '" + pluginJar.getName() + "' declares main: '" + mainClassName
                            + "' in plugin.yml, but it could not be loaded", e);
            StartProblems.log(new Diagnostic(diagnostic.code(), diagnostic.whatHappened() + bootstrapHint), e, Bukkit.getLogger(), Level.SEVERE);
            return null;
        } catch (SecurityException e) {
            // Name-format validation or the classloader (for example, package sealing) can reject the class.
            ErrorCode fallback = e instanceof ClassLoaderUtils.InvalidClassNameException
                    ? ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING : ErrorCode.MODULE_MAIN_CLASS_UNLOADABLE;
            Diagnostic diagnostic = Diagnostic.fromFailure(fallback,
                    "Class loading rejected declared main class '" + mainClassName
                            + "' in plugin.yml for module '" + pluginJar.getName() + "'", e);
            Bukkit.getLogger().log(Level.WARNING, why(new Diagnostic(diagnostic.code(), diagnostic.whatHappened() + bootstrapHint), e).render());
            return null;
        }
    }

    static Throwable frameworkLinkageFailure(Throwable failure) {
        return ModuleDiscovery.frameworkLinkageFailure(failure);
    }

    static boolean requiresNewerFramework(int moduleApiVersion, int frameworkApiVersion) {
        return ModuleDiscovery.requiresNewerFramework(moduleApiVersion, frameworkApiVersion);
    }

    record ErrorReportOrigin(String name, String identifier) {
        static final ErrorReportOrigin UNATTRIBUTED = new ErrorReportOrigin(null, null);
    }

    private record ErrorReportResolution(ErrorReportOrigin origin, boolean cacheable) {}

    ErrorReportOrigin errorReportOrigin(@Nullable Class<?> sourceClass) {
        if (sourceClass == null) {
            return ErrorReportOrigin.UNATTRIBUTED;
        }
        synchronized (errorReportOrigins) {
            ErrorReportOrigin cached = errorReportOrigins.get(sourceClass);
            if (cached != null) {
                return cached;
            }
            ErrorReportResolution resolution = resolveErrorReportOrigin(sourceClass);
            if (resolution == null) {
                return ErrorReportOrigin.UNATTRIBUTED;
            }
            if (resolution.cacheable()) {
                errorReportOrigins.put(sourceClass, resolution.origin());
            }
            return resolution.origin();
        }
    }

    private @Nullable ErrorReportResolution resolveErrorReportOrigin(Class<?> sourceClass) {
        File source;
        try {
            source = resolveErrorReportJar(sourceClass);
        } catch (IOException | SecurityException unresolvedJar) {
            return null;
        }
        if (source == null) {
            return new ErrorReportResolution(ErrorReportOrigin.UNATTRIBUTED, true);
        }

        boolean cacheable = true;
        UltiToolsPlugin match = null;
        for (UltiToolsPlugin module : getPluginList()) {
            if (module == null) {
                continue;
            }
            File candidate;
            try {
                candidate = resolveErrorReportJar(module.getClass());
            } catch (IOException | SecurityException unresolvedJar) {
                cacheable = false;
                continue;
            }
            if (source.equals(candidate)) {
                if (match != null && match != module) {
                    return new ErrorReportResolution(ErrorReportOrigin.UNATTRIBUTED, cacheable);
                }
                match = module;
            }
        }
        ErrorReportOrigin origin = match == null ? ErrorReportOrigin.UNATTRIBUTED
                : new ErrorReportOrigin(match.getPluginName(), ModuleIds.of(match));
        return new ErrorReportResolution(origin, cacheable);
    }

    private static @Nullable File resolveErrorReportJar(Class<?> type) throws IOException {
        var source = ProxyFactory.unwrap(type).getProtectionDomain().getCodeSource();
        URL location = source == null ? null : source.getLocation();
        if (location == null || !"file".equalsIgnoreCase(location.getProtocol())) {
            return null;
        }
        File jar = CodeSourceLocations.toFile(location).getCanonicalFile();
        return jar.getName().endsWith(".jar") && FileChecks.attributes(jar.toPath()).isRegularFile()
                ? jar : null;
    }

    record EntityDiscovery(Set<Class<?>> entities, DataScope.DirectoryScan directory) {}

    EntityDiscovery scanPluginEntities(String pluginName, Class<? extends UltiToolsPlugin> pluginClass) {
        return moduleEntityDiscovery().scanPluginEntities(this, pluginName, pluginClass);
    }

    EntityDiscovery scanPluginEntities(String pluginName, Class<? extends UltiToolsPlugin> pluginClass,
            @Nullable PluginCodeSource source, Class<?>[] additionalEntities) {
        return moduleEntityDiscovery().scanPluginEntities(this, pluginName, pluginClass, source, additionalEntities);
    }

    static Class<?>[] additionalModuleEntities(Class<? extends UltiToolsPlugin> pluginClass) {
        return ModuleEntityDiscovery.additionalModuleEntities(pluginClass);
    }

    DataScope createExternalDataScope(ExternalPluginAdapter adapter, Class<?>[] additionalEntities,
            ClassLoader owner) {
        return moduleEntityDiscovery().createExternalDataScope(this, adapter, additionalEntities, owner);
    }

    DataScope createExternalDataScope(ExternalPluginAdapter adapter, Class<?>[] additionalEntities,
            ClassLoader owner, @Nullable PluginCodeSource source) {
        return moduleEntityDiscovery().createExternalDataScope(this, adapter, additionalEntities, owner, source);
    }

    static Set<Class<?>> scanExternalEntityDirectory(PluginCodeSource source, String scanPackage, ClassLoader owner,
            String pluginName) {
        return moduleEntityDiscovery().scanExternalEntityDirectory(source, scanPackage, owner, pluginName);
    }

    /**
     * Looks up which loaded plugin owns {@code entityClass}, per {@link #entityOwnership}.
     *
     * @param entityClass the entity class to look up
     * @return the owning plugin's name, or {@code null} if no loaded scope owns it
     */
    public String findOwningPlugin(Class<?> entityClass) {
        return ModuleEntityDiscovery.findOwningPlugin(this, entityClass);
    }

    /**
     * Resolves a data folder back to the registered external plugin scope that owns it (D-18).
     *
     * @param dataFolder the folder to resolve
     * @return the registered scope, or {@code null} if the folder matches no registered adapter
     */
    public DataScope findScopeForDataFolder(File dataFolder) {
        return ModuleEntityDiscovery.findScopeForDataFolder(this, dataFolder);
    }

    void unregisterSupersededVersions(UltiToolsPlugin plugin) {
        runBulkUnload(() -> moduleRegistration().unregisterSupersededVersions(this, plugin));
    }

    void releaseSupersededRegistrations(UltiToolsPlugin incoming) {
        moduleRegistration().releaseSupersededRegistrations(this, incoming);
    }

    void discardSupersededRegistrations(UltiToolsPlugin incoming) {
        ModuleRegistration.discardSupersededRegistrations(this, incoming);
    }

    void restoreSupersededRegistrations(UltiToolsPlugin incoming) {
        moduleRegistration().restoreSupersededRegistrations(this, incoming);
    }

    void listModule(UltiToolsPlugin plugin) {
        ModuleRegistration.listModule(this, plugin);
    }

    void delistModule(UltiToolsPlugin plugin) {
        synchronized (errorReportOrigins) {
            if (pluginList.removeIf(listed -> listed == plugin)) {
                errorReportOrigins.clear();
            }
        }
    }

    static void wireAop(SimpleContainer context, DataScope scope) {
        pluginHostWiring().wireAop(context, scope);
    }

    static void openUniqueTables(DataScope scope) {
        pluginHostWiring().openUniqueTables(scope);
    }

    static void releaseConfigEntities(UltiToolsPlugin plugin) {
        moduleRegistration().releaseConfigEntities(plugin);
    }

    final UltiToolsPlugin constructPlugin(Class<? extends UltiToolsPlugin> pluginClass) {
        // No configuration of an older loaded copy is saved first: a replacement is not an operator's request to write
        // (maintainer decision 2026-10-04). The newer copy reads the files as they are; once it is active, the older
        // copy's never-saved keys are named once as dropped (unregisterSupersededVersions).
        ConfigManager configs = UltiTools.getInstance().getConfigManager();
        Set<UltiToolsPlugin> before = configs == null ? Collections.emptySet() : configs.registeredOwners(pluginClass);
        UltiToolsPlugin plugin;
        try {
            Constructor<? extends UltiToolsPlugin> constructor = pluginClass.getDeclaredConstructor();
            plugin = constructor.newInstance();
        } catch (Exception | Error failure) {
            if (configs != null) {
                for (UltiToolsPlugin candidate : configs.registeredOwners(pluginClass)) {
                    if (!before.contains(candidate) && !pluginList.contains(candidate)) {
                        moduleRegistration().releaseConfigEntities(candidate);
                    }
                }
            }
            if (failure instanceof Error) { throw (Error) failure; }
            throw new IllegalStateException(Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Failed to initialize plugin " + pluginClass.getName(), failure).render(), failure);
        }
        return plugin;
    }

    BootstrapResult testBoot() {
        return testBoot;
    }

    void bindHostServices(Object ownerToken, String name, SimpleContainer context, RegistrationLedger ledger) {
        PluginHostWiring.bindHostServices(this, ownerToken, name, context, ledger);
    }

    void recordHostServices(Object ownerToken, RegistrationLedger ledger) {
        PluginHostWiring.recordHostServices(this, ownerToken, ledger);
    }

    /**
     * Internal bridge for registries whose public registration methods can run during host assembly.
     * An original lookup from the registry itself is required; no scope or ledger escapes the call.
     */
    @ApiStatus.Internal
    public static boolean recordScopedRegistration(Lookup registry, BiFunction<String, Object, Runnable> registration,
            @Nullable Consumer<Object> clearExternalCompleters) {
        return PluginHostWiring.recordScopedRegistration(registry, registration, clearExternalCompleters);
    }

    static void validateCommandExecutorContracts(SimpleContainer pluginContext) {
        PluginHostWiring.validateCommandExecutorContracts(pluginContext);
    }

    void setPluginStaticInstance(Class<? extends UltiToolsPlugin> pluginClass, UltiToolsPlugin plugin,
            RegistrationLedger ledger) {
        pluginHostWiring().setPluginStaticInstance(pluginClass, plugin, ledger);
    }

    static void restoreStaticInstance(java.lang.reflect.Field field, UltiToolsPlugin plugin, Object previous) {
        try {
            if (field.get(null) == plugin) {
                field.set(null, previous);
            }
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /**
     * Get scan packages for a plugin class.
     * Reads from @UltiToolsModule or @ComponentScan annotations, defaults to plugin class package.
     * <p>
     * Widened from {@code private} to {@code public}: {@code EconomyUtils}'
     * module-attribution helper needs the same real scan-package resolution this class already
     * uses at registration time, rather than duplicating (and risking drifting from) this logic in
     * another package. A new public method is additive, not a binary-compatibility break — japicmp
     * reports only removed or changed members, never a widened one.
     *
     * @param pluginClass plugin class
     * @return scan packages
     */
    public String[] getPluginScanPackages(Class<? extends UltiToolsPlugin> pluginClass) {
        return ModuleEntityDiscovery.getPluginScanPackages(pluginClass);
    }

    /**
     * Register an external Bukkit plugin adapter with the framework.
     * Creates an IoC container, scans for annotated components, and registers commands/listeners/tasks.
     *
     * @param adapter the external plugin adapter
     * @throws IllegalStateException if this adapter has already been used for registration
     * @since 6.2.2
     */
    public void registerExternal(ExternalPluginAdapter adapter) {
        registerExternal(adapter, new Class<?>[0]);
    }

    /**
     * Register an external Bukkit plugin adapter with the framework, declaring entity classes
     * that legitimately live outside the plugin's own JAR (D-19), in addition to the entities
     * found by scanning the plugin's own JAR for {@code @Table} classes.
     *
     * @param adapter            the external plugin adapter
     * @param additionalEntities entity classes owned by this plugin that live outside its own JAR
     * @throws IllegalStateException if this adapter has already been used for registration
     * @since 6.3.0
     */
    public void registerExternal(ExternalPluginAdapter adapter, Class<?>[] additionalEntities) {
        externalPluginLifecycle().registerExternal(this, adapter, additionalEntities);
    }

    @Nullable TextEngine.ExternalCatalogue registerExternalMessages(ExternalPluginAdapter adapter,
            SimpleContainer context, @Nullable SimpleContainer parent, @Nullable PluginCodeSource source,
            RegistrationLedger lifetime, Consumer<ModuleTexts> configTexts) {
        return ExternalPluginLifecycle.registerExternalMessages(
                this, adapter, context, parent, source, lifetime, configTexts);
    }

    /**
     * The connected External Plugin API consumers, plugin name to scan package (#462) -- a copy,
     * safe to read from any thread. Not part of the module-facing API; public only because
     * economy attribution lives in another package.
     *
     * @return plugin name to scan package, for every external plugin registered and not yet
     *         unregistered
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public Map<String, String> getConnectedExternalScanPackages() {
        return ExternalPluginLifecycle.getConnectedExternalScanPackages(this);
    }

    void reserveEntityOwnership(DataScope scope, RegistrationLedger ledger) {
        ModuleEntityDiscovery.reserveEntityOwnership(this, scope, ledger);
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    void registerExternalScope(File folder, DataScope scope, RegistrationLedger ledger) {
        ModuleEntityDiscovery.registerExternalScope(this, folder, scope, ledger);
    }

    /**
     * Unregister an external Bukkit plugin adapter from the framework.
     * Tears down the IoC container, unregisters commands/listeners, and cleans up resources.
     *
     * @param adapter the external plugin adapter
     * @since 6.2.2
     */
    @SneakyThrows
    public void unregisterExternal(ExternalPluginAdapter adapter) {
        externalPluginLifecycle().unregisterExternal(this, adapter);
    }

    final @Nullable Throwable detachExternal(ExternalPluginAdapter adapter, @Nullable HostAssembly expected) {
        HostAssembly assembly;
        synchronized (externalHosts) {
            Optional<HostAssembly> state = externalHosts.get(adapter);
            if (state != null && state.isEmpty()) {
                return null;
            }
            assembly = state == null ? null : state.orElseThrow();
            if (expected != null && assembly != expected) {
                return null;
            }
            if (assembly != null) {
                externalHosts.put(adapter, Optional.empty());
                externalScanPackages = null;
            }
        }
        if (assembly == null) {
            assembly = new HostAssembly(new ExternalHost(this, adapter, new Class<?>[0]), adapter.getContext());
            assembly.recordManualCleanup();
        }
        Throwable failure = assembly.detach(adapter.getPluginName());
        if (failure != null) {
            return failure;
        }
        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] External plugin unregistered: " + adapter.getPluginName());
        return null;
    }

}
