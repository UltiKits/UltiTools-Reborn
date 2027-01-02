package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;
import static com.ultikits.ultitools.manager.StartProblems.why;
import com.ultikits.ultitools.manager.PluginManager.ModuleMessages;
import com.ultikits.ultitools.text.Arg;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.PluginDependencyResolver.CircularDependencyException;
import com.ultikits.ultitools.manager.PluginDependencyResolver.MissingDependencyException;
import com.ultikits.ultitools.manager.PluginDependencyResolver.RegistrationGraph;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;
import com.ultikits.ultitools.utils.PluginYmlReader;

final class ModuleDiscovery {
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

    /** The framework's own package, in both the dotted and the internal (slash) spelling. */
    private static final String FRAMEWORK_PACKAGE = "com.ultikits.ultitools.";

    private static final String FRAMEWORK_PACKAGE_INTERNAL = "com/ultikits/ultitools/";

    private final Supplier<Logger> logger;
    private final Supplier<org.bukkit.plugin.PluginManager> plugins;
    private final IntSupplier frameworkVersion;
    private final Predicate<String> readBooleanProperty;
    private final ModuleMessages messages;

    ModuleDiscovery(Supplier<Logger> logger, Supplier<org.bukkit.plugin.PluginManager> plugins,
            IntSupplier frameworkVersion, Predicate<String> readBooleanProperty, ModuleMessages messages) {
        this.logger = logger;
        this.plugins = plugins;
        this.frameworkVersion = frameworkVersion;
        this.readBooleanProperty = readBooleanProperty;
        this.messages = messages;
    }

    /**
     * The part of {@link PluginManager#init(ClassLoader)} after discovery: orders the discovered module classes
     * by their dependencies, registers each, and logs the load summary. Package-private so a test
     * can drive it after {@link #discoverModuleClasses(PluginManager, File)} over a folder of its own.
     *
     * <p>The summary's {@code Failed} is every module JAR of this start that did not end up loaded
     * (18-41): the JARs discovery refused, the module classes dependency resolution excluded (a
     * cycle or a missing required plugin -- absent from the sorted list), and those whose
     * registration failed. Before, it was {@code sorted - success}, which counted none of the first
     * two, so a boot that refused a module printed {@code Failed 0}. A folder whose every JAR was
     * refused still prints the summary; {@code No UltiTools plugin found.} is kept for a folder with
     * no module JAR at all.
     */
    void loadDiscoveredModules(PluginManager manager) {
        Map<Path, PluginYmlReader.PluginYmlInfo> descriptors = new HashMap<>();
        manager.moduleJarAdmission.entries().forEach((path, entry) -> descriptors.put(path, entry.getMetadata()));
        PluginYmlReader.Startup.run(descriptors, () -> registerDiscoveredModules(manager));
    }

    private void registerDiscoveredModules(PluginManager manager) {
        int success = 0;
        if (manager.pluginClassList.isEmpty() && manager.discoveryRefusals == 0) {
            logger.get().log(Level.INFO, "[UltiTools-API] No UltiTools plugin found.");
            return;
        }
        logger.get().log(Level.INFO, String.format("[UltiTools-API] %d UltiTools plugin(s) found.", manager.pluginClassList.size()));

        // Sort plugins by dependencies using Kahn's algorithm
        RegistrationGraph graph = new RegistrationGraph();
        var sortedPlugins = sortPluginsByDependencies(manager, manager.pluginClassList, graph);
        recordExcluded(manager, sortedPlugins, graph);
        Map<String, String> blockedBy = new HashMap<>();
        for (Class<? extends UltiToolsPlugin> pluginClass : sortedPlugins) {
            String id = pluginClass.getName();
            String dependency = blockedBy.get(id);
            if (dependency != null) {
                Diagnostic refusal = graph.dependencyFailed(id, dependency, bootstrapRefusalHint(manager,
                        ModuleEntityDiscovery.resolveOwnJarFile(pluginClass), true));
                logger.get().log(Level.SEVERE, refusal.render());
                manager.startProblems.moduleFailed(pluginClass, null, new StartProblems.Refusal(refusal, null));
            } else if (manager.register(pluginClass)) {
                success++;
                continue;
            }
            // Both failed registrations and skipped modules block their own hard dependents.
            for (String dependent : graph.hardDependents.getOrDefault(id, Set.of())) {
                blockedBy.putIfAbsent(dependent, id);
            }
        }
        logger.get().log(Level.INFO, "[UltiTools-API] Plugin Loading completed.");
        logger.get().log(
                Level.INFO,
                String.format("[UltiTools-API] Succeeded loaded %d, Failed %d.", success,
                        manager.discoveryRefusals + manager.pluginClassList.size() - success)
        );
        manager.referenceCheck.start(List.copyOf(manager.pluginList), manager.moduleJarAdmission.usablePlugins());
    }

