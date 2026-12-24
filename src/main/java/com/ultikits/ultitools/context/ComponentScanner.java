package com.ultikits.ultitools.context;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Method;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Collectors;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.validation.CmdTargetComposition;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Bean;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.Configuration;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.command.BrigadierCommand;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.ModuleScanDiagnostics;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Component scanner to find and register components.
 * <p>
 * A scan runs in two phases (decision P-07). The discovery phase walks every requested package,
 * registers a bean definition for each component class, and only collects {@code @Configuration}
 * classes, in discovery order. The assembly phase then instantiates each collected configuration
 * class and its {@code @Bean} products. So no configuration class or {@code @Bean} product is
 * created before the last definition of the requested packages is registered, and a product that
 * needs a {@code @Service} loads whatever order the JAR or directory lists the two classes in
 * (C51). This mirrors Spring, which registers every bean definition, {@code @Bean} methods
 * included, before it creates singletons. Between two {@code @Bean} products the order is still
 * the discovery order: one product that needs another product declared later is a documented
 * limitation of {@code registerSingleton} (WR-02), unchanged here.
 * <p>
 * A configuration class that fails to link while the assembly phase creates it (a
 * {@link LinkageError}: a failing static initializer, a {@code @Bean} signature naming a class of a
 * missing optional plugin) is skipped exactly like a class that fails to load during discovery: a
 * {@code WARNING} naming it, and the class counted in the package's one {@code SEVERE} summary,
 * which is therefore emitted after the assembly phase. The rest of the module still loads.
 * <p>
 * A configuration class the container already created when the assembly phase reaches it (a
 * configuration class assembled before it needed it, or the same class discovered through two
 * overlapping requested packages) is reused, not constructed again; its {@code @Bean} methods run
 * once.
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // IoC container invokes @Bean factory methods
@ApiStatus.Internal
public class ComponentScanner {
    private static final Logger LOGGER = Logger.getLogger(ComponentScanner.class.getName());

    private final SimpleContainer container;
    private final Supplier<ConfigOwner> configOwner;
    private final Set<Class<?>> warnedClasses = new HashSet<>();
    private final Map<Class<?>, String> pendingConstructorDiagnostics = new LinkedHashMap<>();
    /** The classes this scan skipped for {@code @ConditionalOnPlugin}, with the plugins each one lacks. */
    private final Map<String, List<String>> skippedForPlugins = new TreeMap<>();
    private @Nullable PluginConditions pluginConditions;
    /** The definition recorder exists only for a test module with requested replacements. */
    private final @Nullable TestBeanReplacements testReplacements;

    public ComponentScanner(SimpleContainer container) {
        this(container, null);
    }

    /** The ordinary scanner has no test replacement plan. */
    ComponentScanner(SimpleContainer container, @Nullable TestBeanReplacements testReplacements) {
        this(container, testReplacements, container::conditionalConfigOwner);
    }

    ComponentScanner(SimpleContainer container, @Nullable TestBeanReplacements testReplacements,
            Supplier<ConfigOwner> configOwner) {
        this.container = container;
        this.testReplacements = testReplacements;
        this.configOwner = configOwner;
    }

    /**
     * Scan packages for components: first discover every requested package, registering the
     * component definitions it holds, then create the {@code @Configuration} classes found, in
     * discovery order, together with their {@code @Bean} products.
     *
     * @param basePackages packages to scan
     */
    public void scanPackages(String... basePackages) {
        scanPackages(null, basePackages);
    }

    /**
     * Scans the requested packages in the entry point's own class directory only.
     *
     * @param root the entry point's defining class directory
     * @param owner loader that defines the entry point and resolves classes in that directory
     * @param basePackages packages to discover before assembling their configuration classes
     */
    public void scanClassDirectory(Path root, ClassLoader owner, String... basePackages) {
        var source = PluginCodeSource.fromPath(root);
        scanSources(source == null || !source.isDirectory() ? List.of() : List.of(source), owner,
                root.toString(), basePackages);
    }

    void scanSources(List<PluginCodeSource> sources, ClassLoader owner, String pluginName, String... basePackages) {
        String label = container.diagnosticOwnerLabel();
        scanOwnedSources(sources, owner, label == null ? "Scan source '" + pluginName + "'" : label, basePackages);
    }

    void scanOwnedSources(List<PluginCodeSource> sources, ClassLoader loader, String ownerLabel, String... basePackages) {
        scanPackages(new SourceScope(sources, loader, ownerLabel, new HashSet<>()), basePackages);
    }

