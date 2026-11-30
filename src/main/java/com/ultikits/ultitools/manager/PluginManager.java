package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.internal.TextEngine;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.ui.UiService;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.annotation.Annotation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.net.URL;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandExecutor;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.ConfigBoundCooldownState;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.abstracts.command.validation.validators.UsageLockValidator;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.annotations.ContextEntry;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.UsageLimit;
import com.ultikits.ultitools.aop.AnnotationLookupCache;
import com.ultikits.ultitools.aop.AopAdvisor;
import com.ultikits.ultitools.aop.AopProxyResolver;
import com.ultikits.ultitools.aop.ExceptionInterceptor;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.aop.TransactionInterceptor;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.commands.tabcomplete.MethodInvocationCompleter;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionContext;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import com.ultikits.ultitools.bootstrap.BootstrapResult;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.context.InvalidTestBeanReplacement;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.exceptions.UltiToolsException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.PluginDependencyResolver.CircularDependencyException;
import com.ultikits.ultitools.manager.PluginDependencyResolver.MissingDependencyException;
import com.ultikits.ultitools.utils.ClassLoaderUtils;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.SecurityPolicy;

import lombok.Getter;

/**
 * UltiTools plugin manager.
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Injects a plugin's private static instance field
public class PluginManager {
    /**
     * The name of the JVM system property that opts back into the pre-6.3.0 degraded load
     * order (D-10): every module in discovery order (file-name order, #476), with no dependency resolution
     * at all. Modeled on Paper's own {@code -Dpaper.useLegacyPluginLoading=true} precedent -- a
     * one-shot, consumed-at-bootstrap decision, which is why it is a system property rather than
     * a reloadable {@code config.yml} key. The literal name is repeated (rather than referenced
     * only through this constant) at every call site below, so the property is legible directly
     * in the operator-facing message that names it, not only in code that reads it.
     */
    private static final String LEGACY_PLUGIN_LOADING_PROPERTY = "ultitools.useLegacyPluginLoading";

    /**
     * Whether an unmodified reload summary's indexed line is a per-module detail already logged
     * by that module. Internal command-output metadata, not a module API. Unknown lists keep all
     * their replies; localized message text is never parsed to decide whether to suppress output.
     *
     * @param summary the list returned by {@link #reloadAllAndReport()}
     * @param index the line being sent
     * @return whether this line is already logged as a module's partial-reload summary
     */
    @ApiStatus.Internal
    public static boolean isLoggedPartialReloadLine(List<String> summary, int index) {
        return summary instanceof ReloadSummary
                && index >= ((ReloadSummary) summary).headlineCount && index < summary.size();
    }

    /**
     * The lines {@code /ul reload} replies to the native console: the headlines of an unmodified
     * reload summary, without the per-module details each module has already logged there (#665).
     * When per-module details follow the headlines, the last headline
     * introduces them with a colon; the console reply drops that trailing colon, because the
     * details it introduced are not repeated beneath it (#824). Unknown lists carry no metadata
     * and are returned unchanged. Internal command-output metadata, not a module API.
     *
     * @param summary the list returned by {@link #reloadAllAndReport()}
     * @return the lines to send to the native console
     * @since 6.4.0
     */
    @ApiStatus.Internal
    public static List<String> nativeConsoleReloadReply(List<String> summary) {
        if (!(summary instanceof ReloadSummary)) {
            return new ArrayList<>(summary);
        }
        int headlines = ((ReloadSummary) summary).headlineCount;
        List<String> reply = new ArrayList<>(summary.subList(0, Math.min(headlines, summary.size())));
        if (headlines < summary.size() && !reply.isEmpty()) {
            int last = reply.size() - 1;
            reply.set(last, withoutTrailingColon(reply.get(last)));
        }
        return reply;
    }

    /** Code point of the full-width colon the Chinese catalogue ends a headline with. */
    private static final int FULL_WIDTH_COLON = 0xFF1A;

    /** A headline without the ASCII or full-width colon that introduced the lines below it. */
    private static String withoutTrailingColon(String headline) {
        if (headline.isEmpty()) {
            return headline;
        }
        int last = headline.charAt(headline.length() - 1);
        return last == ':' || last == FULL_WIDTH_COLON ? headline.substring(0, headline.length() - 1) : headline;
    }

    /** Retains normal List behavior while carrying the boundary between headlines and details. */
    private static final class ReloadSummary extends ArrayList<String> {
        private static final long serialVersionUID = 1L;
        private int headlineCount;
    }

    /**
     * The loaded modules, in load order. Only this manager changes it: a module is listed by
     * {@link #onPluginRegistered} and delisted by {@link #unregister(UltiToolsPlugin)}.
     * <p>
     * A {@link CopyOnWriteArrayList} because it is read from other threads (the asynchronous
     * {@code /upm list}, the economy facade's module attribution) while the main thread loads and
     * unloads modules. Every mutation replaces the backing array under the list's own lock, and
     * both {@link #getPluginList()}'s snapshot and every loop in this class read one whole array,
     * so a reader never sees a half-applied change and a loop that unloads modules while it
     * iterates cannot fail (#507).
     */
    private final List<UltiToolsPlugin> pluginList = new CopyOnWriteArrayList<>();

    private final List<Class<? extends UltiToolsPlugin>> pluginClassList = new ArrayList<>();

    /**
     * Module JARs the last discovery tried and could not turn into a module class (18-41): refused
     * while its declared main class was read -- no {@code main:}, not an {@code UltiToolsPlugin}, a
     * main class from another JAR, a linkage failure, a failed JAR validation. A second copy of a
     * module whose classes load from another JAR is not one of them; the duplicate-copies warning
     * reports it.
     */
    private int discoveryRefusals;

    /** Copies skipped by discovery because their module's classes load from another JAR. */
    private int duplicateCopiesSkipped;

    /**
     * What the start-up scan read: per declared main class, every JAR in the modules folder that
     * declares it, and the JAR its class was loaded from (#516). {@code /upm uninstall} reads it to
     * find every file of a loaded module.
     */
    @Getter
    private final ModuleJarIndex moduleJarIndex = new ModuleJarIndex();

    /**
     * The module being registered on each thread, name and main class (#483); see {@link
     * #getModuleBeingRegistered()}. A {@link ThreadLocal} so it can never be read by, or leak
     * into, another thread.
     */
    private final ThreadLocal<Map.Entry<String, Class<? extends UltiToolsPlugin>>> moduleBeingRegistered =
            new ThreadLocal<>();

    /**
     * Incoming copy -&gt; the actions that give the copies it supersedes back their registrations
     * (#562). Filled by {@link #releaseSupersededRegistrations(UltiToolsPlugin)} before the incoming
     * copy's container refresh, emptied by {@link #discardSupersededRegistrations(UltiToolsPlugin)}
     * when it activates or by {@link #restoreSupersededRegistrations(UltiToolsPlugin)} when it fails.
     * Keyed by identity: two copies of one module may be equal to nothing but themselves.
     */
    private final Map<UltiToolsPlugin, List<Runnable>> supersedeHandovers =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private final ModuleJarAdmission moduleJarAdmission;
    /** Present only on the manager created from an in-process bootstrap handover. */
    private final @Nullable BootstrapResult testBoot;
    private ClassLoader classLoader;
    @Getter
    private TaskManager taskManager;
    private UiManager uiManager;
    @Getter
    private PlayerCacheManager playerCacheManager;

    /**
     * Entity class -&gt; owning plugin name, populated every time a {@link DataScope} is minted
     * (both internal modules and external plugins). Lets a refusal built by {@link
     * DataScope#refusalFor(Class)} say "belongs to module X" instead of only "not registered to
     * you" -- D-15 requires the two to be distinguishable. First registration wins; a genuine
     * collision has never been observed across this project's 21 {@code @Table} classes / 17
     * repositories, so this is a defensive tie-break, not a load-bearing one.
     */
    private final Map<Class<?>, String> entityOwnership = new ConcurrentHashMap<>();

    /**
     * External plugin data folder (canonical path) -&gt; the {@link DataScope} minted for it,
     * populated by {@link #registerExternal(ExternalPluginAdapter, Class[])}. Backs {@link
     * #findScopeForDataFolder} and the folder-collision refusal in {@code registerExternalScope}.
     * (Before 6.4.0 it also let the removed {@code DataStore.getOperator(File, Class)} overload
     * resolve its caller back to a scope, D-18.)
     */
    private final Map<String, DataScope> externalScopesByFolder = new ConcurrentHashMap<>();

    /**
     * Connected External Plugin API consumers, plugin name to scan package (#462): added when
     * {@link #registerExternal(ExternalPluginAdapter, Class[])} completes, removed by
     * {@link #unregisterExternal(ExternalPluginAdapter)}. Read through
     * {@link #getConnectedExternalScanPackages()} by economy attribution, which otherwise could not
     * name a caller that is not a module.
     */
    private final Map<String, String> connectedExternalScanPackages = new ConcurrentHashMap<>();

    /**
     * The framework-owned types whose {@link com.ultikits.ultitools.annotations.Scheduled} methods
     * this manager registers.
     * <p>
     * <b>This set is the wiring, not a description of it.</b> {@link
     * #registerFrameworkScheduledOwners()} registers exactly the instances whose types appear here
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
     * Initialize plugin manager. Please do not call this method manually.
     *
     * @throws IOException IO exception
     */
    public void init(ClassLoader classLoader) throws IOException {
        this.classLoader = classLoader;
        this.taskManager = new TaskManager(UltiTools.getInstance());
        DependenceManagers dependencies = UltiTools.getInstance().getDependenceManagers();
        if (dependencies != null) { this.uiManager = dependencies.getUiManager(); }
        this.playerCacheManager = new PlayerCacheManager();
        registerFrameworkScheduledOwners();
        registerPlayerQuitListener();
        registerPluginDisableListener();
        // #517: the same folder the module class loader was built over, from the one method that
        // computes it -- not the JVM's working directory, which a launcher may set anywhere.
        File pluginFolder = com.ultikits.ultitools.utils.ModuleFileTransactions.modulesFolder(
                UltiTools.getInstance().getDataFolder());
        if (!discoverModuleClasses(pluginFolder)) {
            return;
        }
        loadDiscoveredModules();
    }

    /**
     * The part of {@link #init(ClassLoader)} after discovery: orders the discovered module classes
     * by their dependencies, registers each, and logs the load summary. Package-private so a test
     * can drive it after {@link #discoverModuleClasses(File)} over a folder of its own.
     *
     * <p>The summary's {@code Failed} is every module JAR of this start that did not end up loaded
     * (18-41): the JARs discovery refused, the module classes dependency resolution excluded (a
     * cycle or a missing required plugin -- absent from the sorted list), and those whose
     * registration failed. Before, it was {@code sorted - success}, which counted none of the first
     * two, so a boot that refused a module printed {@code Failed 0}. A folder whose every JAR was
     * refused still prints the summary; {@code No UltiTools plugin found.} is kept for a folder with
     * no module JAR at all.
     */
    void loadDiscoveredModules() {
        int success = 0;
        if (pluginClassList.isEmpty() && discoveryRefusals == 0) {
            Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] No UltiTools plugin found.");
            return;
        }
        Bukkit.getLogger().log(Level.INFO, String.format("[UltiTools-API] %d UltiTools plugin(s) found.", pluginClassList.size()));
        
        // Sort plugins by dependencies using Kahn's algorithm
        List<Class<? extends UltiToolsPlugin>> sortedPlugins = sortPluginsByDependencies(pluginClassList);
        
        for (Class<? extends UltiToolsPlugin> pluginClass : sortedPlugins) {
            if (register(pluginClass)) {
                success++;
            }
        }
        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] Plugin Loading completed.");
        Bukkit.getLogger().log(
                Level.INFO,
                String.format("[UltiTools-API] Succeeded loaded %d, Failed %d.", success,
                        discoveryRefusals + pluginClassList.size() - success)
        );
    }

    /**
     * Lists the modules folder once and reads each module JAR's declared main class, adding every
     * class that loads to {@code pluginClassList}. Package-private so a test can drive the scan over
     * a folder of its own.
     *
     * @param pluginFolder the modules folder
     * @return {@code false} when the folder could not be listed
     */
    boolean discoverModuleClasses(File pluginFolder) {
        File[] plugins = com.ultikits.ultitools.utils.ModuleFileTransactions.moduleJars(pluginFolder);
        if (plugins == null) {
            return false;
        }

        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] Found " + plugins.length + " file(s):");

        int refused = 0;
        for (File file : plugins) {
            int copiesBefore = duplicateCopiesSkipped;
            Class<? extends UltiToolsPlugin> pluginClass = loadPluginMainClass(classLoader, file);
            if (pluginClass != null) {
                pluginClassList.add(pluginClass);
            } else if (duplicateCopiesSkipped == copiesBefore) {
                refused++;
            }
        }
        discoveryRefusals = refused;
        warnOnDuplicateModuleJars();
        return true;
    }

    /**
     * One warning per module main class that two or more JARs in the modules folder declare,
     * naming every one of them and the JAR the module's classes load from (UltiTools-Dev-Doc#96).
     *
     * <p>All module JARs share one class loader, so the copies are not loaded side by side and no
     * version comparison runs between them: the class comes from the first JAR on the class path
     * that carries it -- in file-name order (#476) -- and the other copies are refused. Without this
     * line an operator who dropped a new version next to the old one would see the old one keep
     * running with nothing saying why.
     *
     * <p>A main class none of whose copies loaded gets no line here: each copy has already been
     * refused with its own line saying why.
     */
    private void warnOnDuplicateModuleJars() {
        for (Map.Entry<String, List<File>> duplicate : moduleJarIndex.duplicates().entrySet()) {
            File supplier = moduleJarIndex.supplierOf(duplicate.getKey());
            if (supplier == null) {
                continue;
            }
            List<String> names = new ArrayList<>();
            for (File jar : duplicate.getValue()) {
                names.add(jar.getName());
            }
            Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.MODULE_DUPLICATE_COPY,
                    FrameworkMessages.plain(MODULE_DUPLICATE_MAIN_CLASS,
                            Arg.string("main_class", String.valueOf(duplicate.getKey())),
                            Arg.string("jars", String.join(", ", names)), Arg.string("loaded_from", supplier.getName())))
                    .render());
        }
    }

    /**
     * Whether a JAR whose declared main class was loaded from another JAR is another copy of that
     * module: the other JAR is in the same modules folder and its own {@code plugin.yml} declares
     * the same {@code main:}. Anything else is a class borrowed from a JAR that is not this module,
     * which stays refused with its own SEVERE line. Reads only {@code plugin.yml}.
     *
     * @param pluginJar     the JAR being scanned
     * @param supplier      the JAR its declared main class was loaded from
     * @param mainClassName the main class it declares
     * @return {@code true} when it is a duplicate copy
     */
    private boolean isDuplicateCopy(File pluginJar, File supplier, String mainClassName) {
        File folder = pluginJar.getAbsoluteFile().getParentFile();
        File supplierFolder = supplier.getAbsoluteFile().getParentFile();
        return folder != null && supplierFolder != null
                && canonicalPath(folder).equals(canonicalPath(supplierFolder))
                && moduleJarAdmission.inspect(supplier).isApiAllowed()
                && mainClassName.equals(moduleJarAdmission.inspect(supplier).getMetadata().getMain());
    }

    /**
     * Register plugin.
     *
     * @param pluginClass Plugin class
     * @return Register result
     */
    public boolean register(Class<? extends UltiToolsPlugin> pluginClass) {
        // #483: before construction only the class is known; a module's name is its plugin.yml
        // name: (the no-argument constructor refuses a module without one, D-16).
        PluginYmlReader.PluginYmlInfo pluginYml = PluginYmlReader.read(pluginClass);
        String name = pluginYml.getName();
        // #554: a module whose required plugin is not installed is refused before it is
        // initialized, constructed, extracted or scanned.
        if (refusesForUninstalledRequiredPlugin(pluginYml, pluginClass.getName())) {
            return false;
        }
        Map.Entry<String, Class<? extends UltiToolsPlugin>> previous = beginRegistration(
                name != null ? name : pluginClass.getSimpleName(), pluginClass);
        try {
            return registerClass(pluginClass);
        } finally {
            endRegistration(previous);
        }
    }

    private boolean registerClass(Class<? extends UltiToolsPlugin> pluginClass) {
        UltiToolsPlugin plugin;
        try {
            plugin = initializePlugin(classLoader, pluginClass);
        } catch (InvalidTestBeanReplacement invalid) {
            throw invalid;
        } catch (Exception | Error e) {
            logPluginInitializationFailure(pluginClass, pluginClass.getName(), e);
            return false;
        }
        // null means the compatibility gate refused it; the refusal reason has already been
        // logged, so don't wrap it in another generic error here.
        if (plugin == null) {
            return false;
        }
        return attemptPluginRegistration(plugin);
    }

    /**
     * @param plugin UltiTools plugin instance
     * @return Register result
     */
    public boolean register(UltiToolsPlugin plugin) {
        Map.Entry<String, Class<? extends UltiToolsPlugin>> previous = beginRegistration(
                plugin.getPluginName(), plugin.getClass());
        try {
            return registerInstance(plugin);
        } finally {
            endRegistration(previous);
        }
    }

    private boolean registerInstance(UltiToolsPlugin plugin) {
        // #554: the caller constructed this instance; nothing more of it runs -- no gate, no
        // container, no scan -- when a plugin it requires is not installed.
        if (refusesForUninstalledRequiredPlugin(PluginYmlReader.read(plugin.getClass()), plugin.getPluginName())) {
            // The constructor already registered this instance's configuration entities; like
            // every other refusal of a constructed instance, release them (framework cleanup only,
            // no module code runs).
            releaseConfigEntities(plugin);
            return false;
        }
        // The gate runs first: this path's instance is caller-supplied and the container hasn't
        // been built yet, so if it's refused, not a single bean gets constructed. See issue #184.
        if (!passesCompatibilityGates(plugin)) {
            releaseConfigEntities(plugin);
            return false;
        }
        try {
            // Publish only after the gates accept the candidate, before its beans are assembled.
            plugin.publishMessageCatalogue();
            // WIRE-05/WIRE-06: this path now assembles through the exact same method
            // initializePlugin does -- see its javadoc for the full instruction sequence. The
            // only remaining difference between the two entry points is where the plugin
            // instance comes from (handed in here vs. reflectively constructed there); the
            // registerBukkit flag fork plan 04-08 removed made registerBukkit itself identical
            // on both paths too.
            SimpleContainer pluginContext = new SimpleContainer();
            // #562: the copies this one supersedes give up their registrations before it builds
            // its container and registers; restored below if it does not load.
            releaseSupersededRegistrations(plugin);
            assemblePluginContainer(pluginContext, plugin, plugin.getClass(), classLoader);
        } catch (Exception | Error e) {
            if (uiManager != null) { uiManager.unload(plugin); }
            if (taskManager != null) { taskManager.cancelAll(plugin); }
            closeFailedContainer(plugin, e);
            restoreSupersededRegistrations(plugin);
            releaseConfigEntities(plugin);
            if (e instanceof InvalidTestBeanReplacement invalid) { throw invalid; }
            logPluginInitializationFailure(plugin.getClass(), plugin.getPluginName(), e);
            return false;
        }
        return attemptPluginRegistration(plugin);
    }

    /**
     * Refuses a module before anything of it runs when a plugin its {@code plugin.yml} lists under
     * {@code depend:} is not installed on this server (#554): logs the one WARNING naming the module
     * and those plugins and returns {@code true}; the caller returns without initializing,
     * constructing, extracting or scanning anything of the module, so a class that belongs to the
     * missing plugin is never loaded and never logs a trace.
     * <p>
     * Only a plugin that is not installed at all counts here. A plugin that is installed but not
     * enabled yet may still be enabled after UltiTools -- Bukkit enables in its own order, and only
     * the plugins UltiTools itself lists under {@code depend:} or {@code softdepend:} are guaranteed
     * to come first -- so refusing it here would refuse a module that loads today. That case keeps
     * the late check in {@link #logPluginInitializationFailure(Class, String, Throwable)}.
     *
     * @param pluginYml    the module's own {@code plugin.yml}
     * @param fallbackName the name to log when the {@code plugin.yml} has no {@code name:}
     * @return {@code true} when the module was refused and the line logged
     */
    private static boolean refusesForUninstalledRequiredPlugin(PluginYmlReader.PluginYmlInfo pluginYml,
            String fallbackName) {
        List<String> missing = new ArrayList<>();
        for (String required : pluginYml.getDepend()) {
            if (required != null && !required.trim().isEmpty()
                    && Bukkit.getPluginManager().getPlugin(required) == null) {
                missing.add(required);
            }
        }
        if (missing.isEmpty()) {
            return false;
        }
        logMissingRequiredPlugins(pluginYml.getName() != null ? pluginYml.getName() : fallbackName, missing);
        return true;
    }

    /** Logs the one {@link ManagerKeys#MODULE_MISSING_REQUIRED_PLUGIN} line, without a trace (#554). */
    private static void logMissingRequiredPlugins(String moduleName, List<String> missing) {
        Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.PLUGIN_DEPENDENCY_ERROR,
                FrameworkMessages.plain(MODULE_MISSING_REQUIRED_PLUGIN, Arg.string("module", String.valueOf(moduleName)),
                        Arg.string("plugins", String.join(", ", missing)))).render());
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
     * #refusesForUninstalledRequiredPlugin}; this late check still serves a required plugin that is
     * installed but not enabled, which the early check deliberately leaves alone.
     *
     * @param pluginClass the module's main class, whose own jar's {@code plugin.yml} is read
     * @param moduleName  the module refusing to load, however the caller identifies it
     * @param thrown      the throwable caught at the registration boundary
     */
    static void logPluginInitializationFailure(Class<?> pluginClass, String moduleName, Throwable thrown) {
        if (isClassNotFoundKind(thrown)) {
            PluginYmlReader.PluginYmlInfo pluginYml = PluginYmlReader.read(pluginClass);
            List<String> missing = new ArrayList<>();
            for (String required : pluginYml.getDepend()) {
                if (isPluginAbsentOrDisabled(required)) {
                    missing.add(required);
                }
            }
            if (!missing.isEmpty()) {
                logMissingRequiredPlugins(pluginYml.getName() != null ? pluginYml.getName() : moduleName, missing);
                return;
            }
        }
        logPluginInitializationFailure(moduleName, thrown);
    }

    /**
     * Whether {@code thrown}'s cause chain holds a {@link NoClassDefFoundError} or a {@link
     * ClassNotFoundException}. Bounded by identity-based cycle detection, like {@link
     * #rootCauseMessage(Throwable)}.
     */
    private static boolean isClassNotFoundKind(Throwable thrown) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable current = thrown; current != null && visited.add(current); current = current.getCause()) {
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
    private Map.Entry<String, Class<? extends UltiToolsPlugin>> beginRegistration(String name,
            Class<? extends UltiToolsPlugin> pluginClass) {
        Map.Entry<String, Class<? extends UltiToolsPlugin>> previous = moduleBeingRegistered.get();
        moduleBeingRegistered.set(new AbstractMap.SimpleImmutableEntry<>(name, pluginClass));
        return previous;
    }

    /** Restores the record {@link #beginRegistration} replaced, or clears it; runs in a {@code finally}. */
    private void endRegistration(Map.Entry<String, Class<? extends UltiToolsPlugin>> previous) {
        if (previous == null) {
            moduleBeingRegistered.remove();
        } else {
            moduleBeingRegistered.set(previous);
        }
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
        if (moduleName == null) {
            return null;
        }
        for (UltiToolsPlugin listed : pluginList) {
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
     * generic text. All three refusal-log sites in this class route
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
    static void logPluginInitializationFailure(String moduleName, Throwable thrown) {
        Bukkit.getLogger().log(
                Level.WARNING,
                Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED, "Cannot initialize plugin for " + moduleName, thrown).render(),
                thrown
        );
    }

    /**
     * Logs one WARNING for a module whose {@link #unregister(UltiToolsPlugin)} call threw,
     * mirroring {@link #logPluginInitializationFailure(String, Throwable)}'s message shape
     * so both refusal classes (load-time, unload-time) read the same way in the console.
     * Package-private for the same reason as that method: a test-seam choice, not a widened
     * API surface.
     *
     * @param moduleName the module whose unregistration failed, however the caller
     *                   identifies it
     * @param thrown     the throwable caught at the {@link #close()} loop boundary
     */
    static void logPluginUnregistrationFailure(String moduleName, Throwable thrown) {
        Bukkit.getLogger().log(
                Level.WARNING,
                String.format("[UltiTools-API] Failed to unregister plugin %s: %s", moduleName, rootCauseMessage(thrown)),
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
    public void unregister(UltiToolsPlugin plugin) {
        unregister(plugin, isNameInUseByAnotherLoadedCopy(plugin), true);
    }

    /**
     * Whether a loaded module other than {@code plugin} itself carries {@code plugin}'s name.
     *
     * @param plugin the module about to be unloaded
     * @return {@code true} if releasing by name would also release another loaded copy's registrations
     */
    private boolean isNameInUseByAnotherLoadedCopy(UltiToolsPlugin plugin) {
        String name = plugin.getPluginName();
        for (UltiToolsPlugin listed : pluginList) {
            if (listed != plugin && name != null && name.equals(listed.getPluginName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The body of {@link #unregister(UltiToolsPlugin)}.
     *
     * @param plugin         the module to unload
     * @param nameStillInUse whether another copy of the module -- listed, or being activated as
     *                       this copy's replacement -- shares its name, so that name-only
     *                       registrations must not be released by name (#506)
     * @param reportUnsaved  whether the module's never-saved configuration changes are named, once, before its
     *                       entities are released - at shutdown and at a normal unload or uninstall; a superseded
     *                       copy passes {@code false} because the replacement has already named them as dropped.
     *                       Nothing is written either way (17-65; review round 1 R65-I5)
     */
    private void unregister(UltiToolsPlugin plugin, boolean nameStillInUse, boolean reportUnsaved) {
        // Each registry-cleanup step below is isolated from every other step's failure
        // (Codex review on #457, round 4: "Run all registry cleanup after an earlier
        // failure") -- an Error from one owner registry (e.g. TaskManager.cancelAll() not
        // catching a BukkitTask.cancel() Error) must not skip any other registry's own
        // cleanup. A step's own failure is logged via runUnregisterStep, not rethrown, so it
        // cannot mask a later step's failure either.
        runUnregisterStep(plugin, "wait for async commands", () -> {
            if (plugin.getContext() != null) {
                CommandRuntime.awaitAsyncCommands(plugin.getContext().getSingletonValues());
            }
        });
        runUnregisterStep(plugin, "end UI sessions", () -> {
            if (uiManager != null) { uiManager.unload(plugin); }
        });
        runUnregisterStep(plugin, "cancel @Scheduled tasks", () -> {
            if (taskManager != null) {
                taskManager.cancelAll(plugin);
            }
        });
        // Unregister @PlayerCache beans before context closes
        runUnregisterStep(plugin, "unregister @PlayerCache beans", () -> {
            if (playerCacheManager != null && plugin.getContext() != null) {
                for (Object bean : plugin.getContext().getSingletonValues()) {
                    playerCacheManager.unregisterBean(bean);
                }
            }
        });
        // Bulk-unregister this module's tab-completion completers so the singleton does not
        // pin the module's ClassLoader after unload (T-05-24 / D-08). A module that registered
        // nothing is a no-op (unregisterByOwner(null) and unregisterByOwner("unknown-name") both
        // return 0 and throw nothing).
        runUnregisterStep(plugin, "unregister tab-completion completers",
                () -> releaseCompleters(plugin, nameStillInUse));
        // Unregister @ModuleEventHandler handlers from EventBus
        runUnregisterStep(plugin, "unregister EventBus handlers",
                () -> releaseEventHandlers(plugin, nameStillInUse));
        // Unregister this module's panel message responders (WIRE-16, D-26/D-27, Plan 06-08
        // Task 3) — mirrors the EventBus release immediately above; a responder left behind by
        // an unloaded module would go on answering panel requests with code whose classloader
        // is gone.
        runUnregisterStep(plugin, "unregister panel message responders",
                () -> releasePanelResponders(plugin, nameStillInUse));
        // Plan 22-21 (S-60, UltiLogin R4): the module's player-link handler goes with it, so no link completion
        // reaches code whose class loader is gone. Removed by instance only; another module's handler stays.
        runUnregisterStep(plugin, "release player-link handler", () -> releasePlayerLinkHandler(plugin));
        // Release this module's recorded @ConditionalOnConfig scan-time decisions (#392,
        // D-01). The record holds Class<?> references and would otherwise pin the module's
        // ClassLoader after unload, exactly like the TabCompletionManager / EventBus /
        // PanelResponderRegistry releases immediately above.
        runUnregisterStep(plugin, "clear @ConditionalOnConfig scan-time decisions",
                () -> ConditionalRegistrationEvaluator.clear(plugin));
        try {
            // Listener unregistration happens inside unregisterSelf() itself, AFTER
            // onUnregister() (D-02) -- do not also unregister listeners here. Calling it
            // directly at this point ran onUnregister() with the module's own listeners
            // already torn down, contradicting that hook's own javadoc guarantee, and
            // unregistered listeners twice per unregister (harmless but redundant).
            //
            // Unlike the best-effort registry bookkeeping above, this step's own failure is
            // NOT swallowed: a module's onUnregister() throwing is a real defect the caller
            // needs to see (Codex review on #457, round 1: "a throwing hook is surfaced to
            // the caller, not swallowed"). unregisterSelf() itself already runs every one of
            // its own three steps regardless of an earlier one's failure, and collects rather
            // than discards any later failure via addSuppressed() (see its javadoc, and issue
            // #484).
            plugin.unregisterSelf();
        } finally {
            // unregister() is reachable with an instance the caller constructed directly,
            // which never went through PluginManager.register(...) and so never received a
            // container (SILENT-19, #338). Guard the close the same way the steps above do,
            // and run it even if unregisterSelf() itself throws (Codex review on #457, round
            // 2: "Close the module context when its unload hook throws").
            try {
                if (plugin.getContext() != null) {
                    plugin.getContext().close();
                }
            } finally {
                try {
                    try {
                        if (reportUnsaved) {
                            runUnregisterStep(plugin, "report unsaved configuration", () -> {
                                ConfigManager configs = UltiTools.getInstance().getConfigManager();
                                if (configs != null) { configs.saveForShutdown(plugin); }
                            });
                        }
                    } finally {
                        runUnregisterStep(plugin, "release configuration entities", () -> {
                            ConfigManager configs = UltiTools.getInstance().getConfigManager();
                            if (configs != null) { configs.unregisterAll(plugin); }
                        });
                    }
                } finally {
                    // #507: the delisting lives here, not at each caller. By identity: two copies of
                    // one module share a name and may be equal to nothing but themselves.
                    pluginList.removeIf(listed -> listed == plugin);
                }
            }
        }
    }

    /**
     * Releases {@code plugin}'s tab-completion completers: those recorded against the instance,
     * then -- unless another copy of the module shares its name -- those recorded by name only
     * (#506).
     */
    private static void releaseCompleters(UltiToolsPlugin plugin, boolean nameStillInUse) {
        TabCompletionManager completions = TabCompletionManager.getInstance();
        completions.unregisterByOwnerInstance(plugin);
        if (!nameStillInUse) {
            completions.unregisterByOwner(plugin.getPluginName());
        }
    }

    /**
     * Releases {@code plugin}'s EventBus handlers, by instance and then, unless another copy of the
     * module shares its name, by name (#506).
     */
    private static void releaseEventHandlers(UltiToolsPlugin plugin, boolean nameStillInUse) {
        EventBus eventBus = UltiTools.getInstance().getEventBus();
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
    private static void releasePanelResponders(UltiToolsPlugin plugin, boolean nameStillInUse) {
        PanelResponderRegistry panelResponderRegistry = UltiTools.getInstance().getPanelResponderRegistry();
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
    private static void releasePlayerLinkHandler(UltiToolsPlugin plugin) {
        UltiTools framework = UltiTools.getInstance();
        if (framework == null) {
            return;
        }
        CloudPlayerLinks links = framework.getCloudPlayerLinks();
        if (links != null) {
            links.removeHandler(plugin);
        }
    }

    /**
     * Opens, on this thread, the registration scopes of the three registries a module files
     * registrations in by name -- tab-completion completers, EventBus handlers, panel responders --
     * so that what the module registers while the framework loads it (its container refresh and its
     * {@code registerSelf()}) is recorded against this instance (#506; Codex review of #564, round
     * 3). Always paired with {@link #endLoadScopes()} in a {@code finally}.
     */
    private static void beginLoadScopes(UltiToolsPlugin plugin) {
        TabCompletionManager.getInstance().beginRegistrationScope(plugin.getPluginName(), plugin);
        UltiTools framework = UltiTools.getInstance();
        if (framework == null) {
            return;
        }
        EventBus eventBus = framework.getEventBus();
        if (eventBus != null) {
            eventBus.beginRegistrationScope(plugin);
        }
        PanelResponderRegistry panelResponderRegistry = framework.getPanelResponderRegistry();
        if (panelResponderRegistry != null) {
            panelResponderRegistry.beginRegistrationScope(plugin);
        }
    }

    /** Closes the scopes {@link #beginLoadScopes(UltiToolsPlugin)} opened on this thread. */
    private static void endLoadScopes() {
        TabCompletionManager.getInstance().endRegistrationScope();
        UltiTools framework = UltiTools.getInstance();
        if (framework == null) {
            return;
        }
        EventBus eventBus = framework.getEventBus();
        if (eventBus != null) {
            eventBus.endRegistrationScope();
        }
        PanelResponderRegistry panelResponderRegistry = framework.getPanelResponderRegistry();
        if (panelResponderRegistry != null) {
            panelResponderRegistry.endRegistrationScope();
        }
    }

    /**
     * Runs one {@link #unregister(UltiToolsPlugin)} best-effort registry-cleanup step in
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
    private static void runUnregisterStep(UltiToolsPlugin plugin, String stepDescription, Runnable step) {
        try {
            step.run();
        } catch (Exception | Error e) {
            logPluginUnregistrationFailure(plugin.getPluginName() + " (" + stepDescription + ")", e);
        }
    }

    /**
     * Unregister all plugins.
     */
    public void close() {
        if (uiManager != null) { uiManager.beginShutdown(); }
        // No configuration is written at server stop (maintainer decision 2026-10-04): each module's never-saved
        // configuration changes are named once during its unload below, just before its entities are released.
        // Disconnect all external plugins first
        UltiToolsAPI.disconnectAll();

        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] Unregistering all plugins...");
        // A snapshot: unregister() delists each module as it goes (#507).
        for (UltiToolsPlugin plugin : new ArrayList<>(pluginList)) {
            // One module's unregister() (ultimately its own onUnregister()) throwing must
            // not cascade into every subsequent module's own command/listener/EventBus/
            // PanelResponderRegistry unregistration, nor skip pluginList.clear()/
            // taskManager.cancelAllCore() below, nor propagate out of close() into
            // UltiTools.onDisable() and skip its final configuration report.
            // This mirrors the register() convention above.
            try {
                unregister(plugin, isNameInUseByAnotherLoadedCopy(plugin), true);
            } catch (Exception | Error e) {
                logPluginUnregistrationFailure(plugin.getPluginName(), e);
            }
        }
        pluginList.clear();
        pluginClassList.clear();

        // Framework-owned tasks are keyed on no plugin, so the unregister loop above does not
        // reach them. A repeating task left running here survives /reload and the next onEnable
        // schedules a second copy against the same object.
        if (taskManager != null) {
            taskManager.cancelAllCore();
        }
    }

    /**
     * Register the {@code @Scheduled} methods of every framework-owned object.
     * <p>
     * Called from {@link #init(ClassLoader)} once {@code taskManager} and the owner instances
     * exist. Cancellation is the mirror of this, in {@link #close()}.
     *
     * @throws IllegalStateException if the instances offered do not match {@link
     *         #FRAMEWORK_SCHEDULED_OWNER_TYPES}. This is reachable only by editing one of the two
     *         without the other, which the guard test already fails the build for; it is a
     *         belt-and-braces check on an invariant, and cannot be triggered by user
     *         configuration. Failing loudly here is deliberate -- degrading quietly to "some of
     *         the tasks got registered" is the exact behaviour this whole change exists to remove.
     * @since 6.3.0
     */
    private void registerFrameworkScheduledOwners() {
        List<Object> owners = frameworkScheduledOwners();
        Set<Class<?>> offered = new LinkedHashSet<>();
        for (Object owner : owners) {
            offered.add(owner.getClass());
        }
        if (!offered.equals(FRAMEWORK_SCHEDULED_OWNER_TYPES)) {
            throw new IllegalStateException(
                    "Framework @Scheduled wiring is inconsistent: declared "
                            + FRAMEWORK_SCHEDULED_OWNER_TYPES + " but frameworkScheduledOwners() offered "
                            + offered + ". Update both together.");
        }
        for (Object owner : owners) {
            taskManager.registerScheduledMethodsCore(owner);
        }
    }

    /**
     * The live instances corresponding to {@link #FRAMEWORK_SCHEDULED_OWNER_TYPES}, in the same
     * order.
     *
     * @return the framework-owned objects to scan for {@code @Scheduled} methods
     * @since 6.3.0
     */
    private List<Object> frameworkScheduledOwners() {
        return Collections.<Object>singletonList(playerCacheManager);
    }

    /**
     * Register a Bukkit listener for PlayerQuitEvent to clean up @PlayerCache maps.
     */
    private void registerPlayerQuitListener() {
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onPlayerQuit(PlayerQuitEvent event) {
                if (playerCacheManager != null) {
                    playerCacheManager.onPlayerQuit(event.getPlayer().getUniqueId());
                }
            }
        }, Bukkit.getPluginManager().getPlugin("UltiTools"));
    }

    /**
     * Register a Bukkit listener for PluginDisableEvent to auto-disconnect external plugins.
     *
     * @since 6.2.2
     */
    private void registerPluginDisableListener() {
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onPluginDisable(PluginDisableEvent event) {
                if (event.getPlugin() instanceof JavaPlugin) {
                    UltiToolsAPI.onPluginDisable((JavaPlugin) event.getPlugin());
                }
            }
        }, Bukkit.getPluginManager().getPlugin("UltiTools"));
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
        if (Bukkit.getServer() != null && !Bukkit.isPrimaryThread()) {
            Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.CONFIG_OPERATION_WRONG_THREAD,
                    String.format("%s: reload was called off the main thread (%s); config-bound @Scheduled and "
                                    + "@CmdCD values were not applied.",
                            plugin.getPluginName(), Thread.currentThread().getName())).render());
            report.partial(ConfigBindings.reloadReason(CONFIG_BINDING_OFF_THREAD));
            return;
        }
        runReloadHalf(plugin, "@Scheduled", report, () -> {
            if (taskManager != null) {
                taskManager.rescheduleBound(plugin, report);
            }
        });
        runReloadHalf(plugin, "@CmdCD", report, () -> refreshCooldownBindings(plugin, report));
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

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // per-module isolation barrier -- see applyReloadedConfigBindings
    private static void runReloadHalf(UltiToolsPlugin plugin, String what, ReloadReport report, Runnable half) {
        try {
            half.run();
        } catch (RuntimeException e) {
            Diagnostic specific = Diagnostic.findIn(e).orElse(null);
            ErrorCode code = specific == null ? ErrorCode.CONFIG_ERROR : specific.code();
            String detail = specific == null ? e.getMessage() : specific.whatHappened();
            Bukkit.getLogger().log(Level.WARNING, new Diagnostic(code, plugin.getPluginName() + ": "
                    + FrameworkMessages.plain(CONFIG_BINDING_STEP_FAILED, Arg.string("what", String.valueOf(what)),
                            Arg.string("cause", String.valueOf(detail)))).render(), e);
            String cause = detail == null ? e.getClass().getSimpleName() : detail;
            report.partial(ConfigBindings.reloadReason(CONFIG_BINDING_STEP_FAILED, Arg.string("what", String.valueOf(what)),
                    Arg.string("cause", String.valueOf(cause))));
        }
    }

    private static void refreshCooldownBindings(UltiToolsPlugin plugin, ReloadReport report) {
        SimpleContainer context = plugin.getContext();
        if (context == null) {
            return;
        }
        Set<String> reported = new HashSet<>();
        // Only this module's own executors, each refreshing the state it carries itself: a
        // validator several executors (or modules) share holds none of it, so nothing another
        // module owns is ever re-read here (#531; Codex rounds 1, 2, 5 and 6 on #536).
        for (BaseCommandExecutor executor : baseCommandExecutors(context)) {
            Map<String, Supplier<Long>> owned = ConfigBoundCooldownState.sources(executor);
            if (owned.isEmpty()) {
                continue;
            }
            Map<String, Integer> running = ConfigBoundCooldownState.seconds(executor);
            Map<String, Integer> next = new HashMap<>();
            for (Map.Entry<String, Supplier<Long>> source : owned.entrySet()) {
                refreshOne(plugin, report, source.getKey(), source.getValue(), running.get(source.getKey()), next,
                        reported);
            }
            ConfigBoundCooldownState.setSeconds(executor, next);
        }
    }

    /**
     * Re-reads one bound cooldown into {@code next}: the new value when it is valid, otherwise the
     * running one with one WARNING per binding key -- also when the config's own reload failed.
     */
    private static void refreshOne(UltiToolsPlugin plugin, ReloadReport report, String bindingKey, Supplier<Long> source,
                                   Integer before, Map<String, Integer> next, Set<String> reported) {
        Long seconds;
        try {
            seconds = source.get();
        } catch (ConfigBindings.ReloadFailedException failed) {
            ErrorCode code = Diagnostic.findIn(failed).map(Diagnostic::code).orElse(ErrorCode.CONFIG_LOAD_FAILED);
            keepRunning(plugin, report, bindingKey, before, next, reported, failed.reportReason(), code);
            return;
        }
        if (!ConfigBindings.isValidCooldownSeconds(seconds)) {
            keepRunning(plugin, report, bindingKey, before, next, reported,
                    ConfigBindings.reloadReason(CONFIG_BINDING_COOLDOWN_INVALID, Arg.string("value", String.valueOf(seconds)),
                            Arg.text("rule", Text.of(CONFIG_BINDING_COOLDOWN_RULE, Arg.number("max", Integer.MAX_VALUE)))),
                    ErrorCode.CONFIG_VALIDATION_FAILED);
            return;
        }
        int value = seconds.intValue();
        next.put(bindingKey, value);
        if (before != null && before != value && reported.add(bindingKey)) {
            Bukkit.getLogger().log(Level.INFO, String.format(
                    "[UltiTools-API] %s: config-bound @CmdCD %s is now %ds (was %ds); cooldowns already running keep "
                            + "their end time", plugin.getPluginName(), describeBindingKey(bindingKey), value, before));
        }
    }

    private static void keepRunning(UltiToolsPlugin plugin, ReloadReport report, String bindingKey, Integer before,
                                    Map<String, Integer> next, Set<String> reported, String reportWhy, ErrorCode code) {
        if (before != null) {
            next.put(bindingKey, before);
        }
        if (reported.add(bindingKey)) {
            Bukkit.getLogger().log(Level.WARNING, new Diagnostic(code, ConfigBindings.reloadReason(
                    CONFIG_BINDING_COOLDOWN_NOT_UPDATED_WARNING,
                    Arg.string("module", String.valueOf(plugin.getPluginName())),
                    Arg.string("binding", describeBindingKey(bindingKey)), Arg.string("reason", String.valueOf(reportWhy)),
                    Arg.number("seconds", before == null ? 0 : before))).render());
            // #595: one reason per binding key, like the warning.
            report.partial(ConfigBindings.reloadReason(CONFIG_BINDING_COOLDOWN_KEPT,
                    Arg.string("binding", describeBindingKey(bindingKey)), Arg.string("reason", String.valueOf(reportWhy)),
                    Arg.number("seconds", before == null ? 0 : before)));
        }
    }

    /** Renders {@code com.example.EssentialsConfig#features.wild.cooldown} as {@code EssentialsConfig key 'features.wild.cooldown'}. */
    private static String describeBindingKey(String bindingKey) {
        int hash = bindingKey.indexOf('#');
        String className = bindingKey.substring(0, hash);
        return className.substring(className.lastIndexOf('.') + 1) + " key '" + bindingKey.substring(hash + 1) + "'";
    }

    /**
     * Load-time check of a module's config-bound {@code @Scheduled} and {@code @CmdCD}
     * declarations (#531), run right after {@link #validateCommandExecutorContracts} and before
     * any Bukkit side effect, so a refusal is module-granular in exactly the same way.
     * <p>
     * Refuses the module when it uses any binding while declaring a {@code plugin.yml}
     * {@code api-version} below 630; when a binding names a config class not registered exactly
     * once for it, a key that matches no {@code @ConfigEntry} path, a field that is not an
     * {@code int}, {@code long}, {@code Integer} or {@code Long}, a key without a config class or a
     * config class without a key, or sets the annotation literal as well as the key; when a bound
     * value is out of range (a period or delay below 1 second or above the ceiling, a cooldown
     * below 0 or above {@link Integer#MAX_VALUE}, or {@code null}); when the bound config's own load
     * did not complete (for example, a failed write-back), so its values were never validated.
     * Resolves every bound {@code @CmdCD} once and, only when every executor resolved, stores its
     * value and load-time source on the executor itself -- its exact owner -- through
     * {@link ConfigBoundCooldownState}; no {@code CooldownValidator} holds any of it.
     *
     * @param plugin        the module being assembled
     * @param pluginContext its just-refreshed container
     * @throws PluginModuleException for a binding that cannot work
     * @throws com.ultikits.ultitools.exceptions.ConfigurationException for an out-of-range value
     */
    static void validateConfigBindings(UltiToolsPlugin plugin, SimpleContainer pluginContext) {
        List<BaseCommandExecutor> executors = baseCommandExecutors(pluginContext);
        String firstBinding = firstBinding(pluginContext.getSingletonValues(), executors);
        if (firstBinding == null) {
            return;
        }
        ConfigBindings.checkApiVersionFloor(plugin, firstBinding);
        for (Object bean : pluginContext.getSingletonValues()) {
            TaskManager.validateConfigBindings(plugin, bean);
        }
        // Resolve every executor first and publish only when all of them resolved, so a module
        // refused here leaves no state behind anywhere; the state is the executor's own in any
        // case, so it never reaches a validator another executor or module shares.
        Map<BaseCommandExecutor, Map<String, Integer>> resolvedByExecutor = new IdentityHashMap<>();
        Map<BaseCommandExecutor, Map<String, Supplier<Long>>> sourcesByExecutor = new IdentityHashMap<>();
        for (BaseCommandExecutor executor : executors) {
            Map<String, Integer> resolved = new HashMap<>();
            Map<String, Supplier<Long>> sources = new HashMap<>();
            resolveCooldownBindings(plugin, executor, resolved, sources);
            resolvedByExecutor.put(executor, resolved);
            sourcesByExecutor.put(executor, sources);
        }
        for (BaseCommandExecutor executor : executors) {
            ConfigBoundCooldownState.setSeconds(executor, resolvedByExecutor.get(executor));
            ConfigBoundCooldownState.setSources(executor, sourcesByExecutor.get(executor));
        }
    }

    /** @return the first config-bound declaration in the container, for messages, or {@code null} */
    private static String firstBinding(java.util.Collection<Object> beans, List<BaseCommandExecutor> executors) {
        for (Object bean : beans) {
            String bound = TaskManager.firstBoundMethod(bean);
            if (bound != null) {
                return bound;
            }
        }
        for (BaseCommandExecutor executor : executors) {
            for (Map.Entry<String, CmdCD> declared : cooldownDeclarations(executor)) {
                if (ConfigBindings.isBound(declared.getValue())) {
                    return declared.getKey();
                }
            }
        }
        return null;
    }

    /**
     * Refuses config-bound {@code @Scheduled}/{@code @CmdCD} declarations in an external plugin's
     * container, which has no module config registry to bind against (#531). Run before any
     * Bukkit side effect.
     *
     * @param context an external plugin's just-refreshed container
     * @throws PluginModuleException naming the first bound declaration found
     */
    static void refuseConfigBindingsOutsideModules(SimpleContainer context) {
        for (Object bean : context.getSingletonValues()) {
            TaskManager.refuseConfigBindings(bean);
        }
        for (BaseCommandExecutor executor : baseCommandExecutors(context)) {
            for (Map.Entry<String, CmdCD> declared : cooldownDeclarations(executor)) {
                if (ConfigBindings.isBound(declared.getValue())) {
                    throw new PluginModuleException(ErrorCode.CONFIG_ERROR, "Invalid config binding on "
                            + declared.getKey() + ": a config-bound @CmdCD is supported only in an UltiTools "
                            + "module; external plugins have no module config registry");
                }
            }
        }
    }

    private static List<BaseCommandExecutor> baseCommandExecutors(SimpleContainer context) {
        List<BaseCommandExecutor> executors = new ArrayList<>();
        for (String beanName : context.getBeanNamesForType(BaseCommandExecutor.class)) {
            BaseCommandExecutor commandExecutor = context.getBean(beanName, BaseCommandExecutor.class);
            if (commandExecutor != null && !context.isTestStandIn(commandExecutor)) {
                executors.add(commandExecutor);
            }
        }
        return executors;
    }

    /**
     * Every {@code @CmdCD} the executor's validator can meet, each paired with a display owner for
     * messages: the class-level annotation, and for each {@code @CmdMapping} method the annotation
     * {@code CooldownValidator} itself resolves (most-derived-wins), in the same way.
     * <p>
     * A list, not a map keyed by the owner: an owner string is for messages only, and keying by it
     * let one declaration replace another whenever two owners rendered alike -- overloads sharing a
     * name (Codex round 2 on #536), then overloads whose parameter types share a simple name (round
     * 4). With no key there is nothing to collide; a binding key declared twice is resolved once by
     * the callers.
     */
    private static List<Map.Entry<String, CmdCD>> cooldownDeclarations(BaseCommandExecutor executor) {
        Class<?> executorClass = executor.getClass();
        String executorName = ProxyFactory.unwrap(executorClass).getSimpleName();
        List<Map.Entry<String, CmdCD>> declarations = new ArrayList<>();
        CmdCD classLevel = ProxyFactory.unwrap(executorClass).getAnnotation(CmdCD.class);
        if (classLevel != null) {
            declarations.add(new AbstractMap.SimpleImmutableEntry<>(executorName, classLevel));
        }
        for (Method method : ReflectionUtil.getAllMethods(executorClass)) {
            if (!method.isAnnotationPresent(CmdMapping.class)) {
                continue;
            }
            CmdCD resolved = ReflectionUtil.resolveMethodOrClassAnnotation(method, executorClass, CmdCD.class);
            if (resolved != null) {
                declarations.add(new AbstractMap.SimpleImmutableEntry<>(
                        executorName + "." + method.getName() + parameterList(method), resolved));
            }
        }
        return declarations;
    }

    /** {@code (Player, String)} -- simple parameter type names, for a readable message owner. */
    private static String parameterList(Method method) {
        StringBuilder list = new StringBuilder("(");
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            list.append(i == 0 ? "" : ", ").append(types[i].getSimpleName());
        }
        return list.append(')').toString();
    }

    /**
     * Resolves every bound {@code @CmdCD} of {@code executor} once, at load: shape, key, field,
     * and range (an out-of-range value refuses the module).
     *
     * @param resolved receives seconds keyed by {@link CooldownValidator#bindingKey(CmdCD)}
     * @param sources  receives the load-time value source for each binding key
     */
    private static void resolveCooldownBindings(UltiToolsPlugin plugin, BaseCommandExecutor executor,
                                                Map<String, Integer> resolved, Map<String, Supplier<Long>> sources) {
        for (Map.Entry<String, CmdCD> declared : cooldownDeclarations(executor)) {
            CmdCD cmdCD = declared.getValue();
            if (!ConfigBindings.isBound(cmdCD)) {
                continue;
            }
            String owner = declared.getKey();
            ConfigBindings.checkShape(owner, cmdCD);
            String bindingKey = CooldownValidator.bindingKey(cmdCD);
            if (resolved.containsKey(bindingKey)) {
                continue;
            }
            ConfigBindings.Source source = ConfigBindings.resolve(plugin, owner, cmdCD.config(), cmdCD.key());
            Long seconds = source.readSeconds();
            if (!ConfigBindings.isValidCooldownSeconds(seconds)) {
                throw ConfigBindings.invalidValueAtLoad(plugin, owner, source, seconds, ConfigBindings.COOLDOWN_RULE);
            }
            source.enforceOnPanelWrites(ConfigBindings.COOLDOWN_RULE, ConfigBindings::isValidCooldownSeconds);
            resolved.put(bindingKey, seconds.intValue());
            sources.put(bindingKey, source.reloadSource());
        }
    }

    /**
     * Reload all plugins. This operation only reload plugin configuration.
     * <p>
     * Since 6.3.0 each module is reloaded in isolation (#509): a module whose reload throws is
     * logged by its own {@code reloadSelf()}, the remaining modules are still reloaded, and the
     * closing summary names every module that failed instead of an unconditional "all reloaded".
     * See {@link #reloadAllAndReport()}.
     */
    public void reload() {
        reloadAllAndReport();
    }

    /**
     * Reloads every loaded module, each isolated from the others' failures, then logs the summary
     * headlines and returns the complete summary (#509). Each partial module logs its own detail
     * once; {@code /ul reload} also sends that detail to independent senders. The summary
     * also lists every module whose reload hook reported parts that did not reload, with those
     * parts (#529).
     * <p>
     * A module whose reload throws has already logged a failure line naming itself and its cause;
     * it is counted as failed and the next module is reloaded. The isolation is {@link #close()}'s:
     * every {@code Exception} or {@code Error} one module throws is that module's failure, including
     * a {@code StackOverflowError} from a recursive hook.
     *
     * @return the complete localized summary, headlines first and partial module details after them
     * @since 6.3.0
     */
    @ApiStatus.Internal
    public List<String> reloadAllAndReport() {
        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] Reloading all plugins...");
        List<UltiToolsPlugin> modules = new ArrayList<>(pluginList);
        List<String> failed = new ArrayList<>();
        List<String> partialLines = new ArrayList<>();
        for (UltiToolsPlugin plugin : modules) {
            try {
                ReloadReport report = plugin.reloadWithReport();
                if (report.isPartial()) {
                    partialLines.add(FrameworkMessages.plain(RELOAD_PARTIAL,
                            Arg.string("module", String.valueOf(plugin.getPluginName())),
                            Arg.string("reasons", String.join("; ", report.getPartialReasons()))));
                }
            } catch (Exception | Error e) {
                // reloadSelf() has already logged the failure line naming the module, with its
                // stack trace; the summary below names it again for the operator. Same policy as
                // close(): nothing one module throws stops the modules after it.
                failed.add(plugin.getPluginName());
            }
        }
        ReloadSummary summary = new ReloadSummary();
        if (!failed.isEmpty()) {
            summary.add(FrameworkMessages.plain(RELOAD_SUMMARY_FAILED,
                    Arg.number("failed", failed.size()), Arg.number("total", modules.size()),
                    Arg.string("modules", String.join(", ", failed))));
            if (!partialLines.isEmpty()) {
                summary.add(FrameworkMessages.plain(RELOAD_SUMMARY_MIXED_PARTIAL, Arg.number("partial", partialLines.size())));
            }
        } else if (!partialLines.isEmpty()) {
            summary.add(FrameworkMessages.plain(RELOAD_SUMMARY_PARTIAL,
                    Arg.number("total", modules.size()), Arg.number("partial", partialLines.size())));
        } else {
            summary.add(FrameworkMessages.plain(RELOAD_SUMMARY_ALL, Arg.number("total", modules.size())));
        }
        summary.headlineCount = summary.size();
        Level summaryLevel = failed.isEmpty() && partialLines.isEmpty() ? Level.INFO : Level.WARNING;
        for (String line : summary) {
            Bukkit.getLogger().log(summaryLevel, "[UltiTools-API] " + line);
        }
        Bukkit.getLogger().log(
                Level.WARNING,
                "[UltiTools-API] This operation is only used for reloading plugin configuration. If (un)installing, please restart the server!"
        );
        // Keep every detail for callers, without logging the module's partial summary again (#665).
        summary.addAll(partialLines);
        return summary;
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
     * absent, logging a misleading "skipped class...built against an older API" SEVERE line for a
     * module that was never actually built against an older API. See the framework issue this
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
    private Class<? extends UltiToolsPlugin> loadPluginMainClass(ClassLoader classLoader, File pluginJar) { // NOPMD - classLoader used implicitly by Class.forName
        // Validate jar file security
        if (!SecurityPolicy.isValidModuleJar(pluginJar)) {
            Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_JAR_INVALID,
                    "Module JAR '" + pluginJar.getName() + "' failed validation; refusing to load.").render());
            return null;
        }

        ModuleJarAdmission.Entry admission = moduleJarAdmission.inspect(pluginJar);
        PluginYmlReader.PluginYmlInfo ymlInfo = admission.getMetadata();
        String mainClassName = ymlInfo.getMain();
        if (mainClassName == null || mainClassName.trim().isEmpty()) {
            Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                    "Module '" + pluginJar.getName() + "' has no readable plugin.yml, "
                            + "or its plugin.yml has no 'main:' entry -- refusing to load.").render());
            return null;
        }
        // #516: kept per main class, whether or not the class loads, so an uninstall can find every
        // JAR that declares a loaded module -- the loader's own read, not a second scan.
        moduleJarIndex.record(mainClassName, pluginJar);
        if (!admission.isApiAllowed()) {
            UltiTools framework = UltiTools.getInstance();
            String frameworkVersion = framework.getDescription().getVersion();
            if (admission.getApiLevel() == null) {
                String raw = ymlInfo.getApiVersion();
                Text read = raw == null ? Text.of(MODULE_API_VERSION_UNREADABLE) : Text.plain("'" + raw + "'");
                Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_API_LEVEL_INVALID,
                        FrameworkMessages.plain(MODULE_API_VERSION_INVALID,
                                Arg.string("module", pluginJar.getName()), Arg.text("read", read),
                                Arg.string("framework_version", String.valueOf(frameworkVersion)),
                                Arg.number("min_level", ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL))).render());
            } else {
                Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_API_LEVEL_TOO_LOW,
                        FrameworkMessages.plain(MODULE_API_VERSION_TOO_LOW,
                                Arg.string("module", pluginJar.getName()), Arg.number("level", admission.getApiLevel()),
                                Arg.number("min_level", ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL),
                                Arg.string("framework_version", String.valueOf(frameworkVersion)))).render());
            }
            return null;
        }

        if (admission.getBootstrapFailure() != null) {
            Bukkit.getLogger().log(Level.SEVERE, "[UltiTools-API] " + FrameworkMessages.plain(MODULE_BOOTSTRAP_FAILED, Arg.string("module", pluginJar.getName())));
            return null;
        }

        try {
            // Validate the main class name format, then check the module hierarchy below.
            // Do not use loadPluginClass: its com.ultikits. prefix check would reject third-party modules.
            Class<?> aClass = ClassLoaderUtils.loadClass(mainClassName);
            if (!UltiToolsPlugin.class.isAssignableFrom(aClass)
                    || aClass.isInterface()
                    || Modifier.isAbstract(aClass.getModifiers())) {
                Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_MAIN_TYPE_INVALID,
                        "Module '" + pluginJar.getName() + "' declares main: '" + mainClassName
                                + "' in plugin.yml, but that class is not a concrete UltiToolsPlugin -- refusing to load.")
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
            File actualJarFile = resolveOwnJarFile(aClass);
            if (actualJarFile != null && !canonicalPath(actualJarFile).equals(canonicalPath(pluginJar))) {
                if (isDuplicateCopy(pluginJar, actualJarFile, mainClassName)) {
                    // UltiTools-Dev-Doc#96: another copy of the same module -- the JAR the class
                    // came from declares this very main: too. It is still not loaded twice, and it
                    // is reported once for every copy together after the scan
                    // (warnOnDuplicateModuleJars), not here once per copy.
                    moduleJarIndex.record(mainClassName, actualJarFile);
                    moduleJarIndex.recordSupplier(mainClassName, actualJarFile);
                    // Not a refusal: the load summary does not count it as failed (18-41).
                    duplicateCopiesSkipped++;
                    Bukkit.getLogger().log(Level.FINE, "[UltiTools-API] Module '" + pluginJar.getName()
                            + "' is another copy of " + mainClassName + ", whose classes load from '"
                            + actualJarFile.getName() + "'");
                    return null;
                }
                Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_MAIN_CLASS_FOREIGN,
                        "Module '" + pluginJar.getName() + "' declares main: '" + mainClassName
                                + "', but that class belongs to a different module JAR ('" + actualJarFile.getName()
                                + "') -- refusing to load.").render());
                return null;
            }
            if (actualJarFile != null) {
                moduleJarIndex.recordSupplier(mainClassName, actualJarFile);
            }
            return aClass.asSubclass(UltiToolsPlugin.class);
        } catch (ClassNotFoundException | LinkageError e) {
            Throwable frameworkFailure = frameworkLinkageFailure(e);
            if (frameworkFailure != null) {
                // The usual cause of this branch on a real server: the operator upgraded the
                // framework but not the module (or, less often, installed a module newer than the
                // framework). One plain line says what happened and what to do; the stack trace
                // tells an operator nothing more, so it moves to FINE. Carrying no Throwable at
                // SEVERE also keeps SystemLogHandler from filing this as a framework error report
                // -- the defect is a version mismatch, not a framework fault.
                Bukkit.getLogger().log(Level.SEVERE,
                        new Diagnostic(ErrorCode.MODULE_API_LINKAGE_MISMATCH,
                                frameworkApiMismatchRefusal(pluginJar, ymlInfo, mainClassName, frameworkFailure)).render());
                Bukkit.getLogger().log(Level.FINE,
                    "[UltiTools-API] Linkage failure behind the refusal of module '" + pluginJar.getName() + "'", e);
                return null;
            }
            Bukkit.getLogger().log(Level.SEVERE, Diagnostic.fromFailure(ErrorCode.MODULE_MAIN_CLASS_UNLOADABLE,
                    "Module '" + pluginJar.getName() + "' declares main: '" + mainClassName
                            + "' in plugin.yml, but it could not be loaded", e).render(), e);
            return null;
        } catch (SecurityException e) {
            // Name-format validation or the classloader (for example, package sealing) can reject the class.
            ErrorCode fallback = ClassLoaderUtils.isValidClassName(mainClassName)
                    ? ErrorCode.MODULE_MAIN_CLASS_UNLOADABLE : ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING;
            Bukkit.getLogger().log(Level.WARNING, Diagnostic.fromFailure(fallback,
                    "Class loading rejected declared main class '" + mainClassName
                            + "' in plugin.yml for module '" + pluginJar.getName() + "'", e).render());
            return null;
        }
    }

    /** The framework's own package, in both the dotted and the internal (slash) spelling. */
    private static final String FRAMEWORK_PACKAGE = "com.ultikits.ultitools.";
    private static final String FRAMEWORK_PACKAGE_INTERNAL = "com/ultikits/ultitools/";

    /**
     * Decides whether a failure to load a module's declared main class means the module was built
     * against a different UltiTools-API than the one installed -- usually an older one, the case an
     * operator meets after upgrading the framework but not the module (6.3.0 made
     * {@code UltiToolsPlugin.unregisterSelf()} and {@code reloadSelf()} final, and every released
     * module overrides at least the first). The failure alone cannot say which side is older;
     * {@link #frameworkApiMismatchRefusal} decides that from the module's declared
     * {@code api-version}.
     * <p>
     * Two families qualify, and each only when the failure names a type in the framework package
     * {@code com.ultikits.ultitools}:
     * <ul>
     *   <li>{@link IncompatibleClassChangeError} and its subclasses ({@link NoSuchMethodError},
     *   {@link NoSuchFieldError}, {@link AbstractMethodError}, {@link IllegalAccessError},
     *   {@link InstantiationError}). The JVM throws these when a class was compiled against a
     *   different version of another class than the one present at run time -- a method made final
     *   (the "overrides final method" case), a member removed or narrowed, a method made abstract.
     *   They are the definition of a binary-incompatible API change; when the type they name is a
     *   framework type, the module was compiled against a different framework. A NoSuchMethodError
     *   naming a Bukkit or library member is the same defect against that other API, and blaming
     *   the framework would send the operator to replace the wrong thing.</li>
     *   <li>A missing class: {@link NoClassDefFoundError}, or {@link ClassNotFoundException}
     *   anywhere in the cause chain, whose missing class is a framework class (a class this release
     *   removed). A missing third-party class -- an absent optional plugin, an unshaded library -- is
     *   a different defect with a different fix, so it is not attributed to the framework's age. A
     *   JAR whose declared main class is itself absent names the module's own class, so it does not
     *   qualify either. A {@code NoClassDefFoundError} reading "Could not initialize class ..."
     *   reports a failed static initializer, not a missing class, so its own message never
     *   qualifies.</li>
     * </ul>
     * The cause chain is walked (up to eight levels), so a wrapper never qualifies by itself but
     * its causes are judged by the same rules: a "Could not initialize class" error or an
     * {@link ExceptionInInitializerError} whose underlying cause is a qualifying failure -- a static
     * initializer that died on a removed framework class -- does qualify, because that is the same
     * version mismatch. One whose cause is anything else keeps the generic refusal, as do
     * {@link VerifyError} and {@link ClassFormatError} (a corrupt or hand-made class file) and
     * {@link UnsupportedClassVersionError} (built for a NEWER Java, the opposite remedy).
     * <p>
     * The entity scan's per-module summary in {@link ModuleScanDiagnostics} can also report this
     * cause in the same words ({@link ModuleScanDiagnostics#OLDER_API_CAUSE}). That summary covers any class skipped
     * during the scan and therefore says "usually"; this method accepts only failures that name the
     * framework, because here the module is refused outright and the line tells the operator what
     * to replace.
     *
     * @param failure the exception caught while loading the declared main class
     * @return the link of the cause chain that names a framework type the module was compiled
     *         against -- the one the refusal quotes -- or {@code null} when none does
     */
    static Throwable frameworkLinkageFailure(Throwable failure) {
        int depth = 0;
        for (Throwable t = failure; t != null && depth < 8; t = t.getCause(), depth++) {
            String message = t.getMessage();
            if (message == null) {
                continue;
            }
            if (t instanceof IncompatibleClassChangeError) {
                if (message.contains(FRAMEWORK_PACKAGE) || message.contains(FRAMEWORK_PACKAGE_INTERNAL)) {
                    return t;
                }
            } else if (t instanceof NoClassDefFoundError || t instanceof ClassNotFoundException) {
                // The message is the bare missing class name; anything with a space is a sentence
                // ("Could not initialize class ...", "Failed to load class: ...") and is not a name.
                String missing = message.trim().replace('/', '.');
                if (missing.indexOf(' ') < 0 && missing.startsWith(FRAMEWORK_PACKAGE)) {
                    return t;
                }
            }
        }
        return null;
    }

    /**
     * The one SEVERE line for a module refused by {@link #frameworkLinkageFailure}: which JAR, what
     * it declares itself to be (only the keys its plugin.yml declares), why it cannot load, and the
     * JVM's own message for whoever investigates further.
     * <p>
     * The direction of the advice comes from the same comparison {@link #isUltiToolsVersionCompatible}
     * applies after instantiation ({@link #requiresNewerFramework}): a module whose declared
     * {@code api-version} is above the installed framework's was built for a newer UltiTools-API,
     * so the occurrence identifies the installed and required levels. In every other case -- an {@code api-version} equal
     * to or below the framework's, an absent or non-integer {@code api-version}, or a framework level
     * that cannot be read -- no comparison says otherwise, and the line keeps the older-module
     * wording, the cause in practice (an operator upgrading the framework but not the module).
     */
    private static String frameworkApiMismatchRefusal(File pluginJar, PluginYmlReader.PluginYmlInfo ymlInfo,
            String mainClassName, Throwable failure) {
        List<String> declared = new ArrayList<>();
        if (ymlInfo.getVersion() != null && !ymlInfo.getVersion().trim().isEmpty()) {
            declared.add("version " + ymlInfo.getVersion().trim());
        }
        if (ymlInfo.getApiVersion() != null && !ymlInfo.getApiVersion().trim().isEmpty()) {
            declared.add("api-version " + ymlInfo.getApiVersion().trim());
        }
        String identity = declared.isEmpty() ? "" : " (" + String.join(", ", declared) + ")";
        Integer moduleLevel = parseDeclaredApiVersion(ymlInfo.getApiVersion());
        Integer frameworkLevel = installedFrameworkApiVersion();
        if (moduleLevel != null && frameworkLevel != null && requiresNewerFramework(moduleLevel, frameworkLevel)) {
            return "Module '" + pluginJar.getName() + "'" + identity + " declares main: '"
                    + mainClassName + "', but it requires a newer UltiTools-API (api-version " + moduleLevel
                    + "; the installed UltiTools-API is at api-version " + frameworkLevel
                    + ") -- refusing to load. Cause: " + failure.getClass().getName() + ": " + failure.getMessage();
        }
        return "Module '" + pluginJar.getName() + "'" + identity + " declares main: '"
                + mainClassName + "', but it was " + ModuleScanDiagnostics.OLDER_API_CAUSE
                + " and is not compatible with this one -- refusing to load. Cause: "
                + failure.getClass().getName() + ": " + failure.getMessage();
    }

    /**
     * Whether a module declaring {@code moduleApiVersion} needs a newer framework than one at
     * {@code frameworkApiVersion}. The single definition of that comparison: both the post-load
     * gate {@link #isUltiToolsVersionCompatible} and the load-failure wording use it.
     */
    static boolean requiresNewerFramework(int moduleApiVersion, int frameworkApiVersion) {
        return moduleApiVersion > frameworkApiVersion;
    }

    /** A plugin.yml {@code api-version} as an integer API level, or {@code null} when absent or not an integer. */
    private static Integer parseDeclaredApiVersion(String raw) {
        if (raw == null) {
            return null;
        }
        try {
            return Integer.valueOf(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The installed framework's API level, or {@code null} when it cannot be read (no env.yml, malformed version). */
    private static Integer installedFrameworkApiVersion() {
        try {
            return UltiTools.getPluginVersion();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Scans a plugin's own JAR for classes carrying {@code @Table}. This pass visits every entry
     * so a truncated result never makes a legitimate entity look unowned -- under D-15's
     * fail-closed rule that would refuse a module that did nothing wrong. Its own 1,000-class cap
     * (below) is reported, not enforced: crossing it produces one WARNING naming the jar and the
     * count, and the scan continues to the end of the jar regardless.
     * <p>
     * <b>Independent of {@link #loadPluginMainClass}</b> (plan 17-30): that method no longer scans
     * the jar at all -- it loads exactly the one class {@code plugin.yml}'s {@code main:} key
     * names. This method still must load every class in the jar to see whether it carries
     * {@code @Table}, so a class that exists only for an optional soft-dependency plugin (a
     * PlaceholderAPI expansion, say) still fails to link here, on a server where that optional
     * plugin is absent, and is still recorded as one "skipped class" the same way it always was --
     * plan 17-30 removes the main-class-discovery instance of that noise, not this one. A module
     * whose only jar-wide scan is this one may still log a "skipped N class(es)...built against an
     * older API" SEVERE line for a class that has nothing to do with age; narrowing that further
     * needs a decision on whether an entity scan may also skip classes outside a declared scan
     * root, which plan 17-30 does not make.
     *
     * @param pluginJar the module's or external plugin's own jar file
     * @param owner the class loader of the owner of the jar
     * @return every {@code @Table}-annotated class found, never null
     */
    private Set<Class<?>> scanEntitiesInJar(File pluginJar, ClassLoader owner) {
        Set<Class<?>> entities = new HashSet<>();
        if (pluginJar == null || !pluginJar.isFile()) {
            return entities;
        }
        // UltiEconomy#20: read directly from the jar, not from any already-loaded plugin
        // instance -- scanEntitiesInJar runs during module discovery, the same "no instance yet"
        // constraint PluginYmlReader.readFromJarFile's own javadoc describes for loadPluginMainClass.
        List<String> softDepend = PluginYmlReader.readFromJarFile(pluginJar).getSoftDepend();
        try (JarFile jarFile = new JarFile(pluginJar)) {
            Enumeration<JarEntry> entryEnumeration = jarFile.entries();
            Set<String> scannedClasses = new HashSet<>();
            boolean warnedOverCap = false;

            while (entryEnumeration.hasMoreElements()) {
                JarEntry entry = entryEnumeration.nextElement();
                String className = classNameForEntityScan(entry);
                if (className == null || !scannedClasses.add(className)) {
                    continue;
                }

                if (!warnedOverCap && scannedClasses.size() > 1000) {
                    warnedOverCap = true;
                    Bukkit.getLogger().log(Level.WARNING,
                        "[UltiTools-API] Entity scan of " + pluginJar.getName() + " has passed 1000 "
                            + "classes -- the scan continues to completion (the cap is reported here, "
                            + "not enforced, so no entity is silently dropped).");
                }

                resolveEntityClass(className, pluginJar.getName(), softDepend, owner).ifPresent(entities::add);
            }
        } catch (IOException | LinkageError | RuntimeException e) {
            Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_JAR_ENTITY_SCAN_FAILED,
                    "Failed to scan module JAR '" + pluginJar.getName() + "' for entities: " + e.getMessage())
                    .render(), e);
        } finally {
            // D-19: fires after the entity scan loop finishes, whether it completed normally or
            // the jar itself could not be read -- exactly once per call, naming pluginJar as the
            // module.
            ModuleScanDiagnostics.emitSummary(pluginJar.getName());
        }
        return entities;
    }

    private Set<Class<?>> scanEntitiesInDirectory(String pluginName, Class<? extends UltiToolsPlugin> entryPoint) {
        Path directory = CodeSourceLocations.directoryOf(entryPoint);
        if (directory == null) {
            return Set.of();
        }
        Set<Class<?>> entities = new HashSet<>();
        List<String> softDepend = PluginYmlReader.read(entryPoint).getSoftDepend();
        ClassLoader owner = entryPoint.getClassLoader();
        try {
            Set<String> scanned = new HashSet<>();
            for (String basePackage : getPluginScanPackages(entryPoint)) {
                Path subtree = CodeSourceLocations.packageDirectory(directory, basePackage);
                if (subtree == null || !Files.isDirectory(subtree)) {
                    continue;
                }
                try (var classNames = CodeSourceLocations.classNamesInDirectory(directory, subtree)) {
                    classNames.filter(scanned::add)
                            .map(name -> resolveEntityClass(name, pluginName, softDepend, owner))
                            .flatMap(Optional::stream)
                            .filter(entity -> CodeSourceLocations.isDefinedInDirectory(entity, directory))
                            .forEach(entities::add);
                }
            }
        } catch (IOException | LinkageError | RuntimeException e) {
            Bukkit.getLogger().log(Level.SEVERE,
                    "[UltiTools-API] Failed to scan class directory for entities: " + pluginName, e);
        } finally {
            ModuleScanDiagnostics.emitSummary(pluginName);
        }
        return entities;
    }

    /**
     * Converts one {@code JarEntry} from {@link #scanEntitiesInJar} into a dotted class name,
     * or {@code null} for a package descriptor ({@code package-info.class}), a module descriptor
     * ({@code module-info.class}), a non-class file, or an entry whose name contains {@code META-INF}.
     *
     * @param entry the jar entry under inspection
     * @return the dotted class name, or null to skip the entry
     */
    private static String classNameForEntityScan(JarEntry entry) {
        if (!CodeSourceLocations.isCandidateClassFile(entry.getName()) || entry.getName().contains("META-INF")) {
            return null;
        }
        return entry
                .getName()
                .replace('/', '.')
                .replace(".class", "");
    }

    /**
     * Loads {@code className} and returns it wrapped in an {@code Optional} when it carries
     * {@code @Table}, for {@link #scanEntitiesInJar}'s per-entry step. Never throws: a class that
     * cannot be loaded, or is loaded but is not an entity, both resolve to {@code Optional.empty()}.
     *
     * @param className  the dotted class name to load
     * @param moduleName the D-19 diagnostic identifier for the enclosing {@link
     *                   #scanEntitiesInJar}'s jar, threaded through so this method's own catch
     *                   block can accumulate into the correct module
     * @param softDepend the scanning module's own declared {@code plugin.yml} {@code softdepend:}
     *                   list (UltiEconomy#20); may be empty, never {@code null}
     * @param owner the loader to use when resolving the class name
     * @return the loaded class if it is a {@code @Table} entity, otherwise empty
     */
    private static Optional<Class<?>> resolveEntityClass(
            String className, String moduleName, List<String> softDepend, ClassLoader owner) {
        try {
            Class<?> aClass = ClassLoaderUtils.loadClass(className, owner);
            if (aClass.isAnnotationPresent(Table.class)) {
                return Optional.of(aClass);
            }
        } catch (ClassNotFoundException | LinkageError e) {
            if (isAbsentSoftDependClasspathGap(e, softDepend)) {
                // UltiEconomy#20: className exists only to integrate with an optional
                // plugin the module itself declared as softdepend: -- Bukkit's own softdepend:
                // contract is "this plugin may be absent; the dependent must tolerate it", so this
                // is not the "module was built against an older UltiTools-API version" signal
                // ModuleScanDiagnostics' SEVERE summary exists to report. Deliberately excluded
                // from that accumulator entirely, not merely logged twice.
                Bukkit.getLogger().log(Level.FINE,
                    "[UltiTools-API] Skipped class during entity scan (declared soft-dependency "
                        + "plugin is absent or disabled): " + className + " - " + e.getMessage());
            } else {
                // D-19: also accumulated for scanEntitiesInJar's one-SEVERE-per-module summary --
                // skip-and-continue itself is unchanged.
                ModuleScanDiagnostics.recordSkippedClass(moduleName, className, e);
                Bukkit.getLogger().log(Level.FINE,
                    "[UltiTools-API] Could not load class during entity scan: " + className + " - " + e.getMessage());
            }
        } catch (SecurityException e) {
            // This includes malformed entry names and classloader rejections such as package sealing.
            Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.MODULE_CLASSES_SKIPPED,
                    "Module JAR '" + moduleName + "' skipped entity class '" + className
                            + "' after a class loading rejection: " + e.getMessage()).render());
        }
        return Optional.empty();
    }

    /**
     * UltiEconomy#20: decides whether {@code failure}, caught while loading a class during
     * a module's entity scan, is fully explained by an optional integration the module itself
     * declared -- a class whose declared type hierarchy references a plugin API type, where that
     * plugin (a) is named in the module's own {@code plugin.yml} {@code softdepend:} list and (b)
     * is not currently installed, or installed but not enabled, on this server.
     * <p>
     * Bukkit's own {@code softdepend:} contract is precisely "this plugin may legitimately be
     * absent; the dependent must tolerate it" (see {@code PluginDescriptionFile#getSoftDepend()});
     * Spring Boot's {@code @ConditionalOnClass}/{@code ClassUtils#isPresent(String, ClassLoader)}
     * treats an optional integration class's absence the same way -- a routing condition, not a
     * defect. Neither precedent attributes an arbitrary missing-class failure to a specific
     * optional dependency by guessing at a hardcoded package-name convention, and this method does
     * not either -- that kind of fragile string-matching heuristic is exactly what GEN-07 removed
     * from {@code SecurityPolicy}. Instead this only ever downgrades a failure when ALL of:
     * <ol>
     *   <li>{@code failure} is specifically a {@link NoClassDefFoundError} naming a well-formed
     *   internal class name -- the scanned class itself WAS found (physically present in this
     *   module's own jar) and failed only because a type it references could not be found. Codex
     *   review (PR #551, round 1, P2): {@link LinkageError} is a much broader family --
     *   {@link VerifyError}, {@link ClassFormatError}, {@link UnsupportedClassVersionError} and
     *   others all indicate corrupt or incompatible bytecode, not a missing optional type, and
     *   their messages are prose, not a class name -- {@link #extractMissingClassName} would
     *   misparse the first word of that prose as a "missing class", almost certainly fail the
     *   availability check, and silently swallow a genuinely broken module into FINE. Narrowing to
     *   {@link NoClassDefFoundError} (and, inside {@link #extractMissingClassName}, further
     *   rejecting a "wrong name" mismatch message) keeps every other {@link LinkageError} subtype
     *   at SEVERE. A bare {@link ClassNotFoundException} for the scanned class's own name always
     *   means the module's own jar entry could not be loaded at all, never "an optional dependency
     *   is absent", and is never downgraded either;</li>
     *   <li>the module declares at least one plugin under {@code softdepend:};</li>
     *   <li>at least one of those declared plugins is not currently installed, or installed but
     *   not enabled; and</li>
     *   <li>the specific missing type {@code failure} names is not otherwise resolvable through
     *   any OTHER plugin that is currently installed and enabled on this server -- guarding
     *   against misclassifying a class that in fact belongs to something that IS present.</li>
     * </ol>
     * A module that declares no {@code softdepend:} at all, or whose every declared {@code
     * softdepend:} plugin is actually present and enabled, always stays SEVERE via {@link
     * ModuleScanDiagnostics} -- this cannot silently swallow a module's own broken reference merely
     * because it happens to run alongside some unrelated, genuinely-installed optional plugin.
     *
     * @param failure    the exception caught while loading the scanned class
     * @param softDepend the scanning module's own declared {@code softdepend:} list; may be empty,
     *                   never {@code null}
     * @return {@code true} when this failure should be logged at FINE and excluded from the
     *         module's SEVERE skipped-class summary
     */
    private static boolean isAbsentSoftDependClasspathGap(Throwable failure, List<String> softDepend) {
        if (softDepend == null || softDepend.isEmpty() || !(failure instanceof NoClassDefFoundError)) {
            return false;
        }
        String missingClassName = extractMissingClassName(failure);
        if (missingClassName == null || isClassAvailableFromAnyEnabledPlugin(missingClassName)) {
            return false;
        }
        for (String pluginName : softDepend) {
            if (isPluginAbsentOrDisabled(pluginName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param pluginName a name from a module's declared {@code softdepend:} list
     * @return {@code true} if that plugin is not currently installed, or installed but disabled
     */
    private static boolean isPluginAbsentOrDisabled(String pluginName) {
        if (pluginName == null || pluginName.trim().isEmpty()) {
            return false;
        }
        Plugin plugin = Bukkit.getPluginManager().getPlugin(pluginName);
        return plugin == null || !plugin.isEnabled();
    }

    /**
     * A bare JVM internal (slash-separated) binary class name: one or more identifier segments
     * joined by {@code /}, each starting with a letter, {@code _} or {@code $}. Deliberately
     * rejects anything carrying a space, parenthesis or colon -- which is exactly the shape of the
     * JVM-specific " (wrong name: ...)" detail some JVMs append to a {@link NoClassDefFoundError}
     * message for a class/file name mismatch (a jar-content problem, not "a type this class
     * references is absent") and of any non-{@link NoClassDefFoundError} {@link LinkageError}'s
     * prose message (Codex review, PR #551 round 1, P2).
     */
    private static final Pattern INTERNAL_CLASS_NAME_PATTERN =
            Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(?:/[A-Za-z_$][A-Za-z0-9_$]*)*");

    /**
     * Extraction of the internal (dot-qualified) name of the class {@code failure} reports
     * missing -- only for a {@link NoClassDefFoundError} whose message is a well-formed bare
     * internal class name; every other case (a different {@link LinkageError} subtype, a blank
     * message, or a message shaped like the "wrong name" mismatch detail) returns {@code null}
     * rather than guess, per {@link #INTERNAL_CLASS_NAME_PATTERN}'s own javadoc.
     *
     * @param failure the exception caught while loading a scanned class
     * @return the missing class's dotted name, or {@code null} if it cannot be determined
     */
    private static String extractMissingClassName(Throwable failure) {
        if (!(failure instanceof NoClassDefFoundError)) {
            return null;
        }
        String message = failure.getMessage();
        if (message == null) {
            return null;
        }
        String candidate = message.trim();
        if (candidate.isEmpty() || !INTERNAL_CLASS_NAME_PATTERN.matcher(candidate).matches()) {
            return null;
        }
        return candidate.replace('/', '.');
    }

    /**
     * Whether {@code missingClassName} is physically present in any currently installed AND
     * enabled plugin's own jar -- i.e. whether the type a {@link LinkageError} named as missing is,
     * in fact, available somewhere on this server right now. Reads each candidate plugin's own jar
     * entries directly via the nearest plugin code source rather than attempting to load the
     * class through that plugin's own classloader, which would require assuming a specific
     * cross-plugin classloader delegation topology this check has no need to depend on.
     *
     * @param missingClassName the dotted class name reported missing
     * @return {@code true} if some other enabled plugin's own jar carries that class
     */
    private static boolean isClassAvailableFromAnyEnabledPlugin(String missingClassName) {
        String entryName = missingClassName.replace('.', '/') + ".class";
        for (Plugin plugin : Bukkit.getPluginManager().getPlugins()) {
            if (plugin == null || !plugin.isEnabled()) {
                continue;
            }
            File jarFile = resolveJarFile(CodeSourceLocations.findOnSuperclassChain(plugin.getClass()));
            if (jarFile == null) {
                continue;
            }
            try (JarFile jar = new JarFile(jarFile)) {
                if (jar.getJarEntry(entryName) != null) {
                    return true;
                }
            } catch (IOException ignored) {
                // Unreadable jar -- cannot confirm presence via this plugin; try the next one.
            }
        }
        return false;
    }

    /**
     * Best-effort resolution of the jar file {@code aClass} was loaded from, via its {@link
     * java.security.CodeSource}. Never throws; returns {@code null} when the code source is
     * unavailable or does not point at a real jar (e.g. exploded test classes) -- the same
     * "best effort, class-name fallback" posture {@link UltiToolsPlugin#resolveJarFileNameForError()}
     * already uses for the same lookup.
     *
     * @param aClass the class whose jar should be resolved
     * @return the jar file, or null if it cannot be resolved
     */
    private static File resolveOwnJarFile(Class<?> aClass) {
        try {
            java.security.CodeSource src = aClass.getProtectionDomain().getCodeSource();
            return resolveJarFile(src == null ? null : src.getLocation());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static @Nullable File resolveJarFile(@Nullable URL location) {
        if (location == null) {
            return null;
        }
        try {
            File file = new File(location.toURI());
            return file.isFile() && file.getName().endsWith(".jar") ? file : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * Builds the entity set a {@link DataScope} for {@code plugin} should carry (D-19): every
     * {@code @Table} class in the module's own JAR or, for a class directory, in the module's
     * scan packages within that directory. Also includes entities declared via
     * {@code @UltiToolsModule#additionalEntities()}. If neither code source can be resolved,
     * only the declared {@code additionalEntities()} are considered.
     * <p>
     * Takes the plugin's class rather than an instance -- everything this reads (the JAR's own
     * {@code CodeSource} and the class-level {@code @UltiToolsModule} annotation) is a class-level
     * fact, and {@code initializePlugin} already has {@code pluginClass} in hand before the
     * instance exists.
     * <p>
     * Every class named in {@code additionalEntities()} is validated (02-14) before being folded
     * in -- see the private provenance-check method below this one. A plugin can declare an entity
     * that legitimately lives outside its own JAR (D-19's purpose), but not one that structurally
     * belongs to a different, already-known module.
     *
     * @param pluginName  the plugin's own name, for the refusal message and the ownership-conflict
     *                     check
     * @param pluginClass the plugin whose scope is being minted
     * @return the entity set for that plugin's scope
     * @throws PluginModuleException fail-closed, when {@code additionalEntities()} names an entity
     *                                that does not live on this plugin's own classpath (02-14)
     */
    private Set<Class<?>> scanPluginEntities(String pluginName, Class<? extends UltiToolsPlugin> pluginClass) {
        Set<Class<?>> entities = new HashSet<>();
        File jarFile = resolveOwnJarFile(pluginClass);
        if (jarFile != null) {
            entities.addAll(scanEntitiesInJar(jarFile, pluginClass.getClassLoader()));
        } else {
            entities.addAll(scanEntitiesInDirectory(pluginName, pluginClass));
        }
        UltiToolsModule module = pluginClass.getAnnotation(UltiToolsModule.class);
        if (module != null) {
            for (Class<?> entity : module.additionalEntities()) {
                validateAdditionalEntity(pluginName, pluginClass, jarFile, entity);
                entities.add(entity);
            }
        }
        return entities;
    }

    /**
     * Builds the entity set a {@link DataScope} for an external plugin should carry (D-19): every
     * {@code @Table} class found by scanning the plugin's own jar, plus whatever it declared via
     * {@code UltiToolsAPI.connect(plugin, additionalEntities)}.
     * <p>
     * Every class named in {@code additionalEntities} is validated (02-14) before being folded in
     * -- see the private provenance-check method below {@code scanPluginEntities}. This is the
     * public, reachable side of D-19: {@code UltiToolsAPI.connect(plugin, additionalEntities...)}
     * lands here with zero prior trust established, so the validation matters most on this path.
     *
     * @param adapter            the external plugin adapter
     * @param additionalEntities entity classes declared via {@code connect(...)}
     * @param owner the external plugin's own class loader
     * @return the scope with the registered entities and their discovery context
     * @throws PluginModuleException fail-closed, when {@code additionalEntities} names an entity
     *                                that does not live on this plugin's own classpath (02-14)
     */
    DataScope createExternalDataScope(ExternalPluginAdapter adapter, Class<?>[] additionalEntities,
            ClassLoader owner) {
        Set<Class<?>> entities = new HashSet<>();
        DataScope.ExternalDirectory directory = null;
        Class<?> declaringClass = adapter.getJavaPlugin().getClass();
        URL source = CodeSourceLocations.findOnSuperclassChain(declaringClass);
        File jarFile = resolveJarFile(source);
        if (jarFile != null) {
            entities.addAll(scanEntitiesInJar(jarFile, owner));
        } else if (source != null && "file".equals(source.getProtocol())) {
            Path root = CodeSourceLocations.toFile(source).toPath();
            if (Files.isDirectory(root)) {
                directory = new DataScope.ExternalDirectory(root.toAbsolutePath().normalize(), adapter.getScanPackage());
                entities.addAll(scanExternalEntityDirectory(directory.root(), directory.scanPackage(), owner, adapter.getPluginName()));
            }
        }
        if (additionalEntities != null) {
            for (Class<?> entity : additionalEntities) {
                validateAdditionalEntity(adapter.getPluginName(), declaringClass, jarFile, entity);
                entities.add(entity);
            }
        }
        return new DataScope(adapter.getPluginName(), adapter.getDataFolder(), entities, directory);
    }

    /** Restricts discovery to the plugin's package even when plugins share one class directory. */
    static Set<Class<?>> scanExternalEntityDirectory(Path root, String scanPackage, ClassLoader owner, String pluginName) {
        Set<Class<?>> entities = new HashSet<>();
        Path directory = root.toAbsolutePath().normalize();
        Path subtree = CodeSourceLocations.packageDirectory(directory, scanPackage);
        if (subtree == null || !Files.isDirectory(subtree)) {
            return entities;
        }
        try (var classNames = CodeSourceLocations.classNamesInDirectory(directory, subtree)) {
            classNames.map(name -> resolveEntityClass(name, pluginName, List.of(), owner)).flatMap(Optional::stream)
                    .filter(entity -> CodeSourceLocations.isDefinedInDirectory(entity, directory))
                    .forEach(entities::add);
        } catch (IOException | RuntimeException failure) {
            Bukkit.getLogger().log(Level.SEVERE, "Failed to scan entity directory for " + pluginName, failure);
        } finally {
            ModuleScanDiagnostics.emitSummary(pluginName);
        }
        return entities;
    }

    /**
     * Validates that {@code entityClass}, declared via {@code additionalEntities} (D-19) by
     * {@code declaringPluginName}, does not structurally belong to a DIFFERENT, already-known
     * plugin before it is folded into that plugin's {@link DataScope} (02-14 finding: this
     * attribute previously accepted any {@code Class<?>} the caller named, with zero validation --
     * letting any plugin claim ownership of any other module's real {@code @Table} entity through
     * the public {@code UltiToolsAPI.connect(plugin, additionalEntities...)} surface, or the
     * internal {@code @UltiToolsModule#additionalEntities()} equivalent).
     * <p>
     * The discriminator is "does this class belong to a DIFFERENT plugin", not "is this class
     * mine" -- deliberately, since D-19 exists precisely so a module can declare an entity that
     * lives outside its own JAR:
     * <ul>
     *   <li>{@code entityClass} living in the SAME physical jar as {@code declaringOwnJarFile} (a
     *       shared library shaded into the declaring plugin's own artifact, or a harmless
     *       redundant re-declaration of an entity the automatic scan already found) -- legitimate,
     *       accept.</li>
     *   <li>{@code entityClass} already recorded in {@link #entityOwnership} under a DIFFERENT
     *       plugin name -- refuse, naming the confirmed owner (matches
     *       {@code DataScope.refusalFor}'s message shape).</li>
     *   <li>{@code entityClass}'s own jar is itself the own jar of a DIFFERENT, already-discovered
     *       {@link UltiToolsPlugin} module ({@link #pluginClassList}, populated by {@code init()}'s
     *       upfront jar scan BEFORE any individual plugin registers) or of a currently-loaded
     *       Bukkit plugin ({@code Bukkit.getPluginManager().getPlugins()}, populated by Bukkit's
     *       own plugin loading, independent of whether that plugin has called
     *       {@code UltiToolsAPI.connect(...)} yet) -- structurally confirmed as belonging to a
     *       different plugin, refuse. This is what closes the first-registration-wins window
     *       {@link #entityOwnership}'s {@code putIfAbsent} semantics alone cannot: it does not
     *       depend on which plugin happened to register first, only on which jar actually defines
     *       the class.</li>
     *   <li>Anything else -- {@code entityClass} lives outside the declarer's own jar but is not
     *       structurally tied to any other known plugin, and no registry conflict exists -- a
     *       genuine shared-library / multi-module common artifact, D-19's stated purpose. Accept.</li>
     * </ul>
     * Deliberately does not compare classloaders: every internal {@link UltiToolsPlugin} module is
     * loaded through ONE shared {@code URLClassLoader} covering the whole {@code plugins/} folder
     * (see {@code init(ClassLoader)}), so two different internal modules' classes always report
     * the same classloader -- using that as a signal would make this check a no-op for the
     * internal path, silently failing to close the exact vulnerability it exists to close. Jar
     * identity (via {@code java.security.CodeSource}) remains meaningful even when many jars share
     * one classloader, which is why it is the signal used here instead.
     * <p>
     * A residual gap, disclosed rather than silently accepted: an attacker who can obtain a
     * byte-identical copy of another plugin's entity class (e.g. by depending on its published jar
     * at build time) and shade that copy into their own jar would pass this check -- from the
     * JVM's perspective it genuinely is a different, attacker-owned {@code Class} object,
     * structurally indistinguishable from a legitimate shared-library entity. This method
     * validates class PROVENANCE (which jar/module actually defined this exact class), not table
     * name collision; a plugin that simply writes its own class with a matching {@code @Table}
     * name never reaches this method at all (no {@code additionalEntities} declaration involved),
     * and is a pre-existing, out-of-scope risk inherent to a single shared MySQL DataSource across
     * all plugins.
     *
     * @param declaringPluginName the plugin declaring {@code entityClass}
     * @param declaringClass      the declaring plugin's own main/adapter class, used to look it up
     *                             in {@link #pluginClassList} and excluded from the
     *                             "belongs to another known plugin" check
     * @param declaringOwnJarFile the declaring plugin's own resolved jar, or {@code null} when
     *                             unresolvable (e.g. a directly-constructed test instance)
     * @param entityClass          the entity class named in {@code additionalEntities}
     * @throws PluginModuleException fail-closed (D-15), naming the declarer, the entity, and the
     *                                actual owner where one is known
     */
    private void validateAdditionalEntity(String declaringPluginName, Class<?> declaringClass,
            File declaringOwnJarFile, Class<?> entityClass) {
        File entityJarFile = resolveOwnJarFile(entityClass);

        if (entityJarFile != null && declaringOwnJarFile != null
                && canonicalPath(entityJarFile).equals(canonicalPath(declaringOwnJarFile))) {
            return; // same physical jar as the declarer's own artifact -- legitimate (D-19)
        }

        String owner = findOwningPlugin(entityClass);
        if (owner != null && !owner.equals(declaringPluginName)) {
            throw new PluginModuleException(ErrorCode.ENTITY_NOT_OWNED,
                    additionalEntityRefusalMessage(declaringPluginName, entityClass, owner));
        }

        if (entityJarFile != null && belongsToAnotherKnownPlugin(entityJarFile, declaringClass)) {
            throw new PluginModuleException(ErrorCode.ENTITY_NOT_OWNED,
                    additionalEntityRefusalMessage(declaringPluginName, entityClass, null));
        }
    }

    /**
     * Whether {@code entityJarFile} is itself the own jar of some plugin OTHER than
     * {@code declaringClass} -- checked against every internal module {@code init()} has already
     * discovered ({@link #pluginClassList}, regardless of load order) and every Bukkit plugin
     * currently loaded ({@code Bukkit.getPluginManager().getPlugins()}, regardless of whether it
     * has called {@code UltiToolsAPI.connect(...)} yet). See the caller directly above this method
     * for the full reasoning.
     *
     * @param entityJarFile  the entity's resolved own jar, never null
     * @param declaringClass the declaring plugin's own class, excluded from the comparison
     * @return true if a different, already-known plugin's own jar matches
     */
    private boolean belongsToAnotherKnownPlugin(File entityJarFile, Class<?> declaringClass) {
        String entityPath = canonicalPath(entityJarFile);
        for (Class<? extends UltiToolsPlugin> known : pluginClassList) {
            if (known == declaringClass) {
                continue;
            }
            File knownJar = resolveOwnJarFile(known);
            if (knownJar != null && entityPath.equals(canonicalPath(knownJar))) {
                return true;
            }
        }
        for (org.bukkit.plugin.Plugin loaded : Bukkit.getPluginManager().getPlugins()) {
            if (loaded.getClass() == declaringClass) {
                continue;
            }
            File loadedJar = resolveJarFile(CodeSourceLocations.findOnSuperclassChain(loaded.getClass()));
            if (loadedJar != null && entityPath.equals(canonicalPath(loadedJar))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Builds the refusal message for an {@code additionalEntities} declaration that does not live
     * on the declarer's own classpath -- the same "confirmed owner" vs. "no confirmed owner"
     * distinction {@code DataScope.refusalFor(Class)} makes (D-15), applied at declaration time
     * instead of data-access time.
     *
     * @param declaringPluginName the plugin whose declaration is refused
     * @param entityClass          the entity class that was declared
     * @param owner                the confirmed owning plugin's name, or {@code null} when none is
     *                             known
     * @return the refusal message
     */
    private static String additionalEntityRefusalMessage(String declaringPluginName, Class<?> entityClass,
            String owner) {
        if (owner != null) {
            return "Plugin '" + declaringPluginName + "' declared additionalEntities entity "
                    + entityClass.getName() + ", which is confirmed to belong to module '" + owner
                    + "' -- refusing (the entity does not live on '" + declaringPluginName
                    + "'s own classpath; use " + owner + "'s exposed service or the EventBus instead).";
        }
        return "Plugin '" + declaringPluginName + "' declared additionalEntities entity "
                + entityClass.getName() + ", which is confirmed to belong to a different, "
                + "already-known plugin -- refusing (the entity does not live on '" + declaringPluginName
                + "'s own classpath).";
    }

    /**
     * Records {@code scope}'s owned entities in {@link #entityOwnership}, so a later ownership
     * refusal (D-15) can name the actual owning module instead of only saying "not registered to
     * you". Called every time a {@link DataScope} is minted, for both internal modules and
     * external plugins.
     *
     * @param scope the scope just minted
     */
    private void registerEntityOwnership(DataScope scope) {
        for (Class<?> entity : scope.getOwnedEntities()) {
            entityOwnership.putIfAbsent(entity, scope.getPluginName());
        }
    }

    /**
     * Looks up which loaded plugin owns {@code entityClass}, per {@link #entityOwnership}.
     *
     * @param entityClass the entity class to look up
     * @return the owning plugin's name, or {@code null} if no loaded scope owns it
     */
    public String findOwningPlugin(Class<?> entityClass) {
        return entityOwnership.get(entityClass);
    }

    /**
     * Records an external plugin's {@link DataScope} under its data folder's canonical path, so
     * {@link #findScopeForDataFolder} can resolve a data folder back to a scope (D-18) -- the same canonical-path keying 02-02's Task 2 used for the
     * SQLite pool map, so two spellings of the same folder resolve to one entry.
     * <p>
     * Refuses (02-14 Task 2) rather than silently replacing when the canonical path already maps
     * to a DIFFERENT plugin's scope -- {@code externalScopesByFolder} used a plain {@code .put()}
     * before this, so wrapping another plugin (all public calls -- {@code new
     * ExternalPluginAdapter(Bukkit.getPluginManager().getPlugin("Victim"))}) and calling the
     * public {@code registerExternal} would displace the victim's legitimate scope here, poisoning
     * the D-18 reverse lookup {@link #findScopeForDataFolder} answers. Re-registration by
     * the SAME plugin (matched by name) is idempotent, not refused -- a plugin reconnecting after
     * {@link #unregisterExternal(ExternalPluginAdapter)} must not be permanently locked out.
     *
     * @param dataFolder the external plugin's own data folder
     * @param scope      the scope just minted for it
     * @throws PluginModuleException fail-closed, when {@code dataFolder} already maps to a
     *                                DIFFERENT plugin's registered scope (02-14)
     */
    private void registerExternalScope(File dataFolder, DataScope scope) {
        String path = canonicalPath(dataFolder);
        // putIfAbsent, not get()-then-put(): atomic check-and-insert, so two concurrent
        // registrations for the same folder can't both observe "nothing registered yet" and both
        // proceed to write -- the same race a plain get()/put() pair would leave open.
        DataScope existing = externalScopesByFolder.putIfAbsent(path, scope);
        if (existing != null && !existing.getPluginName().equals(scope.getPluginName())) {
            throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Refusing to register external plugin '" + scope.getPluginName() + "' for data folder '"
                            + path + "': already registered to '" + existing.getPluginName() + "' -- an "
                            + "external scope registration cannot displace an existing one.");
        }
        // existing == null: this call's putIfAbsent just inserted scope, nothing left to do.
        // existing != null && same plugin name: idempotent re-registration -- the map keeps the
        // ALREADY-registered scope (putIfAbsent never overwrites on a hit); same plugin, so this
        // is a no-op rather than an attack.
    }

    /**
     * Resolves a data folder back to the registered external plugin scope that owns it (D-18).
     *
     * @param dataFolder the folder to resolve
     * @return the registered scope, or {@code null} if the folder matches no registered adapter
     */
    public DataScope findScopeForDataFolder(File dataFolder) {
        return externalScopesByFolder.get(canonicalPath(dataFolder));
    }

    /**
     * Removes a data folder's registered external plugin scope (02-14 Task 2), so a subsequent
     * {@link #registerExternal(ExternalPluginAdapter, Class[])} for the same folder -- a legitimate
     * reconnect -- is not refused by {@link #registerExternalScope}'s displacement guard as if it
     * were a different plugin still holding the folder.
     *
     * @param dataFolder the folder whose registration should be cleared
     */
    private void unregisterExternalScope(File dataFolder) {
        externalScopesByFolder.remove(canonicalPath(dataFolder));
    }

    private static String canonicalPath(File folder) {
        try {
            return folder.getCanonicalPath();
        } catch (IOException e) {
            return folder.getAbsolutePath();
        }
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
     * The gates only read metadata sourced from {@code plugin.yml} ({@code api-version} /
     * {@code main} / {@code version}), which is already in place once the instance is constructed
     * and needs no container.
     *
     * @param plugin freshly constructed plugin instance, context not yet attached
     * @return true if the module may proceed to context construction
     */
    private boolean passesCompatibilityGates(UltiToolsPlugin plugin) {
        return !hasNewerVersionLoaded(plugin) && isUltiToolsVersionCompatible(plugin);
    }

    /**
     * Determines whether a newer version of the same module is already loaded. **Determination
     * only -- never modifies an already-loaded module.**
     * <p>
     * Unloading the old version this load supersedes is a separate concern, see {@link
     * #unregisterSupersededVersions}. The two are split apart because the determination must
     * happen ahead of bean construction, while the unload cannot -- unloading early would turn
     * "the new version failed to initialize" into "the server is left with neither version".
     */
    private boolean hasNewerVersionLoaded(UltiToolsPlugin plugin) {
        for (UltiToolsPlugin existing : pluginList) {
            if (!existing.getMainClass().equals(plugin.getMainClass())) {
                continue;
            }
            if (existing.isNewerVersionThan(plugin)) {
                Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.MODULE_DUPLICATE_COPY,
                        "Cannot load module '" + plugin.getPluginName() + "' (version " + plugin.getVersion()
                                + "): a newer copy of " + plugin.getMainClass() + " is already registered (version "
                                + existing.getVersion() + ").").render());
                return true;
            }
        }
        return false;
    }

    /**
     * Unloads the old version this load supersedes, through the full {@link
     * #unregister(UltiToolsPlugin)} path (#506): its tasks are cancelled, its container closed, its
     * registrations released and it is delisted. When the incoming copy shares its name, it has
     * already registered under it, so only the registrations recorded against the old instance are
     * released and name-only ones stay with the incoming copy; a successor under a different name
     * leaves the old name unused, and its name-only registrations are released too.
     * <p>
     * Each old copy's unload is isolated (#528): a failure thrown by its unload hook is logged
     * against that copy's name and version and does not abort the incoming registration. The
     * isolation is {@link #close()}'s: every {@code Exception} or {@code Error} counts. Rethrowing an
     * {@code Error} here would not abort anything cleanly -- {@code attemptPluginRegistration}'s own
     * handler would take it, blame the incoming version and leave neither copy listed.
     * <p>
     * <b>May only be called after the new module's {@code registerSelf()} returns true</b> -- not
     * "after the container is built". The two are one step apart: the container being built only
     * means the bean graph could be constructed, the module is not yet active; and when {@code
     * registerSelf()} returns false or throws, the caller closes the new container. If the old
     * version had already been unloaded before that point, the module would be left with neither
     * version -- while it was originally running fine.
     * <p>
     * Registrations (#562): every registration recorded against an old copy -- panel responders,
     * EventBus handlers, tab completers -- was already released before the new copy's container
     * refresh, by {@link #releaseSupersededRegistrations(UltiToolsPlugin)}, so the new copy could
     * claim the types and keys the old copy held; had the new copy failed, they would have been
     * given back to the old copy, which keeps running. The order is therefore: release the old
     * copies' registrations, refresh the new copy's container and run its {@code registerSelf()},
     * then either unload the old copies here or, on failure, release what the new copy registered
     * and restore the old copies' registrations. At no point do two copies hold the same type or
     * key, and a copy never keeps a registration recorded against another copy: every release and
     * restore matches the recorded instance, not the shared name. Which copy a registration is
     * recorded against is decided when it is made: a registration made by name outside every load
     * scope -- in the new copy's constructor, for example -- is recorded against the copy listed
     * under that name at the time, which during a replacement is the old copy (see {@link
     * #findRegistrationOwner(String)}).
     */
    private void unregisterSupersededVersions(UltiToolsPlugin plugin) {
        for (UltiToolsPlugin existing : pluginList) {
            if (!existing.getMainClass().equals(plugin.getMainClass())) {
                continue;
            }
            if (plugin.isNewerVersionThan(existing)) {
                ConfigManager configs = UltiTools.getInstance().getConfigManager();
                List<String> dropped = configs == null ? Collections.emptyList() : configs.unsavedPaths(existing);
                if (!dropped.isEmpty()) {
                    Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.CONFIG_UNSAVED_CHANGES_DROPPED,
                            "Superseded module " + existing.getPluginName()
                                    + " configuration changes dropped (incoming copy already read its files): "
                                    + String.join(", ", dropped)).render());
                }
                // #528: the outgoing copy's cleanup is isolated from the incoming registration.
                // unregister() has closed the old copy's container and delisted it whether or not
                // its hook threw, and has released its configuration entities -- the configuration
                // layer's #507 release, run by unregister() itself -- so a failure here is the old
                // copy's, is reported against it, and the new copy goes on loading -- close()'s
                // policy, Errors included.
                // #506: the incoming copy shares the old name only if its plugin.yml says so; a
                // renamed successor cannot own registrations filed under the old name (Codex review
                // of #564, round 6). The incoming copy is not listed yet, so it is compared here.
                boolean nameStillInUse = Objects.equals(existing.getPluginName(), plugin.getPluginName())
                        || isNameInUseByAnotherLoadedCopy(existing);
                try {
                    unregister(existing, nameStillInUse, false);
                } catch (Exception | Error e) {
                    Bukkit.getLogger().log(Level.WARNING, String.format(
                            "[UltiTools-API] Version %s of %s, superseded by version %s, threw while unloading: %s. "
                                    + "It has been unloaded and delisted; version %s continues to load.",
                            existing.getVersion(), existing.getPluginName(), plugin.getVersion(),
                            rootCauseMessage(e), plugin.getVersion()), e);
                }
            }
        }
    }

    /**
     * The loaded copies {@code plugin} supersedes: same main class, older version. The same
     * determination {@link #unregisterSupersededVersions(UltiToolsPlugin)} unloads by.
     */
    private List<UltiToolsPlugin> copiesSupersededBy(UltiToolsPlugin plugin) {
        List<UltiToolsPlugin> superseded = new ArrayList<>();
        for (UltiToolsPlugin existing : pluginList) {
            if (existing.getMainClass().equals(plugin.getMainClass()) && plugin.isNewerVersionThan(existing)) {
                superseded.add(existing);
            }
        }
        return superseded;
    }

    /**
     * Releases every registration recorded against each copy {@code incoming} supersedes -- panel
     * responders, EventBus handlers, tab completers -- before {@code incoming}'s container refresh
     * and {@code registerSelf()} (#562). Called only after the compatibility gates accepted {@code
     * incoming}. From here until {@code incoming} activates or fails, the superseded copies hold no
     * registration, so {@code incoming} can claim the panel message types and completer keys they
     * held, and nothing it publishes while it loads reaches their code. Each registry hands back the
     * action that restores what it released; they are kept until {@link
     * #discardSupersededRegistrations(UltiToolsPlugin)} or {@link
     * #restoreSupersededRegistrations(UltiToolsPlugin)}. Registrations filed under a module name only
     * are not touched: they belong to whichever copy is listed under that name.
     */
    private void releaseSupersededRegistrations(UltiToolsPlugin incoming) {
        List<UltiToolsPlugin> superseded = copiesSupersededBy(incoming);
        if (superseded.isEmpty()) {
            return;
        }
        List<Runnable> restores = new ArrayList<>();
        supersedeHandovers.put(incoming, restores);
        UltiTools framework = UltiTools.getInstance();
        EventBus eventBus = framework == null ? null : framework.getEventBus();
        PanelResponderRegistry panelResponders = framework == null ? null : framework.getPanelResponderRegistry();
        for (UltiToolsPlugin existing : superseded) {
            restores.add(TabCompletionManager.getInstance().releaseForSupersede(existing));
            if (eventBus != null) {
                restores.add(eventBus.releaseForSupersede(existing));
            }
            if (panelResponders != null) {
                restores.add(panelResponders.releaseForSupersede(existing));
            }
        }
    }

    /**
     * {@code incoming} activated: the registrations released from the copies it supersedes stay
     * released, and those copies are unloaded next (#562).
     */
    private void discardSupersededRegistrations(UltiToolsPlugin incoming) {
        supersedeHandovers.remove(incoming);
    }

    /**
     * {@code incoming} failed to load: first releases every registration recorded against {@code
     * incoming} itself in the three registries -- what it registered during its container refresh
     * and {@code registerSelf()} must not stay behind, answering from its closed container -- then,
     * when it was superseding loaded copies, gives them back the registrations released before its
     * container refresh (#562). Those copies were never unloaded, so they keep running as before.
     * Each step is isolated: a failure is logged and the next step still runs. Safe to call more
     * than once and for a copy that superseded nothing.
     */
    private void restoreSupersededRegistrations(UltiToolsPlugin incoming) {
        incoming.rollbackMessagePublication();
        runUnregisterStep(incoming, "release the failed copy's tab-completion completers",
                () -> releaseCompleters(incoming, true));
        runUnregisterStep(incoming, "release the failed copy's EventBus handlers",
                () -> releaseEventHandlers(incoming, true));
        runUnregisterStep(incoming, "release the failed copy's panel message responders",
                () -> releasePanelResponders(incoming, true));
        runUnregisterStep(incoming, "release the failed copy's player-link handler",
                () -> releasePlayerLinkHandler(incoming));
        List<Runnable> restores = supersedeHandovers.remove(incoming);
        if (restores == null) {
            return;
        }
        for (Runnable restore : restores) {
            runUnregisterStep(incoming, "give a superseded copy its registrations back", restore);
        }
    }

    private boolean isUltiToolsVersionCompatible(UltiToolsPlugin plugin) {
        int requiredLevel = plugin.getMinUltiToolsVersion();
        int runningLevel = UltiTools.getPluginVersion();
        if (requiresNewerFramework(requiredLevel, runningLevel)) {
            Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.MODULE_API_LEVEL_TOO_HIGH,
                    "Module '" + plugin.getPluginName() + "' requires api-version " + requiredLevel
                            + " in plugin.yml, but the running UltiTools-API level is " + runningLevel
                            + "; refusing to load.").render());
            return false;
        }
        return true;
    }

    private static void closeFailedContainer(UltiToolsPlugin plugin, Throwable failure) {
        // An invalid test replacement is refused and closed at the scan site.
        if (failure instanceof InvalidTestBeanReplacement) { return; }
        runUnregisterStep(plugin, "close the failed module's container", () -> {
            SimpleContainer context = plugin.getContext();
            if (context != null) { context.close(); }
        });
    }

    private boolean attemptPluginRegistration(UltiToolsPlugin plugin) {
        boolean closeAttempted = false;
        try {
            boolean registerSelf;
            // #506: what the module registers in registerSelf() is recorded against this instance.
            beginLoadScopes(plugin);
            try {
                registerSelf = plugin.registerSelf();
            } finally {
                endLoadScopes();
            }
            if (registerSelf) {
                // Unloading the old version can only happen here: the container being built does
                // not mean the module is alive -- registerSelf() returning true is the step where
                // the module declares itself successfully activated. Doing it earlier means that
                // when registerSelf() returns false or throws, the old version has already been
                // unloaded and the new version's context gets closed too -- leaving the module
                // with neither version, while it was originally running fine.
                //
                // The new copy has not registered its command trees yet. Keep that final
                // registration inside this failure boundary so a compiler refusal tears down
                // the listed module through the same existing unload path.
                //
                // #562: the superseded copies' registrations, released before this copy's
                // container refresh, stay released -- the copies are unloaded next.
                discardSupersededRegistrations(plugin);
                unregisterSupersededVersions(plugin);
                onPluginRegistered(plugin);
                registerBukkit(plugin);
            } else {
                if (uiManager != null) { uiManager.unload(plugin); }
                if (taskManager != null) { taskManager.cancelAll(plugin); }
                try {
                    SimpleContainer context = plugin.getContext();
                    closeAttempted = true;
                    context.close();
                } finally {
                    try { restoreSupersededRegistrations(plugin); }
                    finally { releaseConfigEntities(plugin); }
                }
                Bukkit.getLogger().log(Level.WARNING, new Diagnostic(ErrorCode.PLUGIN_LOAD_FAILED,
                        "Module '" + plugin.getPluginName() + "' (version " + plugin.getVersion()
                                + ") did not load because registerSelf() returned false.").render());
            }
            return registerSelf;
        } catch (Exception | Error e) {
            if (!pluginList.contains(plugin)) {
                if (uiManager != null) { uiManager.unload(plugin); }
                if (taskManager != null) { taskManager.cancelAll(plugin); }
                if (!closeAttempted) { closeFailedContainer(plugin, e); }
                // #562: registerSelf() (or the close after it returned false) threw; the superseded
                // copies keep running and get their registrations back. A listed copy failed after
                // the handover was discarded; unregister below releases its registrations.
                restoreSupersededRegistrations(plugin);
            }
            Diagnostic failure = Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Module '" + plugin.getPluginName() + "' failed during registration", e);
            Bukkit.getLogger().log(Level.WARNING, failure.render(), e);
            Bukkit.getLogger().log(Level.WARNING, "Module '" + plugin.getPluginName()
                    + "' was not loaded; see the preceding registration diagnostic.");
            // WR-02 (#410): onPluginRegistered() may have already run pluginList.add(plugin)
            // and recorded some of this module's beans' @Scheduled tasks (correctly, per
            // TaskManager's own #410 fix) before a LATER bean's own scheduling call threw.
            // registerSelf() already returned true to reach onPluginRegistered() at all, so
            // calling unregisterSelf() below is never "on a module that never finished
            // registerSelf()" -- only a module whose OWN activation already succeeded, but
            // whose framework-side post-registration bookkeeping failed partway, reaches here.
            // unregister(plugin) itself is wrapped separately: it must not let a SECOND
            // exception escape this handler. It delists the plugin in its own finally block
            // (#507), so the plugin does not stay in pluginList either way.
            if (pluginList.contains(plugin)) {
                try {
                    unregister(plugin);
                } catch (Exception | Error unregisterFailure) {
                    Bukkit.getLogger().log(Level.WARNING, unregisterFailure, String::new);
                    Bukkit.getLogger().log(Level.WARNING, String.format(
                            "[UltiTools-API] %s failed to unregister cleanly after a failed load!",
                            plugin.getPluginName()));
                    // #457's unregister() now closes the context in a finally (see its
                    // javadoc), so it has already run -- successfully or not -- by the time
                    // this catch block is reached, regardless of what inside unregister()
                    // threw. A second, independent close here (PR #478 round 1's original
                    // fallback, needed only against #457's pre-merge unregister(), which
                    // closed as its own final statement with nothing guaranteeing that ran
                    // if an earlier step threw) is redundant on the merged contract and would
                    // double-close instead. #478's own intent -- the container closes exactly
                    // once even when unregister() itself throws during this teardown -- is
                    // still met, now by #457's finally, and is still asserted by this same
                    // test class's unregisterFailureDuringTeardownIsHandledAndPluginStillRemoved.
                }
            }
            releaseConfigEntities(plugin);
            return false;
        }
    }

    private void onPluginRegistered(UltiToolsPlugin plugin) {
        pluginList.add(plugin);
        if (taskManager != null && plugin.getContext() != null) {
            for (Object bean : plugin.getContext().getSingletonValues()) {
                taskManager.registerScheduledMethods(plugin, bean);
            }
        }
        if (playerCacheManager != null && plugin.getContext() != null) {
            for (Object bean : plugin.getContext().getSingletonValues()) {
                playerCacheManager.registerBean(bean);
            }
        }
        // Register @ModuleEventHandler methods with EventBus
        EventBus eventBus = UltiTools.getInstance().getEventBus();
        if (eventBus != null && plugin.getContext() != null) {
            for (Object bean : plugin.getContext().getSingletonValues()) {
                registerModuleEventHandlers(eventBus, plugin, bean);
            }
        }
        Bukkit.getLogger().log(Level.INFO,
                String.format("[UltiTools-API] %s loaded! Version: %s.", plugin.getPluginName(), plugin.getVersion()));
    }

    /**
     * Scan a bean for @ModuleEventHandler methods and register them with the EventBus.
     */
    private void registerModuleEventHandlers(EventBus eventBus, UltiToolsPlugin plugin, Object bean) {
        for (Method method : bean.getClass().getMethods()) {
            ModuleEventHandler annotation = method.getAnnotation(ModuleEventHandler.class);
            if (annotation == null) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || !ModuleEvent.class.isAssignableFrom(params[0])) {
                Bukkit.getLogger().log(Level.WARNING,
                        String.format("[UltiTools-API] Invalid @ModuleEventHandler: %s#%s — must have exactly 1 ModuleEvent parameter",
                                bean.getClass().getName(), method.getName()));
                continue;
            }
            @SuppressWarnings("unchecked")
            Class<? extends ModuleEvent> eventType = (Class<? extends ModuleEvent>) params[0];
            eventBus.register(eventType, annotation.priority(), annotation.ignoreCancelled(),
                    plugin.getPluginName(), plugin, method, bean);
        }
    }

    /**
     * Attaches AOP to a plugin container.
     * <p>
     * Must be called before {@link SimpleContainer#refresh()}: the resolver participates in bean
     * instantiation, so beans created earlier are never proxied.
     * <p>
     * {@code @ExceptionCatch} and {@code @Transactional} are both wired in this release, on all
     * three backends. {@code DataStore} now exposes the plugin's {@code DataSource} via
     * {@code getDataSource(DataScope)}, keyed by database file rather than by entity class, and
     * this method builds one {@code TransactionManager} per plugin container from it and
     * registers a {@code TransactionInterceptor} advisor for that manager, for the two JDBC
     * backends (SQLite, MySQL). Issues #195 and #196 are both addressed for the JDBC backends.
     * The JSON backend is served by the per-plugin JSON transaction manager instead (02-05, D-03),
     * obtained from {@code JsonStore} when {@code getDataSource(DataScope)} throws. As of 6.3.0 it
     * stages each transaction's writes apart from committed data, isolates them with table locks,
     * and commits them atomically and durably through the plugin's journal, so the writes a
     * {@code @Transactional} method makes to several of the plugin's tables commit or roll back
     * as one unit, with the propagation rules of the JDBC backends. One difference is documented:
     * table locks belong to the thread, so a same-thread {@code REQUIRES_NEW} or
     * {@code NOT_SUPPORTED} body does not wait for the locks of its suspended caller, and when it
     * writes a key the caller has staged, the caller's later commit is the value that stays. Only
     * a {@code DataStore} that can supply neither a {@code DataSource} nor its own
     * {@code TransactionManager} still declares {@code @Transactional} unavailable.
     * <p>
     * <b>Scope limit 1 — {@code registerSingleton} objects are never proxied, but no longer
     * silently unprotected.</b> Only beans the container constructs itself (through
     * {@code registerBean} or component scanning) are ever offered to the resolver, because
     * {@link AopProxyResolver#resolve(Class)} only runs on the constructor branch of bean creation.
     * The plugin instance itself, an {@code @ContextEntry} bean (built by hand with reflection),
     * config entities, {@code @Configuration} classes, and the beans their {@code @Bean} methods
     * produce are all registered with {@code registerSingleton} instead, so none of them can ever be
     * proxied: a ByteBuddy proxy is the bean itself in this framework's design, and it cannot be
     * retrofitted onto an object the caller already constructed. Unlike the first three,
     * {@code @Configuration} classes and {@code @Bean} methods are written by module authors rather
     * than the framework. As of 6.3.0 they are no longer constructed before {@code wireAop} runs:
     * {@code assemblePluginContainer} wires AOP before the component scan (P-06). They are still
     * never proxied, because they reach the container through {@code registerSingleton}.
     * <p>
     * As of 6.3.0, {@code registerSingleton} itself refuses to register an instance whose class
     * carries {@code @Transactional} or {@code @ExceptionCatch} — method-level or class-level — for
     * exactly that reason: an annotation that can never take effect must fail the load rather than
     * silently do nothing (D-15). An instance that is already a generated proxy is exempt, since it
     * already honours its own annotations. {@code registerSingleton} also now fully assembles
     * (autowires, invokes {@code @PostConstruct}, runs the {@code BeanPostProcessor} chain)
     * whatever it does accept, unconditionally and regardless of {@link SimpleContainer#refresh()}
     * state (D-14) — it is only proxying, not assembly, that remains structurally impossible here.
     * See issue #308.
     * <p>
     * <b>Class-level scope.</b> A class-level annotation is a default for the methods the
     * annotated class declares, and for its subclasses. It does not apply to ancestors, so a bean
     * does not extend its own annotation over everything it inherits - in particular not over the
     * framework base classes it extends, where a swallowed exception would become a null that
     * resurfaces as an unrelated failure far from its cause. Inherited methods must be locally
     * redeclared to pick up a subclass's annotation. This is the rule Spring documents for a
     * class-level {@code @Transactional}. A method-level annotation is unaffected: it applies
     * wherever the method is declared.
     * <p>
     * <b>Scope limit 2 - inside that scope, some methods are skipped silently.</b> Two sets.
     * First, methods this proxy cannot both override and reach through {@code super}:
     * {@code private}, {@code static}, {@code final}, package-private ones declared in another
     * package, and the erased half of a generic override that a bridge method shadows. Second,
     * {@code equals(Object)} / {@code hashCode()} / {@code canEqual(Object)}, where swallowing an
     * exception would replace it with a silent wrong answer - Lombok emits all three onto the
     * annotated class itself, so class-level scope does not keep them out. Both skips are silent
     * by deliberate choice and leave no diagnostic. A method-level annotation is skipped only
     * when the proxy cannot reach the method at all, and never quietly: it is named in a
     * startup warning, the way Spring ignores an annotation on a method it cannot advise. The
     * one thing that still fails the load is a final class, which cannot be subclassed at all.
     * <p>
     * <b>Scope limit 3 - one kind of annotation is never seen.</b> An annotation on an
     * <b>interface default method</b>. The scan walks {@code getSuperclass()} only, so
     * {@code @ExceptionCatch} silently does nothing there and {@code @Transactional} is not
     * even refused. Unchanged from 6.2.x, and not fixed here.
     *
     * @param context the plugin container, before refresh
     * @param scope   the identity token minted for the caller, used to resolve that plugin's
     *                {@code DataSource} for the {@code @Transactional} advisor
     */
    static void wireAop(SimpleContainer context, DataScope scope) {
        AopProxyResolver resolver = new AopProxyResolver();

        // One AnnotationLookupCache instance per annotation type, shared between the advisor and
        // the interceptor instead of each building its own (D-38). The two still ask different
        // questions of it - the advisor's match collapses own-and-inherited into a single presence
        // check, while the interceptor resolves own-method, then class-level, then
        // inherited-method - only the memoized class-level and inherited-method answers are shared.
        AnnotationLookupCache<ExceptionCatch> exceptionCatchCache =
                new AnnotationLookupCache<>(ExceptionCatch.class);

        // The interceptor resolves @ExceptionCatch(handler = "...") beans from THIS container.
        // Reading a global static holder instead would let the last plugin to initialise
        // overwrite every earlier plugin's handler lookup. See issue #190.
        ExceptionInterceptor exceptionInterceptor =
                new ExceptionInterceptor(Collections.emptyList(), context, exceptionCatchCache);
        resolver.addAdvisor(AopAdvisor.forAnnotation(
                ExceptionCatch.class, exceptionInterceptor, 200, exceptionCatchCache));

        wireTransactional(context, scope, resolver);

        resolver.validateAnnotationCoverage();

        context.setAopProxyResolver(resolver);
    }

    /**
     * Builds and registers the {@code @Transactional} advisor for one plugin container. For a
     * backend whose {@code DataStore} exposes a JDBC {@code DataSource} (SQLite, MySQL), the
     * advisor is bound to a {@link DataSourceTransactionManager} -- resolved via {@link
     * #resolveJdbcTransactionManager}, which for these two shipped backends is the SAME instance
     * the store itself wires onto the {@code DataOperator}s it hands out (02-09, T-02-TAM-11), not
     * an independent second one. For the JSON backend, it is bound to the per-plugin
     * {@code JsonTransactionManager} instead (02-05, D-03), obtained from the store itself, which
     * stages writes per transaction, isolates them with table locks, and commits them atomically
     * and durably through a journal. A {@code DataStore} that can supply neither still declares
     * the annotation unavailable, naming the configured backend.
     *
     * @param context  the plugin container, before refresh
     * @param scope    the identity token used to resolve the plugin's {@code DataSource}
     * @param resolver the resolver {@code wireAop} is assembling
     */
    private static void wireTransactional(SimpleContainer context, DataScope scope, AopProxyResolver resolver) {
        DataStore dataStore = UltiTools.getInstance().getDataStore();
        DataSource dataSource;
        try {
            dataSource = dataStore.getDataSource(scope);
        } catch (UnsupportedOperationException e) {
            // Branch on the store's own capability, not on a string comparison of
            // datasource.type (D-04's split already removed backend-name knowledge from this
            // bootstrap; an instanceof check here is the smallest re-introduction of that
            // knowledge that still avoids it living inside JsonStore's own construction logic --
            // see 02-05's SUMMARY for why an interface method on DataStore was out of this plan's
            // scope). A store that is neither JDBC-capable nor JsonStore keeps the pre-6.3.0
            // refusal, naming itself so a third-party DataStore gets an honest answer instead of
            // an NPE.
            if (dataStore instanceof JsonStore) {
                wireJsonTransactional(context, scope, resolver, (JsonStore) dataStore);
                return;
            }
            resolver.addUnavailableAnnotation(Transactional.class,
                    "@Transactional needs a TransactionManager. The configured datasource.type ("
                            + dataStore.getStoreType() + ") does not expose a DataSource or a "
                            + "TransactionManager of its own. Until then use "
                            + "DataOperator.transaction(Callable) explicitly.");
            return;
        }

        // Same reasoning as the shared exceptionCatchCache above (D-38): one AnnotationLookupCache
        // instance per plugin container, constructor-injected into the interceptor, never static.
        AnnotationLookupCache<Transactional> transactionalCache =
                new AnnotationLookupCache<>(Transactional.class);

        // One DataSourceTransactionManager per plugin container (D-01/D-02, FOUND-04), so two
        // plugin containers can never share transaction state. Typed as JdbcTransactionManager
        // here (02-04, D-04) even though the interceptor's own constructor still takes the base
        // TransactionManager type - the local's type is what documents that this advisor is bound
        // to a JDBC-backed manager, not a future JSON one. Registered into the container under
        // the base TransactionManager type so DataOperator/service beans that need to join the
        // active transaction (e.g. via setTransactionManager) can resolve it regardless of
        // backend.
        //
        // resolveJdbcTransactionManager (02-09, T-02-TAM-11) resolves the SAME instance
        // SQLiteDataStore/MysqlDataStore wire onto the operators they hand out for this scope's
        // own database file/identity, instead of constructing an independent second manager here
        // - a @Transactional method calling insertAll must open exactly one transaction, not two.
        JdbcTransactionManager transactionManager = resolveJdbcTransactionManager(dataStore, scope, dataSource);
        context.registerType(TransactionManager.class, transactionManager);

        TransactionInterceptor transactionInterceptor = new TransactionInterceptor(transactionManager);
        // Order 100: below ExceptionCatch's 200 (lower value = higher priority, applied outermost),
        // matching the documented interceptor order Transaction -> Exception -> target, and the
        // "Transaction advisors typically use order 100" convention AopAdvisor#getOrder already
        // documents.
        resolver.addAdvisor(AopAdvisor.forAnnotation(
                Transactional.class, transactionInterceptor, 100, transactionalCache));
    }

    /**
     * Resolves the {@link JdbcTransactionManager} {@link #wireTransactional} should bind the AOP
     * interceptor to, for a JDBC-capable {@code dataStore} (02-09, T-02-TAM-11).
     * <p>
     * For the two backends this framework ships, {@code dataStore} itself owns a per-identity
     * registry of these managers -- {@code SQLiteDataStore.transactionManagerFor(DataScope)} /
     * {@code MysqlDataStore.transactionManagerFor(DataScope)} -- and every {@code getOperator}
     * call on that same store resolves a manager through the identical registry before handing an
     * operator to a module author. Calling that method here, instead of constructing a fresh
     * {@code new DataSourceTransactionManager(dataSource)}, is what makes the two paths converge
     * on one shared instance: a {@code @Transactional} method that calls {@code
     * DataOperator.insertAll} joins the same transaction the interceptor already opened, rather
     * than opening an independent second one on its own connection (a defect worse than no
     * transaction at all, because it looks correct).
     * <p>
     * A third-party {@code DataStore} that supplies a JDBC {@code DataSource} but is neither of
     * the two concrete types this framework ships has no such registry to share -- this method
     * falls back to a manager scoped only to the AOP interceptor, exactly {@code
     * wireTransactional}'s pre-6.3.0 behavior. A {@code DataOperator} that store hands out
     * separately (if any) would not join this manager's transactions; there is no seam on the
     * {@code DataStore} interface (out of this plan's file scope) to close that gap generically.
     *
     * @param dataStore  the store {@link #wireTransactional} resolved a {@code DataSource} from
     * @param scope      the identity token used to resolve the manager
     * @param dataSource the {@code DataSource} {@code dataStore.getDataSource(scope)} returned,
     *                    used only for the third-party fallback
     * @return the {@link JdbcTransactionManager} to bind the interceptor to
     */
    private static JdbcTransactionManager resolveJdbcTransactionManager(
            DataStore dataStore, DataScope scope, DataSource dataSource) {
        if (dataStore instanceof SQLiteDataStore) {
            return ((SQLiteDataStore) dataStore).transactionManagerFor(scope);
        }
        if (dataStore instanceof MysqlDataStore) {
            return ((MysqlDataStore) dataStore).transactionManagerFor(scope);
        }
        return new DataSourceTransactionManager(dataSource);
    }

    /**
     * Builds and registers the {@code @Transactional} advisor for a plugin container backed by
     * the JSON store, once {@link #wireTransactional} has determined {@code dataStore} cannot
     * supply a JDBC {@code DataSource} but is a {@link JsonStore} (02-05, D-03).
     * <p>
     * The advisor is bound to the store's {@link JsonTransactionManager} for this plugin, the JSON
     * transaction engine: it stages a transaction's writes per operator, locks each table the
     * transaction writes against other writers until it ends, and, at a commit that changed
     * something, forces one journal record to disk before it makes every staged write visible at
     * once. The same manager serves every operator the store hands out for the plugin, so a
     * {@code @Transactional} method's writes to several of the plugin's tables form one
     * transaction.
     *
     * @param context   the plugin container, before refresh
     * @param scope     the identity token used to resolve the manager
     * @param resolver  the resolver {@code wireAop} is assembling
     * @param jsonStore the JSON store to obtain the per-identity manager from
     */
    private static void wireJsonTransactional(SimpleContainer context, DataScope scope,
            AopProxyResolver resolver, JsonStore jsonStore) {
        // Same reasoning as the shared exceptionCatchCache above (D-38): one AnnotationLookupCache
        // instance per plugin container, constructor-injected into the interceptor, never static.
        AnnotationLookupCache<Transactional> transactionalCache =
                new AnnotationLookupCache<>(Transactional.class);

        // jsonStore.transactionManagerFor(scope) shares one JsonTransactionManager instance with
        // every SimpleJsonDataOperator that store hands out for this identity (JsonStore binds it
        // at getOperator() time), so a single @Transactional method's writes across several of
        // this plugin's entities are governed by the same transaction (D-03).
        TransactionManager transactionManager = jsonStore.transactionManagerFor(scope);
        context.registerType(TransactionManager.class, transactionManager);

        TransactionInterceptor transactionInterceptor = new TransactionInterceptor(transactionManager);
        // Same order as the JDBC path above -- the interceptor does not know or care which
        // backend built the manager it was given.
        resolver.addAdvisor(AopAdvisor.forAnnotation(
                Transactional.class, transactionInterceptor, 100, transactionalCache));
    }

    private static void releaseConfigEntities(UltiToolsPlugin plugin) {
        ConfigManager configs = UltiTools.getInstance().getConfigManager();
        if (configs != null) { configs.unregisterAll(plugin); }
    }

    /**
     * Initialize module using its default (zero-argument) constructor. This is the live,
     * undeprecated construction path -- {@link #register(Class)} calls it directly.
     *
     * @param classLoader Class loader
     * @param pluginClass Plugin class
     * @return the initialized module, or {@code null} if a compatibility gate rejected it
     */
    private UltiToolsPlugin initializePlugin(ClassLoader classLoader, Class<? extends UltiToolsPlugin> pluginClass) {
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
                        releaseConfigEntities(candidate);
                    }
                }
            }
            if (failure instanceof Error) { throw (Error) failure; }
            throw new IllegalStateException(Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Failed to initialize plugin " + pluginClass.getName(), failure).render(), failure);
        }
        return finishInitializingPlugin(classLoader, pluginClass, plugin);
    }

    /**
     * Run the construction-independent second half after {@code initializePlugin} completes
     * construction: the compatibility gate, then container assembly.
     *
     * @param classLoader Class loader to attach to the assembled container
     * @param pluginClass Plugin class
     * @param plugin      the already-constructed plugin instance
     * @return the initialized module, or {@code null} if a compatibility gate rejected it
     */
    private UltiToolsPlugin finishInitializingPlugin(ClassLoader classLoader, Class<? extends UltiToolsPlugin> pluginClass, UltiToolsPlugin plugin) {
        // The gate runs before the container is built. The metadata it reads is already in place
        // once the instance is constructed, while checking only after refresh() would mean an
        // incompatible bean graph runs first -- exactly where it would blow up. See
        // passesCompatibilityGates.
        if (!passesCompatibilityGates(plugin)) {
            releaseConfigEntities(plugin);
            return null;
        }

        SimpleContainer pluginContext = new SimpleContainer();
        try {
            // Publish the snapshot prepared during construction only after the gates accept this
            // candidate. Rejected candidates leave the published message catalogue untouched.
            plugin.publishMessageCatalogue();
            // WIRE-05: both entry points build their container through this one shared
            // assembly method now -- see its own javadoc for the full instruction sequence and
            // why setContext() runs first. Pass THIS method's own `classLoader` PARAMETER, not
            // the PluginManager field of the same name -- initializePlugin's parameter shadows
            // the field precisely so a caller (register(Class, ...), or a test invoking this
            // method reflectively with its own loader) can hand in a different loader than
            // whatever the field currently holds; losing that distinction during the WIRE-05
            // extraction silently dropped every reflectively-injected test loader back to the
            // field's default null.
            // #562: the copies this one supersedes give up their registrations before it builds
            // its container and registers; restored below, or in attemptPluginRegistration, if it
            // does not load.
            releaseSupersededRegistrations(plugin);
            assemblePluginContainer(pluginContext, plugin, pluginClass, classLoader);
            return plugin;
        } catch (Exception | Error failure) {
            if (uiManager != null) { uiManager.unload(plugin); }
            if (taskManager != null) { taskManager.cancelAll(plugin); }
            closeFailedContainer(plugin, failure);
            restoreSupersededRegistrations(plugin);
            releaseConfigEntities(plugin);
            if (failure instanceof InvalidTestBeanReplacement invalid) { throw invalid; }
            if (failure instanceof Error) { throw (Error) failure; }
            throw new IllegalStateException(Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED,
                    "Failed to initialize plugin " + pluginClass.getName(), failure).render(), failure);
        }
    }

    /**
     * Assemble a plugin's container. Both {@link #register(UltiToolsPlugin)} and {@link
     * #initializePlugin} route through this one method, so a capability added to either path is
     * never silently missing from the other (WIRE-05, WIRE-06, #203/#326).
     * <p>
     * First-assembly order (decision P-06):
     * <ol>
     *   <li>container setup: {@code setContext}, display name, parent, shutdown hook, class
     *       loader;</li>
     *   <li>{@code registerType(UltiToolsPlugin)}, which the component scan's conditional
     *       evaluation reads;</li>
     *   <li>mint the {@link DataScope} and hand it to the plugin, then {@link #wireAop};</li>
     *   <li>open the load scopes and, inside them: the config entities made resolvable by type,
     *       the component scan, the config entities assembled and registered by name, the
     *       plugin's own singleton registration, the static instance field, the global
     *       entity-ownership record, {@code refresh()}, and {@code @ContextEntry} bean
     *       registration with {@code autowireBean}; then close the load scopes;</li>
     *   <li>the command-executor contract and config-binding validations.</li>
     * </ol>
     * Why this order: registering a config entity, the component scan, registering the plugin
     * singleton and {@code refresh()} can each create beans -- {@code registerSingleton} fully
     * assembles its argument (D-14), and autowiring creates whatever it injects. So the data scope,
     * AOP and the load scopes are in place before the first of them runs, and the config entities
     * are resolvable by type before the scan, so a configuration class or {@code @Bean} product the
     * scan creates can inject them. A config entity itself is assembled (autowired,
     * {@code @PostConstruct}) only after the scan, once every definition of the module exists, so
     * it can inject the module's own services, as it could in 6.2.5. A bean created before
     * {@code wireAop} could never be proxied afterwards (C08); one created before the config
     * entities or the data scope could not see them (C09); a
     * registration made outside the load scopes, the {@code @ContextEntry} bean's included, would
     * not be released with this module instance (C62). The static
     * instance field and the global entity-ownership record keep their place after the scan and
     * the plugin singleton and before {@code refresh()}, so the window in which a refused module
     * leaves them behind is not widened.
     *
     * @param pluginContext a freshly created, not-yet-refreshed container
     * @param plugin        the plugin instance
     * @param pluginClass   the plugin's class
     * @param loader        the classloader to attach to {@code pluginContext} -- deliberately a
     *        parameter rather than reading the {@code PluginManager.classLoader} field directly,
     *        so {@code initializePlugin} can pass ITS OWN {@code classLoader} parameter (which
     *        may differ from the field, e.g. under test) exactly as it did before this method
     *        was extracted
     */
    private void assemblePluginContainer(SimpleContainer pluginContext, UltiToolsPlugin plugin,
            Class<? extends UltiToolsPlugin> pluginClass, ClassLoader loader) {
        // setContext runs BEFORE refresh() -- and before every other step below -- matching
        // register(UltiToolsPlugin)'s pre-existing behaviour (WIRE-05 Task 1 decision). A
        // @PostConstruct method invoked below (registerSingleton assembles unconditionally,
        // D-14) that calls plugin.getContext() must see a valid container, not null.
        // initializePlugin previously set this AFTER refresh(), so every @PostConstruct method
        // on that path silently observed a null context.
        plugin.setContext(pluginContext);

        // 07-21 D-19: the per-container diagnostic identifier for
        // SimpleContainer.preInstantiateSingletons' own SEVERE summary -- set before
        // scanComponents/refresh() run, so both register(Class) (via initializePlugin) and
        // register(UltiToolsPlugin) get it for free through this one shared method.
        pluginContext.setDisplayName(plugin.getPluginName());

        pluginContext.setParent(UltiTools.getInstance().getDependenceManagers().getContext());
        if (taskManager != null) {
            pluginContext.registerType(Scheduler.class, taskManager.schedulerFor(plugin));
        }
        if (uiManager != null) {
            pluginContext.registerType(UiService.class, uiManager.serviceFor(plugin));
        }
        pluginContext.registerShutdownHook();
        pluginContext.setClassLoader(loader);

        // Register plugin as UltiToolsPlugin type so services can inject it via constructor.
        // This registerType call must run BEFORE scanComponents: ConditionalRegistrationEvaluator
        // (03-04) resolves the plugin via getBean(UltiToolsPlugin.class) during the scan.
        // registerType writes the type registry directly and never goes through
        // registerSingleton, so it is unaffected by full assembly (D-14) and does not need to
        // move.
        pluginContext.registerType(UltiToolsPlugin.class, plugin);

        // P-06 (C08, C09): the data scope and AOP are ready before anything below can create a
        // bean. Registering a config entity, the component scan, registering the plugin singleton
        // and refresh() can each create beans (registerSingleton fully assembles its argument,
        // D-14, and autowiring creates whatever it injects). The resolver only takes part in bean
        // creation, so a bean created before wireAop stays unproxied for good, and a
        // @PostConstruct that asks the plugin for a data operator needs the scope already set.
        DataScope scope = DataScope.forPlugin(plugin, scanPluginEntities(plugin.getPluginName(), plugin.getClass()));
        plugin.setDataScope(scope);
        wireAop(pluginContext, scope);

        // T-05-24 / D-08: attribute any TabCompletionManager.register(...) call made while the
        // framework assembles this module -- from the @PostConstruct of a config entity, a
        // configuration class, a @Bean product, the plugin itself, any bean refresh() creates or
        // the @ContextEntry bean -- to this plugin, so unregister(UltiToolsPlugin) can sweep it on
        // unload without pinning the module's ClassLoader. ClassLoader-derived ownership does not
        // work here: every internal module shares ONE URLClassLoader (see init(ClassLoader) and
        // validateAdditionalEntity's identical D-19 finding above) -- an explicit scope is the
        // only mechanism that still separates two modules' completers.
        // #506: the instance as well as the name, so unloading a superseded copy of this module
        // later releases this copy's registrations and not its replacement's. The same scope, in
        // all three registries, is opened around registerSelf() in attemptPluginRegistration.
        beginLoadScopes(plugin);
        try {
            // Config entities, in two steps around the scan. Before it, each is resolvable by its
            // own type (registerType assembles nothing), so a configuration class or @Bean product
            // the scan creates can inject it (C09). After it, each is fully assembled and
            // registered by name, so its own @Autowired fields can name the module's scanned
            // services, whose definitions exist only once the scan has run (6.2.5 registered config
            // entities after the scan, and such a module loaded there).
            java.util.Map<String, com.ultikits.ultitools.abstracts.AbstractConfigEntity> configMap =
                UltiTools.getInstance().getConfigManager().getAllConfigEntities(plugin);
            List<com.ultikits.ultitools.abstracts.AbstractConfigEntity> configEntities = configMap == null
                    ? Collections.<com.ultikits.ultitools.abstracts.AbstractConfigEntity>emptyList()
                    : new ArrayList<>(configMap.values());
            for (com.ultikits.ultitools.abstracts.AbstractConfigEntity config : configEntities) {
                registerByOwnType(pluginContext, config);
            }

            // Trigger component scanning to discover @CmdExecutor, @EventListener, @Service beans
            String[] scanPackages = getPluginScanPackages(pluginClass);
            try {
                pluginContext.scanModuleComponents(pluginClass, testBoot, scanPackages);
            } catch (InvalidTestBeanReplacement invalid) {
                // Validation runs before any component is created, but discovery has recorded
                // condition decisions. The rejected module will not be unloaded later.
                ConditionalRegistrationEvaluator.clear(plugin);
                pluginContext.close();
                throw invalid;
            }

            for (com.ultikits.ultitools.abstracts.AbstractConfigEntity config : configEntities) {
                String beanName = config.getClass().getSimpleName();
                beanName = Character.toLowerCase(beanName.charAt(0)) + beanName.substring(1);
                pluginContext.registerSingleton(beanName, config);
            }

            // Register the plugin instance itself by name AFTER scanComponents, not before:
            // registerSingleton now fully assembles its argument unconditionally (D-14), so
            // registering the plugin instance before any @Service bean exists would attempt to
            // autowire it against an empty bean graph -- an unresolvable
            // @Autowired(required = true) field on the plugin's own class would then throw,
            // turning a working module into one that cannot load. This is the exact ordering bug
            // T-03-27 fixed in initializePlugin and WR-03 fixed in register(UltiToolsPlugin) --
            // now a single call site fixes both.
            pluginContext.getBeanFactory().registerSingleton(pluginClass.getSimpleName(), plugin);

            // Set the static instance field before refresh() so @PostConstruct methods of the
            // beans refresh() creates can call Xxx.getInstance().getDataOperator() etc. It and the
            // global entity-ownership record below keep their place after the scan and the plugin
            // singleton and before refresh() (P-06): moving them earlier would widen the window
            // in which a refused module leaves them behind.
            setPluginStaticInstance(pluginClass, plugin);
            registerEntityOwnership(scope);

            pluginContext.refresh();

            // @ContextEntry handling (WIRE-06): read after refresh() -- registerSingleton
            // already fully assembles its argument unconditionally (D-14), so there is nothing
            // left for a second refresh() to do; the refresh() just above already
            // pre-instantiated every non-lazy singleton definition this container knows about.
            // Still inside the load scopes (C62): what the context entry's @PostConstruct
            // registers is recorded against this module instance, so a refusal or an unload
            // releases it.
            if (pluginClass.isAnnotationPresent(ContextEntry.class)) {
                ContextEntry contextEntry = pluginClass.getAnnotation(ContextEntry.class);
                Class<?> clazz = contextEntry.value();
                // Register the context entry class as a bean
                try {
                    Object contextBean = clazz.getDeclaredConstructor().newInstance();
                    pluginContext.getBeanFactory().registerSingleton(clazz.getSimpleName(), contextBean);
                } catch (Exception e) {
                    Bukkit.getLogger().log(
                            Level.WARNING,
                            Diagnostic.fromFailure(ErrorCode.BEAN_CONTEXT_ENTRY_CREATION_FAILED,
                                    "Module '" + plugin.getPluginName() + "' could not create @ContextEntry "
                                            + clazz.getName(), e).render()
                    );
                }
                pluginContext.getAutowireCapableBeanFactory().autowireBean(plugin);
            }
        } finally {
            endLoadScopes();
        }

        // SILENT-11 half 2 (D-01, D-04): every CommandExecutor bean this container just fully
        // assembled -- autowired, @PostConstruct'd, refresh()'d -- is checked here, before
        // registerBukkit() ever hands one to Bukkit's CommandMap. See
        // validateCommandExecutorContracts's own javadoc for the fail-closed contract; both
        // callers of assemblePluginContainer already wrap it in a try/catch that routes any
        // PluginModuleException through logPluginInitializationFailure, so this refusal is
        // module-granular for free -- no new try/catch is added here.
        validateCommandExecutorContracts(pluginContext);

        // #531: config-bound @Scheduled/@CmdCD are checked at the same point and with the same
        // module granularity, before onPluginRegistered() schedules anything or registerBukkit()
        // hands a command to Bukkit. This also resolves each bound @CmdCD into its validator.
        validateConfigBindings(plugin, pluginContext);
    }

    /**
     * Binds {@code instance} to its own class in {@code context}'s type registry, without assembling
     * it, so {@code getBean(Class)} and by-type {@code @Autowired} resolve it.
     */
    @SuppressWarnings("unchecked")
    private static <T> void registerByOwnType(SimpleContainer context, T instance) {
        context.registerType((Class<T>) instance.getClass(), instance);
    }

    /**
     * Refuses to load a module whose {@link BaseCommandExecutor} bean declares {@code @CmdCD} or
     * {@code @UsageLimit} -- on a {@code @CmdMapping} method or on the executor class itself --
     * while its OWN validator chain (the exact dispatch chain, not a freshly built default one)
     * holds no instance of the corresponding validator type (SILENT-11 / D-01 half 2, D-04).
     * Every {@link BaseCommandExecutor} bean in {@code pluginContext} is discovered directly;
     * discovery does not require the legacy Bukkit {@link CommandExecutor} interface.
     * <p>
     * This is a STRUCTURAL check only -- it asks whether the required validator TYPE is present
     * in the chain, never whether a given invocation would actually be blocked. No opt-out exists
     * (D-04): a declared cooldown or usage limit that cannot be enforced is always a module-author
     * bug, and Phase 3 D-08's module-granularity isolation -- this refusal alone fails the
     * offending module, every other module in the same load pass still completes -- is the
     * accepted escape hatch.
     *
     * @param pluginContext the just-assembled, just-{@code refresh()}ed container to scan for
     *                       {@link BaseCommandExecutor} beans
     * @throws PluginModuleException fail-closed (D-01, D-04), naming the offending class and,
     *                                when known, the offending mapping method
     */
    static void validateCommandExecutorContracts(SimpleContainer pluginContext) {
        for (String beanName : pluginContext.getBeanNamesForType(BaseCommandExecutor.class)) {
            BaseCommandExecutor commandExecutor = pluginContext.getBean(beanName, BaseCommandExecutor.class);
            if (commandExecutor != null && !pluginContext.isTestStandIn(commandExecutor)) {
                validateCommandExecutorContract(commandExecutor);
            }
        }
    }

    /**
     * The per-executor half of {@link #validateCommandExecutorContracts(SimpleContainer)} --
     * package-private, not private, so {@code PluginManagerCommandContractTest} (same package)
     * can drive it directly with a hand-built fixture, without reflection or
     * {@code setAccessible(true)}. Mirrors the test-seam rationale already used for
     * {@link #logPluginInitializationFailure(String, Throwable)}: this is not {@code public}, so
     * it never enters the published surface.
     * <p>
     * {@code @UsageLimit(LimitType.NONE)} is exempt -- it declares no limit to enforce, so
     * requiring {@code UsageLockValidator} for it would refuse a legitimate no-op declaration.
     *
     * @param executor the already-constructed executor instance
     * @throws PluginModuleException fail-closed (D-01, D-04), naming the offending class and,
     *                                when known, the offending mapping method
     */
    static void validateCommandExecutorContract(BaseCommandExecutor executor) {
        List<CommandValidator> validators = executor.getValidatorChain().getValidators();
        boolean hasCooldownValidator = false;
        boolean hasUsageLockValidator = false;
        for (CommandValidator validator : validators) {
            hasCooldownValidator |= validator instanceof CooldownValidator;
            hasUsageLockValidator |= validator instanceof UsageLockValidator;
        }

        Class<?> executorClass = executor.getClass();

        if (executorClass.isAnnotationPresent(CmdCD.class) && !hasCooldownValidator) {
            throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                    unenforceableCommandAnnotationMessage(executorClass, null, CmdCD.class, CooldownValidator.class));
        }
        UsageLimit classLevelUsageLimit = executorClass.getAnnotation(UsageLimit.class);
        if (classLevelUsageLimit != null && classLevelUsageLimit.value() != UsageLimit.LimitType.NONE
                && !hasUsageLockValidator) {
            throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                    unenforceableCommandAnnotationMessage(executorClass, null, UsageLimit.class, UsageLockValidator.class));
        }

        for (Method method : ReflectionUtil.getAllMethods(executorClass)) {
            if (!method.isAnnotationPresent(CmdMapping.class)) {
                continue;
            }
            if (method.isAnnotationPresent(CmdCD.class) && !hasCooldownValidator) {
                throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                        unenforceableCommandAnnotationMessage(executorClass, method, CmdCD.class, CooldownValidator.class));
            }
            UsageLimit methodUsageLimit = method.getAnnotation(UsageLimit.class);
            if (methodUsageLimit != null && methodUsageLimit.value() != UsageLimit.LimitType.NONE
                    && !hasUsageLockValidator) {
                throw new PluginModuleException(ErrorCode.COMMAND_ANNOTATION_UNENFORCEABLE,
                        unenforceableCommandAnnotationMessage(executorClass, method, UsageLimit.class, UsageLockValidator.class));
            }
            // D-07 / 05-06 Task 2: same walk, same method -- checked alongside the two rules
            // above rather than in a second pass over ReflectionUtil.getAllMethods, so the two
            // rules' ordering stays in one place.
            validateSuggestKeysForMethod(executorClass, method);
            // T-05-fix Part 2: same walk, same method -- a method-name suggest() value that
            // resolves to a signature MethodInvocationCompleter cannot invoke is refused here too.
            validateSuggestMethodSignatureForMethod(executor, executorClass, method);
        }
    }

    /**
     * Builds the refusal message for {@link #validateCommandExecutorContract(BaseCommandExecutor)},
     * naming the offending class and, when {@code method} is non-null, the offending mapping
     * method -- mirroring {@link #additionalEntityRefusalMessage(String, Class, String)}'s
     * message-builder shape.
     *
     * @param executorClass          the offending executor class
     * @param method                 the offending mapping method, or {@code null} for a
     *                                class-level declaration
     * @param annotationType         the declared annotation ({@code @CmdCD} or
     *                                {@code @UsageLimit})
     * @param requiredValidatorType  the validator type the chain is missing
     * @return the refusal message
     */
    private static String unenforceableCommandAnnotationMessage(Class<?> executorClass, Method method,
            Class<? extends Annotation> annotationType, Class<? extends CommandValidator> requiredValidatorType) {
        String location = method != null ? "on method '" + method.getName() + "'" : "at the class level";
        return "Command executor '" + executorClass.getName() + "' declares @" + annotationType.getSimpleName()
                + " " + location + ", but its validator chain contains no "
                + requiredValidatorType.getSimpleName() + " -- the annotation would be silently unenforced. "
                + "Add " + requiredValidatorType.getSimpleName()
                + " to createDefaultValidatorChain() or the ValidatorChain passed to the constructor.";
    }

    /**
     * Validate constructor arguments for security.
    /**
     * D-07's load-time half of {@code @CmdParam.suggest} (05-06 Task 2) -- for {@code method}'s
     * {@code @CmdParam} parameters, a {@code suggest()} value beginning with {@code @} must name a
     * key already registered in {@link TabCompletionManager} at the moment this check runs, i.e.
     * AFTER the module's own {@code pluginContext.refresh()} (and therefore after any completer the
     * module registers during its own {@code @PostConstruct}). Called from inside {@link
     * #validateCommandExecutorContract(BaseCommandExecutor)}'s existing {@code @CmdMapping} method
     * walk -- not a second pass -- so the two checks' ordering stays in one place (D-01, D-04, D-07).
     * <p>
     * A {@code suggest()} value that does NOT start with {@code @} is out of scope here entirely --
     * including one naming a method that does not exist -- because that case keeps the published
     * i18n hint-text fallback ({@code CmdParam.java}'s javadoc), which D-07 leaves deliberately
     * unchanged. No opt-out (D-04): an unknown {@code @key} is always a module-author bug, and
     * module-granularity isolation -- this refusal alone fails the offending module, every other
     * module in the same load pass still completes -- is the accepted escape hatch.
     *
     * @param executorClass the executor class {@code method} belongs to, for the refusal message
     * @param method        the {@code @CmdMapping} method whose parameters are checked
     * @throws PluginModuleException fail-closed (D-07), naming the class, the method and the key
     */
    private static void validateSuggestKeysForMethod(Class<?> executorClass, Method method) {
        for (Parameter parameter : method.getParameters()) {
            CmdParam cmdParam = parameter.getAnnotation(CmdParam.class);
            if (cmdParam == null) {
                continue;
            }
            String suggest = cmdParam.suggest();
            if (suggest.isEmpty() || suggest.charAt(0) != '@') {
                continue;
            }
            if (TabCompletionManager.getInstance().getCompleter(suggest) == null) {
                throw new PluginModuleException(ErrorCode.COMMAND_SUGGEST_KEY_UNKNOWN,
                        unknownSuggestKeyMessage(executorClass, method, suggest));
            }
        }
    }

    /**
     * Builds the refusal message for {@link #validateSuggestKeysForMethod(Class, Method)}, naming
     * the offending class, method and key -- mirroring {@link
     * #unenforceableCommandAnnotationMessage(Class, Method, Class, Class)}'s message-builder shape.
     *
     * @param executorClass the offending executor class
     * @param method        the offending mapping method
     * @param key           the unknown {@code @key}
     * @return the refusal message
     */
    private static String unknownSuggestKeyMessage(Class<?> executorClass, Method method, String key) {
        return "Command executor '" + executorClass.getName() + "' declares @CmdParam(suggest = \""
                + key + "\") on method '" + method.getName() + "', but no completer is registered "
                + "under that key. Register a completer for '" + key + "' via "
                + "TabCompletionManager.getInstance().register(...) before this module loads, or fix "
                + "the typo -- an unknown @key does not fall back to the i18n hint text (D-07).";
    }

    /**
     * T-05-fix Part 2's load-time half of method-name {@code @CmdParam.suggest()} resolution: a
     * {@code suggest()} value that does NOT start with {@code @} names a method looked up EXACTLY
     * as {@link MethodInvocationCompleter#complete(TabCompletionContext)} looks it up at
     * completion time -- {@link MethodInvocationCompleter#getSuggestMethodsByName(Object, String)}
     * checks the executor's own class first, then any {@code @CmdSuggest}-referenced classes.
     * <p>
     * A real-machine UAT run on Paper 1.21.11 caught {@code MethodInvocationCompleter
     * .invokeSuggestMethod} falling into a final {@code else} branch that invoked ANY
     * unrecognized signature with ZERO arguments -- silently wrong, not a failure, so it surfaced
     * only as {@code IllegalArgumentException} the first time a player pressed Tab. 16 of 24 real
     * downstream {@code @CmdParam(suggest=)} call sites (every UltiWorlds suggest method, shaped
     * {@code (Player, String)}) were broken this way. This check closes the gap at its source:
     * if the resolved suggest method's signature is not one of the five shapes {@link
     * MethodInvocationCompleter#isInvocableSuggestSignature(Class[])} accepts, the module is
     * refused at load -- naming the class, the mapping method and the offending signature --
     * instead of loading cleanly and failing only on first invocation.
     * <p>
     * A {@code suggest()} value that resolves to NO method at all is out of scope here, exactly
     * as it is for {@link #validateSuggestKeysForMethod(Class, Method)} -- that keeps the
     * published i18n hint-text fallback, deliberately unchanged (D-07). {@link
     * MethodInvocationCompleter#complete(TabCompletionContext)} only ever invokes the FIRST
     * method {@code getSuggestMethodsByName} returns when a name resolves to more than one
     * overload, so only that first method's signature is validated here -- validating every
     * overload would refuse a module for an overload that is never actually called.
     *
     * @param executor      the already-constructed executor instance, needed for the SAME class
     *                       hierarchy / {@code @CmdSuggest} lookup {@link
     *                       MethodInvocationCompleter} performs at completion time
     * @param executorClass the executor class {@code method} belongs to, for the refusal message
     * @param method        the {@code @CmdMapping} method whose parameters are checked
     * @throws PluginModuleException fail-closed, naming the class, the method and the offending
     *                                signature
     */
    private static void validateSuggestMethodSignatureForMethod(BaseCommandExecutor executor,
            Class<?> executorClass, Method method) {
        for (Parameter parameter : method.getParameters()) {
            CmdParam cmdParam = parameter.getAnnotation(CmdParam.class);
            if (cmdParam == null) {
                continue;
            }
            String suggest = cmdParam.suggest();
            if (suggest.isEmpty() || suggest.charAt(0) == '@') {
                continue;
            }
            Method[] suggestMethods = MethodInvocationCompleter.getSuggestMethodsByName(executor, suggest);
            if (suggestMethods == null || suggestMethods.length == 0) {
                continue; // unknown method name -- D-07 keeps the i18n hint fallback, out of scope here
            }
            Method suggestMethod = suggestMethods[0];
            if (!MethodInvocationCompleter.isInvocableSuggestSignature(suggestMethod.getParameterTypes())) {
                throw new PluginModuleException(ErrorCode.COMMAND_SUGGEST_METHOD_UNINVOCABLE,
                        uninvocableSuggestMethodMessage(executorClass, method, suggestMethod));
            }
        }
    }

    /**
     * Builds the refusal message for {@link #validateSuggestMethodSignatureForMethod(
     * BaseCommandExecutor, Class, Method)}, naming the offending class, the mapping method and
     * the offending suggest method's declaring class, name and parameter signature -- mirroring
     * {@link #unknownSuggestKeyMessage(Class, Method, String)}'s message-builder shape.
     *
     * @param executorClass  the offending executor class
     * @param mappingMethod  the offending {@code @CmdMapping} method
     * @param suggestMethod  the resolved suggest method with the uninvocable signature
     * @return the refusal message
     */
    private static String uninvocableSuggestMethodMessage(Class<?> executorClass, Method mappingMethod,
            Method suggestMethod) {
        return "Command executor '" + executorClass.getName() + "' declares @CmdParam(suggest = \""
                + suggestMethod.getName() + "\") on method '" + mappingMethod.getName() + "', but '"
                + suggestMethod.getDeclaringClass().getName() + "#" + suggestMethod.getName()
                + formatParameterTypes(suggestMethod.getParameterTypes()) + "' has a signature the "
                + "tab-completion invoker cannot call. Supported signatures: (), (Player), (String), "
                + "(Player, String), (Player, Command, String[]), (CommandSender), "
                + "(CommandSender, String), (CommandSender, Command, String[]).";
    }

    /**
     * Formats {@code paramTypes} as a Java-source-like parameter list, e.g. {@code "(int)"} or
     * {@code "(Player, String)"}, for {@link #uninvocableSuggestMethodMessage(Class, Method,
     * Method)}.
     *
     * @param paramTypes the parameter types to format
     * @return the formatted parameter list, including the enclosing parentheses
     */
    private static String formatParameterTypes(Class<?>[] paramTypes) {
        StringBuilder builder = new StringBuilder("(");
        for (int i = 0; i < paramTypes.length; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(paramTypes[i].getSimpleName());
        }
        return builder.append(")").toString();
    }

    /**
     * Register bukkit commands or listeners.
     * <p>
     * Both registration entry points ({@link #register(Class)} and {@link
     * #register(UltiToolsPlugin)}) now resolve commands and listeners as beans from the module's
     * own container -- there is no longer a package-scanning branch here. {@code manualRegister()}
     * and {@code @ConditionalOnConfig} are therefore honoured identically no matter which entry
     * point loaded the module (WIRE-05 differences #6-#9, plan 04-08), and a command class
     * extending the current {@link com.ultikits.ultitools.abstracts.command.BaseCommandExecutor}
     * can no longer reach {@link CommandManager}'s legacy, casting {@code registerAll(UltiToolsPlugin,
     * String)} overload on either path (issue #272). The package-scanning overloads on {@link
     * CommandManager} and {@link ListenerManager} are retained -- both {@code @Deprecated(forRemoval
     * = true)} -- for downstream callers only.
     *
     * @param plugin UltiTools module instance
     */
    private void registerBukkit(UltiToolsPlugin plugin) {
        EnableAutoRegister annotation = MergedAnnotationResolver.find(plugin.getClass(), EnableAutoRegister.class);
        if (annotation == null) {
            return;
        }
        if (annotation.cmdExecutor()) {
            UltiTools.getInstance().getCommandManager().registerAll(plugin);
        }
        if (annotation.eventListener()) {
            UltiTools.getInstance().getListenerManager().registerAll(plugin);
        }
    }
    
    /**
     * Set the static instance field on a plugin class before @PostConstruct runs.
     * Most modules follow the pattern: private static XxxPlugin instance;
     * This enables @PostConstruct methods to call Xxx.getInstance().getDataOperator() etc.
     *
     * @param pluginClass the plugin class
     * @param plugin      the plugin instance
     */
    private void setPluginStaticInstance(Class<? extends UltiToolsPlugin> pluginClass, UltiToolsPlugin plugin) {
        try {
            java.lang.reflect.Field instanceField = pluginClass.getDeclaredField("instance");
            if (Modifier.isStatic(instanceField.getModifiers())) {
                instanceField.setAccessible(true); // NOPMD - required for plugin instance injection
                instanceField.set(null, plugin);
            }
        } catch (NoSuchFieldException ignored) {
            // Not all plugins have a static instance field — this is fine
        } catch (Exception e) {
            Bukkit.getLogger().log(Level.FINE,
                "[UltiTools-API] Could not pre-set static instance for " + pluginClass.getName());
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
        // Read through the merged resolver, not a bare pluginClass.getAnnotation(...) --
        // @UltiToolsModule is meta-annotated @ComponentScan, and its scanBasePackages()/
        // scanBasePackageClasses() attributes both declare @AliasFor onto ComponentScan's
        // basePackages()/basePackageClasses(), so the merged instance already carries the
        // module-level values (D-01). Measured: this replaces the old direct
        // module.scanBasePackages() read entirely -- the merged resolution already covers it,
        // so keeping a second hand-read alongside it would just be the per-site special-casing
        // D-01 rejected, reintroduced one attribute later.
        ComponentScan merged = MergedAnnotationResolver.find(pluginClass, ComponentScan.class);
        // Additive, not first-match: every source that declares a non-empty value contributes
        // packages, in declaration order, with duplicates collapsed to their first occurrence
        // (GEN-06). The old first-match-wins shape silently dropped every source after the
        // first non-empty one.
        LinkedHashSet<String> scanPackages = new LinkedHashSet<>();
        if (merged != null) {
            Collections.addAll(scanPackages, merged.value());
            Collections.addAll(scanPackages, merged.basePackages());
            for (Class<?> markerClass : merged.basePackageClasses()) {
                // Class.getPackage() is null for an array type/primitive/void -- skip rather
                // than fold a null entry into the scan set (T-03-31).
                Package markerPackage = markerClass.getPackage();
                if (markerPackage != null) {
                    scanPackages.add(markerPackage.getName());
                }
            }
        }
        if (scanPackages.isEmpty()) {
            // Default to the package of the plugin class itself, exactly as before.
            scanPackages.add(pluginClass.getPackage().getName());
        }
        return scanPackages.toArray(new String[0]);
    }


    /**
     * Sort plugins by their dependencies using Kahn's algorithm (topological sort).
     * <p>
     * A dependency cycle or a missing hard dependency no longer degrades every module to
     * filesystem order (SILENT-08/D-10): only the refused modules are absent from the returned
     * list; every other module still loads. A missing hard dependency refuses the declaring module
     * and every module that transitively {@code depends} on it (#676), never a module that only
     * softDepends on, is named by a loadBefore of, or lists in plugin.yml loadAfter a refused
     * module. Anything the sort cannot place - a cycle plus every module ordered after it - is
     * refused as a cycle. When both occur in one start, the console names the missing
     * dependencies, each cycle as a Loop path and every module not loaded. The pre-6.3.0
     * all-unsorted behaviour survives only as an explicit, cost-stating opt-in via
     * {@code ultitools.useLegacyPluginLoading}.
     *
     * @param plugins list of plugin classes to sort
     * @return sorted list of plugin classes
     */
    private List<Class<? extends UltiToolsPlugin>> sortPluginsByDependencies(
            List<Class<? extends UltiToolsPlugin>> plugins) {

        if (Boolean.getBoolean(LEGACY_PLUGIN_LOADING_PROPERTY)) {
            Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_LEGACY_LOAD_ORDER_ACTIVE,
                    "Legacy unsorted plugin load order is ACTIVE because -Dultitools.useLegacyPluginLoading=true "
                            + "is set on the command line. Dependency resolution is skipped entirely; modules load "
                            + "in file-name order and may fail to initialize if they rely on load order.").render());
            return new ArrayList<>(plugins);
        }

        PluginDependencyResolver resolver = new PluginDependencyResolver(Bukkit.getLogger());

        try {
            List<Class<? extends UltiToolsPlugin>> sorted = resolver.resolve(plugins);
            Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] Plugin load order resolved successfully.");
            return sorted;
        } catch (CircularDependencyException e) {
            logCycleDiagnosis(e.getCyclePaths());
            Bukkit.getLogger().log(Level.SEVERE,
                "[UltiTools-API] The cycle members and their dependents are excluded from this "
                    + "load; every other module still loads. Set "
                    + "-Dultitools.useLegacyPluginLoading=true to restore the old unsorted load "
                    + "order instead (not recommended: modules may fail to initialize in an "
                    + "unpredictable order).");
            return new ArrayList<>(e.getSortedPrefix());
        } catch (MissingDependencyException e) {
            Bukkit.getLogger().log(Level.SEVERE,
                "[UltiTools-API] A required plugin dependency is missing.");
            Bukkit.getLogger().log(Level.SEVERE, e.getMessage());
            if (e.getCyclePaths().isEmpty()) {
                Bukkit.getLogger().log(Level.SEVERE,
                    "[UltiTools-API] The declaring module and its dependents are excluded from this "
                        + "load; every other module still loads. Set "
                        + "-Dultitools.useLegacyPluginLoading=true to restore the old unsorted load "
                        + "order instead (not recommended: modules may fail to initialize in an "
                        + "unpredictable order).");
                return new ArrayList<>(e.getSortedPrefix());
            }
            // #676: an independent cycle in the same start. The baseline exclusion sentence would
            // be false here (the cycle members are excluded too), so name the cycles and every
            // module that is not loaded instead.
            logCycleDiagnosis(e.getCyclePaths());
            Bukkit.getLogger().log(Level.SEVERE,
                "[UltiTools-API] The declaring module, its dependents, the cycle members and every "
                    + "module ordered after them are excluded from this load; every other module "
                    + "still loads. Set -Dultitools.useLegacyPluginLoading=true to restore the old "
                    + "unsorted load order instead (not recommended: modules may fail to initialize "
                    + "in an unpredictable order).");
            Bukkit.getLogger().log(Level.SEVERE,
                "[UltiTools-API] Not loaded: "
                    + String.join(", ", new TreeSet<>(e.getRefusedPlugins())) + ".");
            return new ArrayList<>(e.getSortedPrefix());
        }
    }

    /**
     * Logs the cycle detection line, then one Loop line and one author-hint line per cycle path.
     * Shared by the circular-dependency handler and the mixed missing-plus-cycle branch of the
     * missing-dependency handler so both print the same lines in the same order. Module names
     * are concatenated, never used as a format string.
     *
     * @param cyclePaths each cycle as a list of plugin names whose first and last entries match
     */
    private void logCycleDiagnosis(List<List<String>> cyclePaths) {
        Bukkit.getLogger().log(Level.SEVERE, new Diagnostic(ErrorCode.PLUGIN_CIRCULAR_DEPENDENCY,
                "Circular dependency detected among plugins: " + cyclePaths.stream()
                        .map(cycle -> String.join(" -> ", cycle)).collect(java.util.stream.Collectors.joining("; ")) + ".")
                .render());
        for (List<String> cyclePath : cyclePaths) {
            Bukkit.getLogger().log(Level.SEVERE,
                "[UltiTools-API]   Loop: " + String.join(" -> ", cyclePath));
            Bukkit.getLogger().log(Level.SEVERE,
                "[UltiTools-API]   Please have the author of '" + cyclePath.get(0)
                    + "' fix the circular dependency.");
        }
    }

    /**
     * Register an external Bukkit plugin adapter with the framework.
     * Creates an IoC container, scans for annotated components, and registers commands/listeners/tasks.
     *
     * @param adapter the external plugin adapter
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
     * @since 6.3.0
     */
    public void registerExternal(ExternalPluginAdapter adapter, Class<?>[] additionalEntities) {
        // 1. Create child IoC container
        SimpleContainer context = new SimpleContainer();
        SimpleContainer parent = UltiTools.getInstance().getDependenceManagers().getContext();
        context.setParent(parent);
        ClassLoader owner = adapter.getPluginClassLoader();
        context.setClassLoader(owner);

        // 07-fix: the per-container diagnostic identifier for
        // SimpleContainer.preInstantiateSingletons' own SEVERE summary (07-21 D-19).
        // assemblePluginContainer sets it at :1577 for both UltiToolsPlugin load paths, but
        // registerExternal is a third container-assembly path that never goes through that
        // method -- leaving displayName null, which ModuleScanDiagnostics' isBlank guard turns
        // into a silently dropped record AND a suppressed summary. Set before
        // scanComponents/refresh() so a bean-creation-time linkage failure here produces the
        // same operator-matchable signature documented in compatibility/archive/6.x/records/6.3.0.md
        // for module JARs, instead of only the per-bean WARNING createBean logs.
        context.setDisplayName(adapter.getPluginName());

        // Register the connector's own JavaPlugin so services can inject it via constructor.
        // Must run BEFORE scanComponents, mirroring initializePlugin's own T-03-27 fix
        // (:1524): registerType writes the type registry directly and never goes through
        // registerSingleton, so it is unaffected by full assembly (D-14) and does not need to
        // move.
        //
        // The parent container holds the CORE UltiTools instance under "ultiTools"
        // (DependenceManagers:34), and UltiTools extends JavaPlugin -- without this
        // registration a constructor parameter of type JavaPlugin would miss this (empty)
        // child, walk up, and isInstance-match that core instance instead (SILENT-16, #331).
        // registerType keys by exact Class, so a constructor parameter declared as the
        // connector's own concrete class needs a second registration under that class too.
        JavaPlugin javaPlugin = adapter.getJavaPlugin();
        context.registerType(JavaPlugin.class, javaPlugin);
        registerOwnType(context, javaPlugin);

        DataScope scope = null;
        List<Class<?>> ownershipAdded = new ArrayList<>();
        TextEngine.ExternalCatalogue catalogue;
        try {
            context.registerShutdownHook();
            // Scanning may instantiate @Configuration beans before refresh().
            catalogue = registerExternalMessages(adapter, context, parent);
            if (!adapter.getScanPackage().isEmpty()) {
                context.scanComponents(new String[]{adapter.getScanPackage()});
            }

            scope = createExternalDataScope(adapter, additionalEntities, owner);
            // Claim the folder before recording any entity ownership or attaching the scope (02-14 Task 2).
            registerExternalScope(adapter.getDataFolder(), scope);
            // Undo only the ownership records inserted by this registration (#537).
            recordNewEntityOwnership(scope, ownershipAdded);
            adapter.setDataScope(scope);
            wireAop(context, scope);
            context.refresh();
            adapter.setContext(context);

            // The External Plugin API's own registration path never reached
            // validateCommandExecutorContracts -- register(UltiToolsPlugin)/initializePlugin already
            // enforce it (assemblePluginContainer's own last line), but registerExternal is a
            // separate, parallel container-assembly path that built its own SimpleContainer and
            // skipped straight to task/listener/command registration. Placed here -- immediately
            // after refresh(), before ANY Bukkit-facing side effect (task scheduling, @PlayerCache
            // registration, EventBus wiring, command/listener registration) -- mirroring the internal
            // path's placement as the last step of container assembly, so a refusal leaves no partial
            // registration on either path (fail-closed, module-granularity isolation, D-01/D-04).
            validateCommandExecutorContracts(context);
            // #531: an external plugin has no module config registry, so a config binding cannot
            // resolve; refuse it here, before any side effect, rather than mid-scheduling.
            refuseConfigBindingsOutsideModules(context);
            registerExternalResources(adapter, context);
        } catch (RuntimeException | Error refused) {
            unwindRefusedExternal(adapter, context, scope, ownershipAdded, refused);
            throw refused;
        }

        String pluginName = adapter.getPluginName();
        connectedExternalScanPackages.put(pluginName, adapter.getScanPackage());

        if (catalogue != null) {
            catalogue.writeReferences();
        }
        Bukkit.getLogger().log(Level.INFO,
                "[UltiTools-API] External plugin registered: " + pluginName + " v" + adapter.getVersion());
    }

    private @Nullable TextEngine.ExternalCatalogue registerExternalMessages(ExternalPluginAdapter adapter,
            SimpleContainer context, @Nullable SimpleContainer parent) {
        TextEngine engine = parent == null ? null : parent.getBean(TextEngine.class);
        if (engine == null) {
            return null;
        }
        var location = CodeSourceLocations.findOnSuperclassChain(adapter.getJavaPlugin().getClass());
        var prepared = engine.prepareExternal(adapter.getPluginName(), location,
                adapter.getDataFolder().toPath().resolve("messages"));
        if (prepared == null) {
            return null;
        }
        String namespace = prepared.loaded().catalogue().namespace();
        // A module created through the legacy connector constructor has no TextEngine publication.
        for (UltiToolsPlugin module : pluginList) {
            if (namespace.equals(MessageKey.namespaceFor(module.getPluginName()))) {
                throw TextEngine.externalConflict(namespace, adapter.getPluginName(), "module '" + module.getPluginName() + "'");
            }
        }
        var catalogue = engine.publishExternal(prepared);
        adapter.setMessageCatalogue(catalogue);
        context.registerSingleton(Messages.class.getName(), engine.messagesFor(namespace));
        return catalogue;
    }

    /**
     * Registers Bukkit-facing resources only after container validation. Each inverse is recorded
     * before its registration starts, so a partially completed failing stage is undone as well.
     * Cleanup runs in reverse order, before the caller closes the container and releases ownership.
     * A cleanup failure is attached to the original exception rather than hiding it or skipping
     * the remaining inverses. This stage writes no configuration or messages; the caller writes
     * catalogue reference copies only after registration succeeds.
     */
    private void registerExternalResources(ExternalPluginAdapter adapter, SimpleContainer context) {
        String pluginName = adapter.getPluginName();
        List<Runnable> rollback = new ArrayList<>();
        try {
            if (taskManager != null) {
                rollback.add(() -> taskManager.cancelAllExternal(pluginName));
                for (Object bean : context.getSingletonValues()) {
                    taskManager.registerScheduledMethodsExternal(pluginName, bean);
                }
            }

            if (playerCacheManager != null) {
                for (Object bean : context.getSingletonValues()) {
                    rollback.add(() -> playerCacheManager.unregisterBean(bean));
                    playerCacheManager.registerBean(bean);
                }
            }

            EventBus eventBus = UltiTools.getInstance().getEventBus();
            if (eventBus != null) {
                rollback.add(() -> eventBus.unregisterAll(pluginName));
                for (Object bean : context.getSingletonValues()) {
                    registerModuleEventHandlersExternal(eventBus, pluginName, bean);
                }
            }

            CommandManager commands = UltiTools.getInstance().getCommandManager();
            rollback.add(() -> commands.unregisterAllExternal(pluginName));
            commands.registerAllExternal(adapter);
            ListenerManager listeners = UltiTools.getInstance().getListenerManager();
            rollback.add(() -> listeners.unregisterAllExternal(pluginName));
            listeners.registerAllExternal(adapter);
        } catch (RuntimeException | Error failed) {
            for (int index = rollback.size() - 1; index >= 0; index--) {
                try {
                    rollback.get(index).run();
                } catch (RuntimeException | Error cleanupFailure) {
                    if (cleanupFailure != failed) {
                        failed.addSuppressed(cleanupFailure);
                    }
                }
            }
            throw failed;
        }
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
        return Collections.unmodifiableMap(new LinkedHashMap<>(connectedExternalScanPackages));
    }

    /**
     * Register an object into {@code context} keyed by its own concrete runtime class, in
     * addition to whatever declared-type registration the caller has already done. Needed
     * because {@code SimpleContainer.registerType(Class, T)} keys by exact {@code Class}: a
     * constructor parameter declared as the connector's own concrete plugin class (rather than
     * the general {@code JavaPlugin} type) would otherwise never resolve (SILENT-16, #331).
     * <p>
     * The unchecked cast is safe: {@code instance.getClass()} is always assignable to itself, so
     * capturing it as {@code Class<T>} for the same {@code instance} of static type {@code T}
     * never mismatches at runtime.
     *
     * @param context  the container to register into
     * @param instance the object to register under its own concrete class
     * @param <T> the object's static type
     */
    @SuppressWarnings("unchecked")
    private static <T> void registerOwnType(SimpleContainer context, T instance) {
        Class<T> ownType = (Class<T>) instance.getClass();
        context.registerType(ownType, instance);
    }

    /**
     * Records {@code scope}'s owned entities in {@link #entityOwnership} where no owner is recorded
     * yet, adding each entity it recorded to {@code added} -- the records a refused registration may
     * undo (#537, gate 1). Adds to the caller's list as it goes, so an exception midway still leaves
     * the caller knowing what was recorded.
     */
    private void recordNewEntityOwnership(DataScope scope, List<Class<?>> added) {
        for (Class<?> entity : scope.getOwnedEntities()) {
            if (entityOwnership.putIfAbsent(entity, scope.getPluginName()) == null) {
                added.add(entity);
            }
        }
    }

    /**
     * Releases only this attempt's container, message publication and data ownership. No message
     * files have been written. A scope or ownership record already held by another attempt is left alone.
     */
    private void unwindRefusedExternal(ExternalPluginAdapter adapter, SimpleContainer context, @Nullable DataScope scope,
            List<Class<?>> ownershipAdded, Throwable refused) {
        try {
            context.close();
        } catch (RuntimeException | Error closeFailure) {
            try {
                refused.addSuppressed(closeFailure);
            } catch (IllegalArgumentException ignored) {
                // Throwable rejects only the same exception instance here.
            }
        }
        adapter.withdrawMessages();
        adapter.setContext(null);
        adapter.setDataScope(null);
        if (scope == null) {
            return; // Refused before any data scope or entity ownership was registered.
        }
        for (Class<?> entity : ownershipAdded) {
            entityOwnership.remove(entity, scope.getPluginName());
        }
        // By identity, not remove(key, value): DataScope's equals compares plugin name and folder,
        // so a live registration of the same plugin would compare equal and be removed with it.
        externalScopesByFolder.computeIfPresent(canonicalPath(adapter.getDataFolder()),
                (folder, registered) -> registered == scope ? null : registered);
    }

    /**
     * Unregister an external Bukkit plugin adapter from the framework.
     * Tears down the IoC container, unregisters commands/listeners, and cleans up resources.
     *
     * @param adapter the external plugin adapter
     * @since 6.2.2
     */
    public void unregisterExternal(ExternalPluginAdapter adapter) {
        try {
            unregisterExternalResources(adapter);
        } finally {
            adapter.withdrawMessages();
        }
    }

    private void unregisterExternalResources(ExternalPluginAdapter adapter) {
        String pluginName = adapter.getPluginName();
        connectedExternalScanPackages.remove(pluginName);

        // Cancel @Scheduled tasks
        if (taskManager != null) {
            taskManager.cancelAllExternal(pluginName);
        }

        // Unregister @PlayerCache beans
        if (playerCacheManager != null && adapter.getContext() != null) {
            for (Object bean : adapter.getContext().getSingletonValues()) {
                playerCacheManager.unregisterBean(bean);
            }
        }

        // Unregister @ModuleEventHandler from EventBus
        EventBus eventBus = UltiTools.getInstance().getEventBus();
        if (eventBus != null) {
            eventBus.unregisterAll(pluginName);
        }

        // Unregister this external plugin's panel message responders (WIRE-16, D-26/D-27, Plan
        // 06-08 Task 3) — the second of the two existing unload call sites; EventBus.unregisterAll
        // itself is called from both, and a responder left behind here would go on answering panel
        // requests with code whose classloader is gone, exactly like the in-process path above.
        PanelResponderRegistry panelResponderRegistry = UltiTools.getInstance().getPanelResponderRegistry();
        if (panelResponderRegistry != null) {
            panelResponderRegistry.unregisterAll(pluginName);
        }

        // Unregister commands and listeners
        UltiTools.getInstance().getCommandManager().unregisterAllExternal(pluginName);
        UltiTools.getInstance().getListenerManager().unregisterAllExternal(pluginName);

        // Close IoC container
        if (adapter.getContext() != null) {
            adapter.getContext().close();
            adapter.setContext(null);
        }

        // Clear the folder->scope registration (02-14 Task 2) so a fresh registerExternal(...) for
        // the same folder -- a legitimate reconnect -- is not refused by registerExternalScope's
        // displacement guard as if the folder were still held by a different plugin. This was
        // previously left behind entirely (a second, disclosed finding beyond the displacement
        // guard itself): unregisterExternal never removed the entry, so findScopeForDataFolder
        // kept resolving a disconnected plugin's stale scope indefinitely.
        unregisterExternalScope(adapter.getDataFolder());

        Bukkit.getLogger().log(Level.INFO,
                "[UltiTools-API] External plugin unregistered: " + pluginName);
    }

    /**
     * Scan a bean for @ModuleEventHandler methods and register them with EventBus for an external plugin.
     */
    private void registerModuleEventHandlersExternal(EventBus eventBus, String pluginName, Object bean) {
        for (Method method : bean.getClass().getMethods()) {
            ModuleEventHandler annotation = method.getAnnotation(ModuleEventHandler.class);
            if (annotation == null) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || !ModuleEvent.class.isAssignableFrom(params[0])) {
                Bukkit.getLogger().log(Level.WARNING,
                        String.format("[UltiTools-API] Invalid @ModuleEventHandler: %s#%s — must have exactly 1 ModuleEvent parameter",
                                bean.getClass().getName(), method.getName()));
                continue;
            }
            @SuppressWarnings("unchecked")
            Class<? extends ModuleEvent> eventType = (Class<? extends ModuleEvent>) params[0];
            eventBus.register(eventType, annotation.priority(), annotation.ignoreCancelled(),
                    pluginName, method, bean);
        }
    }
}