    /** Records each module that dependency resolution left out; one log paragraph names them all together. */
    private static void recordExcluded(PluginManager manager, List<Class<? extends UltiToolsPlugin>> sorted,
            RegistrationGraph graph) {
        for (Class<? extends UltiToolsPlugin> excluded : manager.pluginClassList) {
            if (!sorted.contains(excluded)) {
                String id = excluded.getName();
                manager.startProblems.moduleFailed(excluded, null, new StartProblems.Refusal(
                        graph.refusals.getOrDefault(id, StartProblems.UNKNOWN.reason()),
                        graph.afterCycle.contains(id) ? StartProblem.Kind.AFTER_CYCLE : null,
                        graph.toldHow.contains(id) ? StartProblems.adviceAbove() : null));
            }
        }
    }

    /**
     * Lists the modules folder once and reads each module JAR's declared main class, adding every
     * class that loads to {@code pluginClassList}. Package-private so a test can drive the scan over
     * a folder of its own.
     *
     * @param pluginFolder the modules folder
     * @return {@code false} when the folder could not be listed
     */
    boolean discoverModuleClasses(PluginManager manager, File pluginFolder) {
        File[] plugins = com.ultikits.ultitools.utils.ModuleFileTransactions.moduleJars(pluginFolder);
        if (plugins == null) {
            return false;
        }

        logger.get().log(Level.INFO, "[UltiTools-API] Found " + plugins.length + " file(s):");

        int refused = 0;
        for (File file : plugins) {
            int copiesBefore = manager.duplicateCopiesSkipped;
            var attempt = StartProblems.<Class<? extends UltiToolsPlugin>>attempt(
                    () -> manager.loadPluginMainClass(manager.classLoader, file));
            Class<? extends UltiToolsPlugin> pluginClass = attempt.result();
            if (pluginClass != null) {
                manager.pluginClassList.add(pluginClass);
            } else if (manager.duplicateCopiesSkipped == copiesBefore) {
                refused++;
                var admission = manager.moduleJarAdmission.entries().get(file.toPath().toAbsolutePath().normalize());
                manager.startProblems.jarFailed(file, admission == null ? null : admission.getMetadata(), attempt.refusal());
            }
        }
        manager.discoveryRefusals = refused;
        warnOnDuplicateModuleJars(manager);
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
    void warnOnDuplicateModuleJars(PluginManager manager) {
        for (Map.Entry<String, List<File>> duplicate : manager.moduleJarIndex.duplicates().entrySet()) {
            File supplier = manager.moduleJarIndex.supplierOf(duplicate.getKey());
            if (supplier == null) {
                continue;
            }
            List<String> names = new ArrayList<>();
            StringBuilder bootstrapHints = new StringBuilder();
            for (File jar : duplicate.getValue()) {
                names.add(jar.getName());
                if (!ModuleEntityDiscovery.canonicalPath(jar).equals(ModuleEntityDiscovery.canonicalPath(supplier))) {
                    bootstrapHints.append(bootstrapRefusalHint(manager, jar, true));
                }
            }
            logger.get().log(Level.WARNING, new Diagnostic(ErrorCode.MODULE_DUPLICATE_COPY,
                    messages.render(MODULE_DUPLICATE_MAIN_CLASS,
                            Arg.string("main_class", String.valueOf(duplicate.getKey())),
                            Arg.string("jars", String.join(", ", names)), Arg.string("loaded_from", supplier.getName()))
                            + bootstrapHints)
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
    static boolean isDuplicateCopy(PluginManager manager, File pluginJar, File supplier, String mainClassName) {
        File folder = pluginJar.getAbsoluteFile().getParentFile();
        File supplierFolder = supplier.getAbsoluteFile().getParentFile();
        return folder != null && supplierFolder != null
                && ModuleEntityDiscovery.canonicalPath(folder).equals(ModuleEntityDiscovery.canonicalPath(supplierFolder))
                && manager.moduleJarAdmission.inspect(supplier).isApiAllowed()
                && mainClassName.equals(manager.moduleJarAdmission.inspect(supplier).getMetadata().getMain());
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
     * the late check in {@link ModuleRegistration#logPluginInitializationFailure(Class, String, Throwable)}.
     *
     * @param pluginYml    the module's own {@code plugin.yml}
     * @param fallbackName the name to log when the {@code plugin.yml} has no {@code name:}
     * @return {@code true} when the module was refused and the line logged
     */
    boolean refusesForUninstalledRequiredPlugin(PluginYmlReader.PluginYmlInfo pluginYml,
            String fallbackName) {
        return refusesForUninstalledRequiredPlugin(pluginYml, fallbackName, () -> "");
    }

    boolean refusesForUninstalledRequiredPlugin(PluginYmlReader.PluginYmlInfo pluginYml,
            String fallbackName, Supplier<String> bootstrapHint) {
        List<String> missing = new ArrayList<>();
        for (String required : pluginYml.getDepend()) {
            if (required != null && !required.trim().isEmpty()
                    && plugins.get().getPlugin(required) == null) {
                missing.add(required);
            }
        }
        if (missing.isEmpty()) {
            return false;
        }
        logMissingRequiredPlugins(pluginYml.getName() != null ? pluginYml.getName() : fallbackName,
                missing, bootstrapHint.get());
        return true;
    }

    /** Logs the one {@link ManagerKeys#MODULE_MISSING_REQUIRED_PLUGIN} line, without a trace (#554). */
    void logMissingRequiredPlugins(String moduleName, List<String> missing) {
        logMissingRequiredPlugins(moduleName, missing, "");
    }

    void logMissingRequiredPlugins(String moduleName, List<String> missing, String bootstrapHint) {
        logger.get().log(Level.WARNING, why(new Diagnostic(ErrorCode.PLUGIN_DEPENDENCY_ERROR,
                messages.render(MODULE_MISSING_REQUIRED_PLUGIN, Arg.string("module", String.valueOf(moduleName)),
                        Arg.string("plugins", String.join(", ", missing))) + bootstrapHint)).render());
    }

    String bootstrapRefusalHint(PluginManager manager, @Nullable File jar, boolean nameJar) {
        if (jar == null || !manager.moduleJarAdmission.shouldWarnAboutBootstrapContributions(jar)) {
            return "";
        }
        return " " + (nameJar ? "'" + jar.getName() + "': " : "")
                + messages.render(MODULE_BOOTSTRAP_RAN_BEFORE_REFUSAL);
    }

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
     * during the scan; this method accepts only failures that name the framework, because here the
     * module is refused outright and the line tells the operator what to replace.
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
     * The direction of the advice comes from the same comparison {@link ModuleRegistration#isUltiToolsVersionCompatible}
     * applies after instantiation ({@link #requiresNewerFramework}): a module whose declared
     * {@code api-version} is above the installed framework's was built for a newer UltiTools-API,
     * so the occurrence identifies the installed and required levels. In every other case -- an {@code api-version} equal
     * to or below the framework's, an absent or non-integer {@code api-version}, or a framework level
     * that cannot be read -- the direction is not known (a module built for a newer UltiTools-API may
     * not have raised its {@code api-version}), so the line names what to do in either case.
     */
    String frameworkApiMismatchRefusal(File pluginJar, PluginYmlReader.PluginYmlInfo ymlInfo,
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
                + mainClassName + "', but it is " + ModuleScanDiagnostics.OLDER_API_CAUSE
                + " -- refusing to load. " + ModuleScanDiagnostics.COMPATIBILITY_POINTER + " Cause: "
                + failure.getClass().getName() + ": " + failure.getMessage();
    }

    /**
     * Whether a module declaring {@code moduleApiVersion} needs a newer framework than one at
     * {@code frameworkApiVersion}. The single definition of that comparison: both the post-load
     * gate {@link ModuleRegistration#isUltiToolsVersionCompatible} and the load-failure wording use it.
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
    Integer installedFrameworkApiVersion() {
        try {
            return frameworkVersion.getAsInt();
        } catch (RuntimeException e) {
            return null;
        }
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
    List<Class<? extends UltiToolsPlugin>> sortPluginsByDependencies(PluginManager manager,
            List<Class<? extends UltiToolsPlugin>> plugins) {

        return sortPluginsByDependencies(manager, plugins, new RegistrationGraph());
    }

    private List<Class<? extends UltiToolsPlugin>> sortPluginsByDependencies(PluginManager manager,
            List<Class<? extends UltiToolsPlugin>> plugins, RegistrationGraph graph) {
        if (readBooleanProperty.test(LEGACY_PLUGIN_LOADING_PROPERTY)) {
            logger.get().log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_LEGACY_LOAD_ORDER_ACTIVE,
                    "Legacy unsorted plugin load order is ACTIVE because -Dultitools.useLegacyPluginLoading=true "
                            + "is set on the command line. Dependency resolution is skipped entirely; modules load "
                            + "in file-name order and may fail to initialize if they rely on load order.").render());
            return new ArrayList<>(plugins);
        }

        PluginDependencyResolver resolver = new PluginDependencyResolver(logger.get(), PluginsFolderModules::hintForMissing);

        try {
            List<Class<? extends UltiToolsPlugin>> sorted = resolver.resolve(plugins, graph);
            logger.get().log(Level.INFO, "[UltiTools-API] Plugin load order resolved successfully.");
            return sorted;
        } catch (CircularDependencyException e) {
            logCycleDiagnosis(e.getCyclePaths());
            logger.get().log(Level.SEVERE,
                "[UltiTools-API] The cycle members and their dependents are excluded from this "
                    + "load; every other module still loads. Set "
                    + "-Dultitools.useLegacyPluginLoading=true to restore the old unsorted load "
                    + "order instead (not recommended: modules may fail to initialize in an "
                    + "unpredictable order)." + dependencyRefusalHints(manager, plugins, e.getSortedPrefix()));
            return new ArrayList<>(e.getSortedPrefix());
        } catch (MissingDependencyException e) {
            logger.get().log(Level.SEVERE,
                "[UltiTools-API] A required plugin dependency is missing.");
            logger.get().log(Level.SEVERE, e.getMessage());
            if (e.getCyclePaths().isEmpty()) {
                logger.get().log(Level.SEVERE,
                    "[UltiTools-API] The declaring module and its dependents are excluded from this "
                        + "load; every other module still loads. Set "
                        + "-Dultitools.useLegacyPluginLoading=true to restore the old unsorted load "
                        + "order instead (not recommended: modules may fail to initialize in an "
                        + "unpredictable order)." + dependencyRefusalHints(manager, plugins, e.getSortedPrefix()));
                return new ArrayList<>(e.getSortedPrefix());
            }
            // #676: an independent cycle in the same start. The baseline exclusion sentence would
            // be false here (the cycle members are excluded too), so name the cycles and every
            // module that is not loaded instead.
            logCycleDiagnosis(e.getCyclePaths());
            logger.get().log(Level.SEVERE,
                "[UltiTools-API] The declaring module, its dependents, the cycle members and every "
                    + "module ordered after them are excluded from this load; every other module "
                    + "still loads. Set -Dultitools.useLegacyPluginLoading=true to restore the old "
                    + "unsorted load order instead (not recommended: modules may fail to initialize "
                    + "in an unpredictable order).");
            logger.get().log(Level.SEVERE,
                "[UltiTools-API] Not loaded: "
                    + String.join(", ", new TreeSet<>(e.getRefusedPlugins())) + "."
                    + dependencyRefusalHints(manager, plugins, e.getSortedPrefix()));
            return new ArrayList<>(e.getSortedPrefix());
        }
    }

    private String dependencyRefusalHints(PluginManager manager, List<Class<? extends UltiToolsPlugin>> candidates,
            List<Class<? extends UltiToolsPlugin>> sortedPrefix) {
        var retained = new HashSet<>(sortedPrefix);
        return String.join("", candidates.stream().filter(candidate -> !retained.contains(candidate))
                .map(ModuleEntityDiscovery::resolveOwnJarFile).map(jar -> bootstrapRefusalHint(manager, jar, true)).toList());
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
        logger.get().log(Level.SEVERE, new Diagnostic(ErrorCode.PLUGIN_CIRCULAR_DEPENDENCY,
                "Circular dependency detected among plugins: " + String.join("; ", cyclePaths.stream()
                        .map(cycle -> String.join(" -> ", cycle)).toList()) + ".")
                .render());
        for (List<String> cyclePath : cyclePaths) {
            logger.get().log(Level.SEVERE,
                "[UltiTools-API]   Loop: " + String.join(" -> ", cyclePath));
            logger.get().log(Level.SEVERE,
                "[UltiTools-API]   Please have the author of '" + cyclePath.get(0)
                    + "' fix the circular dependency.");
        }
    }
}