    private record SourceScope(List<PluginCodeSource> sources, ClassLoader loader, String ownerLabel,
                               Set<String> reportedShadows) {
        String packageLabel(String basePackage) {
            return ownerLabel + " (package '" + basePackage + "')";
        }
    }

    private void scanPackages(@Nullable SourceScope scope, String... basePackages) {
        List<Class<?>> configurationClasses = new ArrayList<>();
        // The package each configuration class was discovered in, by index: its diagnostics name.
        List<String> configurationPackages = new ArrayList<>();
        Set<String> discovered = new LinkedHashSet<>();
        try {
            for (String basePackage : basePackages) {
                String label = scope == null ? "Package '" + basePackage + "'" : scope.packageLabel(basePackage);
                discovered.add(label);
                discoverPackage(basePackage, configurationClasses, scope);
                while (configurationPackages.size() < configurationClasses.size()) {
                    configurationPackages.add(label);
                }
            }
            if (testReplacements != null) {
                testReplacements.install(configurationClasses, this::resolveBeanNames);
                pendingConstructorDiagnostics.forEach((clazz, name) -> {
                    Object singleton = container.getSingleton(name, false);
                    if (singleton == null || !container.isTestStandIn(singleton)) {
                        warnIgnoredAutowired(clazz, diagnosticPrefix(), clazz::getDeclaredConstructors);
                    }
                });
            }
            for (int i = 0; i < configurationClasses.size(); i++) {
                assembleConfiguration(configurationClasses.get(i), configurationPackages.get(i));
            }
        } finally {
            reportSkippedForPlugins();
            pluginConditions = null;
            warnedClasses.clear();
            pendingConstructorDiagnostics.clear();
            // D-19: one SEVERE summary per requested package, if (and only if) a class of it was
            // skipped, in discovery or in assembly. A healthy scan never invokes the emitter at
            // all -- see ModuleScanDiagnostics' own class javadoc.
            for (String label : discovered) {
                ModuleScanDiagnostics.emitSummary(label);
            }
        }
    }

    /**
     * Scan a single package for components; the same two phases as {@link #scanPackages}.
     *
     * @param basePackage package to scan
     */
    public void scanPackage(String basePackage) {
        scanPackages(basePackage);
    }

    /**
     * The discovery phase for one package: registers its component definitions and appends its
     * {@code @Configuration} classes to {@code configurationClasses}, creating none of them.
     *
     * @param basePackage          package to scan
     * @param configurationClasses collects the configuration classes found, in discovery order
     * @param scope the plugin's code sources, or null to retain class-loader resource lookup
     */
    private void discoverPackage(String basePackage, List<Class<?>> configurationClasses, @Nullable SourceScope scope) {
        try {
            if (scope != null) {
                discoverSourcePackage(basePackage, configurationClasses, scope);
                return;
            }
            ClassLoader classLoader = container.getClassLoader() != null ?
                container.getClassLoader() : UltiTools.getJavaPluginClassLoader();

            String path = basePackage.replace('.', '/');
            URL resource = classLoader.getResource(path);

            if (resource != null) {
                String protocol = resource.getProtocol();
                if ("file".equals(protocol)) {
                    // Classes on disk (development mode)
                    File directory = CodeSourceLocations.toFile(resource);
                    if (directory.exists()) {
                        scanDirectory(directory, basePackage, classLoader, basePackage, configurationClasses);
                    }
                } else if ("jar".equals(protocol)) {
                    // Classes inside a JAR file (production mode)
                    scanJar(resource, basePackage, classLoader, configurationClasses);
                }
            }
        } catch (ContainerException | ConfigurationException e) {
            // A @Final contract violation is a hard failure and must abort module loading - the
            // catch-all below would otherwise log it and let scanning continue as if nothing
            // happened. See issue #190. The same holds for a @ConditionalOnConfig path the file
            // writes in two forms (#612): the module is refused, naming the file and the path.
            throw e;
        } catch (Exception e) {
            // Skip-and-continue: the scan moves on to the next package, so this is an
            // expected-shape event (a missing/unreadable package), not a registration
            // failure - logged at WARNING and never forwarded to the UltiPanel dashboard
            // (D-24).
            Diagnostic.fromCause(ErrorCode.BEAN_PACKAGE_SCAN_FAILED, "Failed to scan package " + basePackage + ".", e)
                    .log(LOGGER, Level.WARNING, e);
        }
        // The D-19 summary for this package is emitted by scanPackages, after the assembly phase,
        // so a configuration class skipped there is counted in the same one summary.
    }

    private void discoverSourcePackage(String basePackage, List<Class<?>> configurationClasses,
            SourceScope scope) throws IOException {
        boolean foundClasses = false;
        for (PluginCodeSource source : scope.sources()) {
            List<String> classNames = source.classNames(basePackage);
            foundClasses |= !classNames.isEmpty();
            for (String className : classNames) {
                if (lacksPlugin(className, scope.loader())) {
                    continue;
                }
                try {
                    Class<?> clazz = scope.loader().loadClass(className);
                    if (source.defines(clazz)) {
                        processClass(clazz, configurationClasses);
                    } else if (scope.reportedShadows().add(className)) {
                        LOGGER.warning(() -> scope.ownerLabel() + " skipped scanned class " + className
                                + ": it is shadowed by a definition outside " + source.path() + ".");
                    }
                } catch (ClassNotFoundException | LinkageError e) {
                    ModuleScanDiagnostics.recordSkippedClass(scope.packageLabel(basePackage), className, e);
                    logSkippedClass(scope.packageLabel(basePackage), className, e);
                }
            }
        }
        if (!foundClasses) {
            LOGGER.warning(() -> scope.ownerLabel() + " has no classes in scan package '"
                    + basePackage + "' in its own code sources; the package was skipped.");
        }
    }

    /**
     * The production JAR scan's package predicate, also used by module audit classification.
     * The entry name is slash-separated; the base package has the scanner's normal dotted form.
     *
     * @param entryName class or entry name, in internal slash-separated form
     * @param basePackage requested scan package
     * @return whether the entry is in the requested scan scope
     */
    @ApiStatus.Internal
    public static boolean matchesPackage(String entryName, String basePackage) {
        return entryName.startsWith(basePackage.replace('.', '/') + "/");
    }

    /**
     * Scan inside a JAR file for class files.
     */
    private void scanJar(URL resource, String basePackage, ClassLoader classLoader,
            List<Class<?>> configurationClasses) {
        try {
            JarURLConnection jarConnection = (JarURLConnection) resource.openConnection();
            JarFile jarFile = jarConnection.getJarFile();
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String entryName = entry.getName();

                if (matchesPackage(entryName, basePackage) && entryName.endsWith(".class") && !entry.isDirectory()) {
                    String className = entryName
                            .replace('/', '.')
                            .replace(".class", "");
                    if (lacksPlugin(className, classLoader)) {
                        continue;
                    }
                    try {
                        Class<?> clazz = classLoader.loadClass(className);
                        processClass(clazz, configurationClasses);
                    } catch (ClassNotFoundException | LinkageError e) {
                        // Skip-and-continue: the rest of the package still registers (D-25,
                        // D-26). LinkageError covers NoClassDefFoundError,
                        // UnsupportedClassVersionError and ExceptionInInitializerError with one
                        // clause - the same union scanDirectory uses below, so the same missing
                        // class behaves identically on both scan modes. D-19 escalates the
                        // diagnostics without overturning D-25/D-26's skip-and-continue: the
                        // WARNING is still logged, now as a coded diagnostic with fix and docs lines,
                        // and this class is also accumulated so
                        // scanPackages' finally block can emit one loud, named summary for the
                        // whole module once its scan finishes.
                        ModuleScanDiagnostics.recordSkippedClass("Package '" + basePackage + "'", className, e);
                        logSkippedClass("Package '" + basePackage + "'", className, e);
                    }
                }
            }
        } catch (IOException e) {
            // Skip-and-continue: the scan moves on to the next package (D-24).
            Diagnostic.fromCause(ErrorCode.BEAN_PACKAGE_SCAN_FAILED,
                    "Failed to scan JAR resource " + resource + " for package " + basePackage + ".", e)
                    .log(LOGGER, Level.WARNING, e);
        }
    }

    /**
     * Scan directory for class files.
     *
     * @param directory   the directory to scan
     * @param packageName the dotted package name for {@code directory}, growing with each
     *                    recursive descent into a subdirectory
     * @param classLoader the class loader to load discovered classes with
     * @param moduleName  the D-19 diagnostic identifier for this scan -- fixed at the original
     *                    {@code basePackage} for the whole recursion, deliberately NOT the
     *                    per-recursion {@code packageName} above, so a class three subdirectories
     *                    deep is still attributed to the same module {@code scanPackages}'
     *                    {@code finally} block will emit a summary for
     * @param configurationClasses collects the configuration classes found, in discovery order
     */
    private void scanDirectory(File directory, String packageName, ClassLoader classLoader, String moduleName,
            List<Class<?>> configurationClasses) {
        File[] files = directory.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    scanDirectory(file, packageName + "." + file.getName(), classLoader, moduleName,
                            configurationClasses);
                } else if (file.getName().endsWith(".class")) {
                    String className = packageName + "." + file.getName().substring(0, file.getName().length() - 6);
                    if (lacksPlugin(className, classLoader)) {
                        continue;
                    }
                    try {
                        Class<?> clazz = classLoader.loadClass(className);
                        processClass(clazz, configurationClasses);
                    } catch (ClassNotFoundException | LinkageError e) {
                        // Skip-and-continue: the rest of the package still registers (D-25,
                        // D-26). Same union as scanJar's per-class catch above - the same
                        // missing/unlinkable class must behave identically on both scan modes,
                        // rather than one skipping a class and the other killing the package.
                        // D-19 escalates the diagnostics without overturning D-25/D-26's
                        // skip-and-continue -- see the matching comment in scanJar above.
                        ModuleScanDiagnostics.recordSkippedClass("Package '" + moduleName + "'", className, e);
                        logSkippedClass("Package '" + packageName + "'", className, e);
                    }
                }
            }
        }
    }

    /**
     * Decides {@code @ConditionalOnPlugin} from the class file. Every discovery path calls this before
     * it loads the class, because the class may refer to types of a plugin that is not installed.
     */
    private boolean lacksPlugin(String className, ClassLoader classLoader) {
        if (pluginConditions == null) {
            pluginConditions = new PluginConditions(classLoader);
        }
        List<String> missing = pluginConditions.missingPlugins(className);
        if (missing.isEmpty()) {
            return false;
        }
        skippedForPlugins.put(className, missing);
        return true;
    }

    /** Logs one line per scan. A nested class is covered by the entry of its enclosing class. */
    private void reportSkippedForPlugins() {
        if (skippedForPlugins.isEmpty()) {
            return;
        }
        String classes = skippedForPlugins.entrySet().stream()
                .filter(entry -> !isNestedInSkippedClass(entry.getKey()))
                .map(entry -> entry.getKey() + " (" + String.join(", ", entry.getValue()) + ")")
                .collect(Collectors.joining("; "));
        LOGGER.info(() -> diagnosticPrefix() + "skipped classes whose @ConditionalOnPlugin plugins are not installed: "
                + classes + ".");
        skippedForPlugins.clear();
    }

    private boolean isNestedInSkippedClass(String className) {
        for (int end = className.lastIndexOf('$'); end > 0; end = className.lastIndexOf('$', end - 1)) {
            if (skippedForPlugins.containsKey(className.substring(0, end))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Process a class for component annotations.
     * <p>
     * A final contract violation, malformed alias, conflicting component name or ambiguous
     * configuration path must abort the host scan. Ordinary registration failures are logged
     * and isolated to the affected class.
     * <p>
     * A {@code @Configuration} class is only collected here; {@link #scanPackages} creates it and
     * its {@code @Bean} products after every requested package has been discovered (P-07). A
     * {@link ContainerException} from that later step still aborts the scan the same way.
     *
     * @param clazz                the discovered class
     * @param configurationClasses collects the configuration classes found, in discovery order
     */
    private void processClass(Class<?> clazz, List<Class<?>> configurationClasses) {
        // The @Final contract is checked before anything else, including @ConditionalOnConfig:
        // extending a sealed type is a violation whether or not this particular class ends up
        // registered. See issue #190.
        List<String> finalViolations = FinalContractValidator.validate(clazz);
        if (!finalViolations.isEmpty()) {
            StringBuilder message = new StringBuilder("@Final contract violation:");
            for (String violation : finalViolations) {
                message.append("\n  - ").append(violation);
            }
            throw new ContainerException(ErrorCode.BEAN_CREATION_FAILED, message.toString());
        }

        // Check @ConditionalOnConfig before registering anything
        if (clazz.isAnnotation() || !shouldRegister(clazz)) {
            return;
        }

        // Check for component annotations
        if (isComponent(clazz)) {
            registerComponent(clazz);
        }

        // Configuration classes are created after discovery, in discovery order (P-07)
        if (clazz.isAnnotationPresent(Configuration.class)) {
            configurationClasses.add(clazz);
        }
    }

    /**
     * Check if a class should be registered based on @ConditionalOnConfig.
     * <p>
     * Delegates to {@link ConditionalRegistrationEvaluator}, the single shared implementation
     * of this decision (D-17). This is the only call site of that evaluator in {@code src/main}
     * (verified: {@code ListenerManager} and {@code CommandManager} have no package-scan
     * overload that consults it), so this scanner is the one place the annotation needs to be
     * honoured correctly.
     *
     * @param clazz the class to check
     * @return true if the class should be registered
     */
    private boolean shouldRegister(Class<?> clazz) {
        return ConditionalRegistrationEvaluator.shouldRegisterForOwner(clazz, configOwner);
    }

    /**
     * Check if class is a component.
     */
    private boolean isComponent(Class<?> clazz) {
        return clazz.isAnnotationPresent(Component.class) ||
               clazz.isAnnotationPresent(Service.class) ||
               clazz.isAnnotationPresent(EventListener.class) ||
               hasComponentAnnotation(clazz);
    }

    /**
     * Check if class has a meta-component annotation, anywhere on its whole annotation tree.
     * <p>
     * Widened from the previous hand-written implementation (D-03, 03-02), which inspected only
     * the annotations declared directly on the class and only one meta-annotation level deep, so
     * a stereotype annotation composed two levels above {@code @Component} was not recognised.
     * {@link MergedAnnotationResolver#isPresent} walks the full annotation tree, so it now is.
     * This is intentional -- a composed stereotype annotation exists precisely to be recognised --
     * and is recorded against {@code COMPATIBILITY.md}'s behaviour-change criterion by 03-10.
     * <p>
     * <b>Exception: a {@link UltiToolsPlugin} subclass is never treated as a component here</b>,
     * regardless of what its annotation tree resolves to. {@code @UltiToolsModule} composes
     * {@code @Configuration}, which is itself meta-annotated {@code @Component} -- so an
     * unqualified whole-tree walk would also match every module's own main class. That class is
     * already constructed by {@code PluginManager} *before* this scan runs (its `plugin.yml`
     * metadata has to be read first), and {@code PluginManager} registers it as a singleton right
     * *after* the scan, under its raw {@code Class.getSimpleName()} as the bean name.
     * {@code ComponentScanner}'s own bean-naming
     * convention decapitalizes that same name, so the two registrations never collide, and
     * treating the module main class as a scannable {@code @Component} would register a *second*
     * bean definition for it under the decapitalized name -- which {@code preInstantiateSingletons}
     * would then construct via reflection, re-running the module's entire no-arg constructor
     * (`plugin.yml` re-parse, resource re-copy, a second config-entity registration under an
     * orphaned plugin instance) a second time. Excluded here rather than in {@link #isComponent},
     * whose own four-way disjunction stays untouched (D-03 scope).
     */
    private boolean hasComponentAnnotation(Class<?> clazz) {
        if (UltiToolsPlugin.class.isAssignableFrom(clazz)) {
            return false;
        }
        return MergedAnnotationResolver.isPresent(clazz, Component.class);
    }

    /**
     * Register a component class.
     * <p>
     * For a class carrying {@code @CmdExecutor}, the {@code @CmdTarget} class-versus-method
     * composition is checked here - pure reflection, before {@code registerBeanDefinition}, and
     * inside this method's own try/catch - because this is the isolation primitive: a check that
     * lived in {@code processClass} (no try/catch, aborts the whole scan) or in the executor's
     * own constructor (runs inside {@code preInstantiateSingletons}, no per-bean isolation, would
     * fail the whole plugin) would take down every command in the module instead of just this
     * one class. See T-01-01b in this plan's threat model and D-03.
     */
    private void registerComponent(Class<?> clazz) {
        try {
            if (MergedAnnotationResolver.isPresent(clazz, CmdExecutor.class)) {
                List<String> violations = CmdTargetComposition.check(clazz);
                if (!violations.isEmpty()) {
                    for (String violation : violations) {
                        // A refusal is a registration failure (SEVERE), even though there is no
                        // exception object to attach - the class was refused, not merely skipped.
                        LOGGER.log(Level.SEVERE, new Diagnostic(ErrorCode.COMMAND_TARGET_COMPOSITION_INVALID,
                                "Refused to register command class due to ambiguous @CmdTarget composition: "
                                        + violation).render());
                    }
                    return;
                }
            }
            String beanName = getBeanName(clazz);
            BeanDefinition definition = new SimpleContainer.ScannedDefinition(clazz, beanName);
            container.registerBeanDefinition(beanName, definition);
            if (testReplacements != null) {
                testReplacements.recordComponent(clazz, beanName);
            }
            warnIgnoredAnnotations(clazz, beanName);
        } catch (SimpleContainer.ComponentNameConflict conflict) {
            throw conflict;
        } catch (Exception e) {
            // A registration failure, not a skip - reported to the panel (D-24).
            Diagnostic.fromCause(ErrorCode.BEAN_CREATION_FAILED, "Failed to register component: " + clazz.getName(), e)
                    .log(LOGGER, Level.SEVERE, e);
        }
    }

    private void warnIgnoredAnnotations(Class<?> clazz, @Nullable String constructorBeanName) {
        if (!warnedClasses.add(clazz)) {
            return;
        }
        String prefix = diagnosticPrefix();
        if (!BaseCommandExecutor.class.isAssignableFrom(clazz) && !BrigadierCommand.class.isAssignableFrom(clazz)
                && MergedAnnotationResolver.isPresent(clazz, CmdExecutor.class)) {
            LOGGER.warning(() -> prefix + clazz.getName() + " has @CmdExecutor but will not be registered as a command. "
                    + "To register an annotation-driven command, extend BaseCommandExecutor.");
        }
        warnIgnoredAutowired(clazz, prefix, clazz::getDeclaredMethods);
        if (constructorBeanName != null) {
            if (testReplacements == null) {
                warnIgnoredAutowired(clazz, prefix, clazz::getDeclaredConstructors);
            } else {
                pendingConstructorDiagnostics.put(clazz, constructorBeanName);
            }
        }
    }

    private String diagnosticPrefix() {
        String owner = container.diagnosticOwnerLabel();
        return owner == null ? "" : owner + ": ";
    }

    private static void warnIgnoredAutowired(Class<?> clazz, String prefix, Supplier<? extends Executable[]> members) {
        try {
            for (Executable member : members.get()) {
                if (member.isSynthetic() || !member.isAnnotationPresent(Autowired.class)) {
                    continue;
                }
                boolean isConstructor = member instanceof Constructor<?>;
                String name = isConstructor ? clazz.getSimpleName() : member.getName();
                String parameters = Arrays.stream(member.getParameterTypes()).map(Class::getTypeName)
                        .collect(Collectors.joining(", "));
                String constructorAdvice = isConstructor
                        ? " For automatic constructor selection, the container uses the no-argument constructor if present,"
                                + " otherwise the constructor with the most parameters."
                                + " For constructor injection, remove @Autowired and keep only the intended parameterized constructor."
                        : "";
                LOGGER.warning(() -> prefix + clazz.getName() + "#" + name + "(" + parameters
                        + ") ignores @Autowired because only field injection is supported by that annotation. "
                        + "Move @Autowired to a field." + constructorAdvice);
            }
        } catch (LinkageError | TypeNotPresentException unavailable) {
            LOGGER.log(Level.FINE, unavailable, () -> "Cannot inspect @Autowired declarations on " + clazz.getName());
        }
    }

    /**
     * The assembly phase for one configuration class: {@link #registerConfiguration(Class)}, with
     * the per-class isolation the discovery walk gives a class that fails to load (D-25, D-26). A
     * {@link LinkageError} skips this class only: the same {@code WARNING}, and the class recorded
     * for its package's D-19 summary. Any other failure keeps its existing handling.
     *
     * @param configurationClass the configuration class to create
     * @param ownerLabel         the scan owner or package it was discovered in
     */
    private void assembleConfiguration(Class<?> configurationClass, String ownerLabel) {
        try {
            registerConfiguration(configurationClass);
        } catch (LinkageError e) {
            String className = configurationClass.getName();
            ModuleScanDiagnostics.recordSkippedClass(ownerLabel, className, e);
            logSkippedClass(ownerLabel, className, e);
        }
    }

    private static void logSkippedClass(String ownerLabel, String className, Throwable failure) {
        Diagnostic.fromCause(ErrorCode.MODULE_CLASSES_SKIPPED,
                "Failed to load scanned class " + className + " for " + ownerLabel + "; it was skipped.", failure)
                .log(LOGGER, Level.WARNING, failure);
    }

    /**
     * Register a configuration class: create it and run its {@code @Bean} methods, or reuse the
     * instance the container already holds.
     * <p>
     * A {@code @Configuration} class is also a component definition, so the container can create it
     * before the assembly phase reaches it: when a configuration class assembled earlier needs it,
     * directly or through a service. A class discovered once per requested package, when the
     * packages overlap, reaches this method twice. In both cases the instance the container
     * already holds under the class's bean name is the one every holder has and the one closed
     * with the container, so it is reused: constructing another would run the constructor and
     * {@code @PostConstruct} again, replace the instance its earlier holders keep, and leave the
     * first one never destroyed. Its {@code @Bean} methods run once per instance, recorded by the
     * container.
     * <p>
     * An in-process test replacement for the configuration class is reused as-is. The scanner
     * still invokes its {@code @Bean} methods, so the replacement must supply any state those
     * methods need without relying on injection or initialization callbacks.
     */
    private void registerConfiguration(Class<?> clazz) {
        try {
            String beanName = getBeanName(clazz);
            Object configInstance = container.getSingleton(beanName, false);
            if (!clazz.isInstance(configInstance)) {
                configInstance = clazz.getDeclaredConstructor().newInstance();
                container.registerSingleton(beanName, configInstance);
                Object registered = container.getSingleton(beanName, false);
                if (registered != null && registered != configInstance) {
                    // A BeanPostProcessor substituted the instance; it is the one a later
                    // discovery of this class finds.
                    container.markConfigurationAssembled(registered);
                }
            }
            if (!container.markConfigurationAssembled(configInstance)) {
                return;
            }

            Method[] declared = clazz.getDeclaredMethods();
            for (Method method : declared) {
                if (isBeanFactory(method, declared) && (testReplacements == null || !testReplacements.replaces(method))) {
                    processBeanMethod(configInstance, method);
                }
            }
        } catch (ContainerException e) {
            // A malformed @Bean name/value declaration (D-02/D-06) or a hard failure inside
            // registerSingleton (an unresolvable required @Autowired dependency, D-08, or an AOP
            // annotation registerSingleton can never honour, D-15) must abort the module's scan
            // like every other ContainerException (D-25) -- not be caught here and demoted to an
            // ordinary logged-and-skipped registration failure.
            throw e;
        } catch (Exception e) {
            // A registration failure, not a skip - reported to the panel (D-24).
            Diagnostic.fromCause(ErrorCode.BEAN_CONFIGURATION_CREATION_FAILED,
                    "Failed to register configuration: " + clazz.getName(), e).log(LOGGER, Level.SEVERE, e);
        }
    }

    /**
     * A generic or covariant factory can have an annotated bridge in the same class.
     * Keep a visibility bridge when it alone exposes a factory inherited from a non-public base.
     */
    static boolean isBeanFactory(Method method, Method[] declared) {
        if (!method.isAnnotationPresent(Bean.class)) {
            return false;
        }
        if (!method.isBridge()) {
            return true;
        }
        return Arrays.stream(declared).noneMatch(target -> !target.isBridge()
                && target.getName().equals(method.getName())
                && Arrays.equals(target.getParameterTypes(), method.getParameterTypes())
                && method.getReturnType().isAssignableFrom(target.getReturnType())
                && target.isAnnotationPresent(Bean.class));
    }

    /** The method written in source: a bridge without a target in its own class exposes an inherited one. */
    private static Method factorySource(Method method) {
        for (Class<?> type = method.getDeclaringClass(); method.isBridge() && type != null; type = type.getSuperclass()) {
            for (Method candidate : type.getDeclaredMethods()) {
                if (!candidate.isBridge() && candidate.getName().equals(method.getName())
                        && Arrays.equals(candidate.getParameterTypes(), method.getParameterTypes())) {
                    return candidate;
                }
            }
        }
        return method;
    }

    /**
     * Process @Bean method.
     * <p>
     * The bean name is derived from {@code @Bean}'s {@code name()}/{@code value()} (D-06) via
     * {@link #resolveBeanNames(Method)}, falling back to the method's own name exactly as before
     * this attribute took effect. The <b>first</b> resolved name is registered through
     * {@link SimpleContainer#registerSingleton(String, Object)}, which assembles a new instance
     * (D-14) or only binds the name if the returned instance is already managed. Any remaining
     * names are bound via {@link SimpleContainer#publishSingletonAlias(String, Object)} to the reference
     * stored under the first name, which may differ from the factory's return value after bean
     * post-processing.
     * <p>
     * A second factory with the same first name aborts the scan, like two scanned components with
     * one name. Its product is not registered, so the earlier bean keeps its place until the
     * failed host closes the container. If both factories expose one inherited source method, there
     * is only one declaration: the later product replaces the earlier one with a warning.
     */
    private void processBeanMethod(Object configInstance, Method method) {
        try {
            method.setAccessible(true);
            Object bean = method.invoke(configInstance);
            String[] beanNames = resolveBeanNames(method);
            String primaryName = beanNames[0];
            Method previous = container.beanFactories.get(primaryName);
            // Before registration: replacing the earlier product would drop it without @PreDestroy.
            // A factory that failed or returned null registers nothing and is not a duplicate.
            boolean replaces = bean != null && previous != null && !previous.equals(method);
            if (replaces && !factorySource(previous).equals(factorySource(method))) {
                throw new SimpleContainer.ComponentNameConflict(primaryName, previous, method);
            }
            container.registerSingleton(primaryName, bean);
            container.beanFactories.put(primaryName, method);
            if (replaces) {
                LOGGER.warning(() -> diagnosticPrefix() + "Duplicate @Bean name '" + primaryName + "'. "
                        + SimpleContainer.ComponentNameConflict.describe(previous) + " was replaced by "
                        + SimpleContainer.ComponentNameConflict.describe(method)
                        + ". Several scanned configuration classes share one inherited @Bean method."
                        + " Keep @Configuration only on the class that should provide the bean.");
            }
            if (beanNames.length > 1) {
                Object assembled = container.getBean(primaryName);
                for (int i = 1; i < beanNames.length; i++) {
                    container.publishSingletonAlias(beanNames[i], assembled);
                }
            }
            warnIgnoredAnnotations(bean.getClass(), null);
        } catch (ContainerException e) {
            // A malformed @Bean name/value declaration (D-02/D-06) or a hard failure inside
            // registerSingleton (D-08/D-15) must abort the module's scan, not be demoted to an
            // ordinary registration failure (D-25).
            throw e;
        } catch (Exception e) {
            // A registration failure, not a skip - reported to the panel (D-24).
            Diagnostic.fromCause(ErrorCode.BEAN_FACTORY_METHOD_FAILED,
                    "Failed to process @Bean method " + method.getDeclaringClass().getName()
                            + "#" + method.getName() + "()", e).log(LOGGER, Level.SEVERE, e);
        }
    }

    /**
     * Resolve the effective bean-name array for a {@code @Bean} method (D-06): {@code name()} if
     * non-empty, else {@code value()} if non-empty, else the method's own name as a
     * single-element array. {@code name()} and {@code value()} are mutual aliases -- declaring
     * both with different content is a malformed declaration and hard-fails naming the method
     * and both declared values, reusing the same {@link ContainerException#malformedAliasFor}
     * factory (and therefore the same message shape) plan 03-01 built for malformed
     * {@code @AliasFor} declarations, even though {@code @Bean} itself deliberately does not
     * declare a real {@code @AliasFor} between its two attributes (see this method's own class's
     * scope boundary). Declaring both with identical content is legal. Every resolved element
     * must be non-blank -- a blank or whitespace-only element is also a malformed declaration,
     * because a name that cannot name anything is not a usable third state between "declared" and
     * "absent" (D-02). No element is normalized: two names differing only by Unicode
     * normalization form are two distinct declared names, decided purely by
     * {@code String.equals}.
     *
     * @param method the {@code @Bean}-annotated factory method
     * @return the resolved name array; index 0 is the registered bean name, the rest are aliases
     */
    private String[] resolveBeanNames(Method method) {
        Bean beanAnnotation = method.getAnnotation(Bean.class);
        String[] name = beanAnnotation.name();
        String[] value = beanAnnotation.value();

        if (name.length > 0 && value.length > 0 && !Arrays.equals(name, value)) {
            throw ContainerException.malformedAliasFor(Bean.class, "name",
                    "@Bean method '" + method.getName() + "' declares both name=" + Arrays.toString(name)
                            + " and value=" + Arrays.toString(value) + " with different content -- "
                            + "name() and value() are mutual aliases and must agree, or only one "
                            + "should be declared");
        }

        String[] resolved;
        if (name.length > 0) {
            resolved = name;
        } else if (value.length > 0) {
            resolved = value;
        } else {
            resolved = new String[]{method.getName()};
        }

        for (int i = 0; i < resolved.length; i++) {
            String candidate = resolved[i];
            if (candidate == null || candidate.trim().isEmpty()) {
                throw ContainerException.malformedAliasFor(Bean.class, "name",
                        "@Bean method '" + method.getName() + "' declares a blank or whitespace-only "
                                + "name element at index " + i + " of " + Arrays.toString(resolved));
            }
        }

        return resolved;
    }

    /**
     * Get bean name from class.
     */
    private String getBeanName(Class<?> clazz) {
        if (clazz.isAnnotationPresent(Component.class)) {
            Component component = clazz.getAnnotation(Component.class);
            if (!component.value().isEmpty()) {
                return component.value();
            }
        }
        if (clazz.isAnnotationPresent(Service.class)) {
            Service service = clazz.getAnnotation(Service.class);
            if (!service.value().isEmpty()) {
                return service.value();
            }
        }
        String simpleName = clazz.getSimpleName();
        return Character.toLowerCase(simpleName.charAt(0)) + simpleName.substring(1);
    }
}
