package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.manager.PluginManager.EntityClaim;
import com.ultikits.ultitools.manager.PluginManager.EntityDiscovery;

import java.io.File;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.Utf8Entry;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.jar.JarFile;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import javax.sql.DataSource;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ComponentScan;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.PluginConditions;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.utils.ClassLoaderUtils;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.SecurityPolicy;

final class ModuleEntityDiscovery {
    private static final String TABLE_DESCRIPTOR = Table.class.descriptorString();
    private static final int MAX_CLASS_BYTES_TO_INSPECT = 16 * 1024 * 1024;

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

    private final Supplier<Logger> logger;
    private final Supplier<org.bukkit.plugin.PluginManager> plugins;
    private final SkippedClassRecorder recordSkippedClass;
    private final Consumer<String> emitSummary;

    ModuleEntityDiscovery(Supplier<Logger> logger, Supplier<org.bukkit.plugin.PluginManager> plugins,
            SkippedClassRecorder recordSkippedClass, Consumer<String> emitSummary) {
        this.logger = logger;
        this.plugins = plugins;
        this.recordSkippedClass = recordSkippedClass;
        this.emitSummary = emitSummary;
    }

    @FunctionalInterface
    interface SkippedClassRecorder {
        void record(String ownerLabel, String className, Throwable cause);
    }
    /**
     * Scans the entire JAR, including packages outside the component roots. Only candidate
     * classes count towards the advisory 1,000-class threshold. Never truncate the scan:
     * losing a legitimate entity would fail its owner's data-scope check.
     *
     * @param source the module's or external plugin's own JAR code source
     * @param owner the class loader of the owner of the jar
     * @return every {@code @Table}-annotated class found, never null
     */
    Set<Class<?>> scanEntitiesInJar(PluginCodeSource source, ClassLoader owner) {
        return scanEntitiesInJar(source, owner, null);
    }

    Set<Class<?>> scanEntitiesInJar(PluginCodeSource source, ClassLoader owner, @Nullable String externalPluginName) {
        File jar = source.path().toFile();
        return scanEntities(source, List.of(""), owner, externalPluginName == null ? jar.getName() : externalPluginName,
                (externalPluginName == null ? PluginYmlReader.Startup.read(jar)
                        : PluginYmlReader.readFromExternalJar(jar, externalPluginName)).getSoftDepend(),
                externalPluginName != null);
    }

    private Set<Class<?>> scanEntities(PluginCodeSource source, List<String> scanPackages,
            ClassLoader owner, String pluginName, List<String> softDepend, boolean externalPlugin) {
        String ownerLabel = (externalPlugin ? "Plugin '" : "Module '") + pluginName + "'";
        Set<Class<?>> entities = new HashSet<>();
        var conditions = new PluginConditions(owner);
        try (JarFile jar = source.isDirectory() ? null
                : new JarFile(source.path().toFile(), true, JarFile.OPEN_READ, JarFile.runtimeVersion())) {
            Set<String> scanned = new HashSet<>();
            for (String basePackage : scanPackages) {
                for (String className : source.classNames(basePackage)) {
                    if ((jar != null && !mayDeclareTable(jar, className)) || !scanned.add(className)) {
                        continue;
                    }
                    if (!source.isDirectory() && scanned.size() == 1001) {
                        logger.get().log(Level.WARNING,
                                "[UltiTools-API] Entity scan of " + pluginName + " has passed 1000 "
                                    + "candidate classes. The scan continues to completion.");
                    }
                    if (conditions.missingPlugins(className).isEmpty()) {
                        resolveEntityClass(className, ownerLabel, softDepend, owner, source).ifPresent(entities::add);
                    }
                }
            }
        } catch (IOException | LinkageError | RuntimeException e) {
            if (source.isDirectory()) {
                logger.get().log(Level.SEVERE,
                        "[UltiTools-API] Failed to scan class directory for entities: " + pluginName, e);
            } else {
                new Diagnostic(ErrorCode.MODULE_JAR_ENTITY_SCAN_FAILED,
                        "Failed to scan " + ownerLabel + " JAR for entities: "
                                + Objects.requireNonNullElse(Diagnostic.descriptionOf(e), e.getClass().getName()))
                        .log(logger.get(), Level.SEVERE, e);
            }
        } finally {
            emitSummary.accept(ownerLabel);
        }
        return entities;
    }

    /**
     * Table is not inherited. Its descriptor must be present in the defining class file.
     * Use the runtime entry for multi-release archives. An unreadable or oversized entry
     * stays on the normal loader path, including its diagnostics and ownership check.
     */
    private static boolean mayDeclareTable(JarFile jar, String className) {
        try {
            var entry = jar.getJarEntry(className.replace('.', '/') + ".class");
            if (entry == null || entry.getSize() < 0 || entry.getSize() > MAX_CLASS_BYTES_TO_INSPECT) {
                return true;
            }
            try (var input = jar.getInputStream(entry)) {
                byte[] bytes = input.readNBytes((int) entry.getSize());
                if (bytes.length != entry.getSize()) {
                    return true;
                }
                for (var constant : ClassFile.of().parse(bytes).constantPool()) {
                    if (constant instanceof Utf8Entry text && text.equalsString(TABLE_DESCRIPTOR)) {
                        return true;
                    }
                }
                return false;
            }
        } catch (IOException | RuntimeException unreadable) {
            return true;
        }
    }

    /**
     * Loads an entity candidate without initializing it. Only a {@code @Table} class defined by
     * the source being scanned is eligible for automatic registration.
     *
     * @param className  the dotted class name to load
     * @param ownerLabel the name and kind of the scan owner
     * @param softDepend the scanning module's own declared {@code plugin.yml} {@code softdepend:}
     *                   list; may be empty, never {@code null}
     * @param owner the loader to use when resolving the class name
     * @param source the source being scanned
     * @return the loaded class if it is a {@code @Table} entity, otherwise empty
     */
    private Optional<Class<?>> resolveEntityClass(
            String className, String ownerLabel, List<String> softDepend, ClassLoader owner,
            PluginCodeSource source) {
        try {
            Class<?> aClass = ClassLoaderUtils.loadClass(className, owner);
            if (!source.defines(aClass)) {
                logger.get().fine(() -> "Entity scan of " + ownerLabel + " skipped " + className
                        + ": it is shadowed by a definition outside " + source.path() + ".");
                return Optional.empty();
            }
            if (aClass.isAnnotationPresent(Table.class)) {
                return Optional.of(aClass);
            }
        } catch (ClassNotFoundException | LinkageError e) {
            if (isAbsentSoftDependClasspathGap(e, softDepend)) {
                // The class exists only to integrate with an optional
                // plugin the module itself declared as softdepend: -- Bukkit's own softdepend:
                // contract is "this plugin may be absent; the dependent must tolerate it", so this
                // is not the "module is not compatible with the installed UltiTools-API version" signal
                // ModuleScanDiagnostics' SEVERE summary exists to report. Deliberately excluded
                // from that accumulator entirely, not merely logged twice.
                logger.get().log(Level.FINE,
                    "[UltiTools-API] Skipped class during entity scan (declared soft-dependency "
                        + "plugin is absent or disabled): " + className + " - "
                        + Objects.requireNonNullElse(Diagnostic.descriptionOf(e), e.getClass().getName()));
            } else {
                // D-19: also accumulated for scanEntitiesInJar's one-SEVERE-per-module summary --
                // skip-and-continue itself is unchanged.
                recordSkippedClass.record(ownerLabel, className, e);
                logger.get().log(Level.FINE,
                    "[UltiTools-API] Could not load class during entity scan: " + className + " - "
                            + Objects.requireNonNullElse(Diagnostic.descriptionOf(e), e.getClass().getName()));
            }
        } catch (SecurityException e) {
            // This includes malformed entry names and classloader rejections such as package sealing.
            logger.get().log(Level.WARNING, new Diagnostic(ErrorCode.MODULE_CLASSES_SKIPPED,
                    ownerLabel + " skipped entity class '" + className + "' after a class loading rejection: "
                            + Objects.requireNonNullElse(Diagnostic.descriptionOf(e), e.getClass().getName())).render());
        }
        return Optional.empty();
    }

    /**
     * Decides whether {@code failure}, caught while loading a class during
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
     * com.ultikits.ultitools.utils.ModuleScanDiagnostics ModuleScanDiagnostics} -- this cannot silently
     * swallow a module's own broken reference merely
     * because it happens to run alongside some unrelated, genuinely-installed optional plugin.
     *
     * @param failure    the exception caught while loading the scanned class
     * @param softDepend the scanning module's own declared {@code softdepend:} list; may be empty,
     *                   never {@code null}
     * @return {@code true} when this failure should be logged at FINE and excluded from the
     *         module's SEVERE skipped-class summary
     */
    boolean isAbsentSoftDependClasspathGap(Throwable failure, List<String> softDepend) {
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
    boolean isPluginAbsentOrDisabled(String pluginName) {
        if (pluginName == null || pluginName.trim().isEmpty()) {
            return false;
        }
        Plugin plugin = plugins.get().getPlugin(pluginName);
        return plugin == null || !plugin.isEnabled();
    }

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
    static String extractMissingClassName(Throwable failure) {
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
    private boolean isClassAvailableFromAnyEnabledPlugin(String missingClassName) {
        String entryName = missingClassName.replace('.', '/') + ".class";
        for (Plugin plugin : plugins.get().getPlugins()) {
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
    static File resolveOwnJarFile(Class<?> aClass) {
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
     * Collects the entities for the module's {@link DataScope}: every
     * {@code @Table} class in the module's own JAR or, for a class directory, in the module's
     * scan packages within that directory. Also includes entities declared via
     * {@code @UltiToolsModule#additionalEntities()}. If neither code source can be resolved,
     * only the declared {@code additionalEntities()} are considered.
     * <p>
     * Takes the plugin's class rather than an instance -- everything this reads (the JAR's own
     * {@code CodeSource} and the class-level {@code @UltiToolsModule} annotation) is a class-level
     * fact, and module assembly already has {@code pluginClass} in hand before the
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
     * @return the registered entities and, only for a class directory, the scan that found them
     * @throws PluginModuleException fail-closed, when {@code additionalEntities()} names an entity
     *                                that does not live on this plugin's own classpath (02-14)
     */
    EntityDiscovery scanPluginEntities(PluginManager manager, String pluginName, Class<? extends UltiToolsPlugin> pluginClass) {
        return manager.scanPluginEntities(pluginName, pluginClass, PluginCodeSource.resolve(pluginClass),
                additionalModuleEntities(pluginClass));
    }

    EntityDiscovery scanPluginEntities(PluginManager manager, String pluginName, Class<? extends UltiToolsPlugin> pluginClass,
            @Nullable PluginCodeSource source, Class<?>[] additionalEntities) {
        Set<Class<?>> entities = new HashSet<>();
        DataScope.DirectoryScan directory = null;
        File jarFile = null;
        ClassLoader owner = pluginClass.getClassLoader();
        if (source != null && source.isDirectory()) {
            directory = DataScope.DirectoryScan.forModule(source.path(), manager.getPluginScanPackages(pluginClass));
            List<String> packages = directory.scanPackages();
            List<String> softDepend = PluginYmlReader.read(pluginClass).getSoftDepend();
            entities.addAll(scanEntities(source, packages, owner, pluginName, softDepend, false));
            if (manager.testBoot != null) {
                for (PluginCodeSource extra : manager.testBoot.testModuleCodeSources(pluginClass)) {
                    if (!extra.path().equals(source.path())) {
                        entities.addAll(scanEntities(extra, packages, owner, pluginName, softDepend, false));
                    }
                }
            }
        } else if (source != null) {
            jarFile = source.path().toFile();
            entities.addAll(scanEntitiesInJar(source, owner));
        }
        for (Class<?> entity : additionalEntities) {
            validateAdditionalEntity(manager, pluginName, pluginClass, jarFile, entity);
            entities.add(entity);
        }
        return new EntityDiscovery(entities, directory);
    }

    static Class<?>[] additionalModuleEntities(Class<? extends UltiToolsPlugin> pluginClass) {
        UltiToolsModule module = pluginClass.getAnnotation(UltiToolsModule.class);
        return module == null ? new Class<?>[0] : module.additionalEntities();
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
    DataScope createExternalDataScope(PluginManager manager, ExternalPluginAdapter adapter, Class<?>[] additionalEntities,
            ClassLoader owner) {
        return manager.createExternalDataScope(adapter, additionalEntities, owner,
                PluginCodeSource.resolve(adapter.getJavaPlugin().getClass()));
    }

    DataScope createExternalDataScope(PluginManager manager, ExternalPluginAdapter adapter, Class<?>[] additionalEntities,
            ClassLoader owner, @Nullable PluginCodeSource source) {
        Set<Class<?>> entities = new HashSet<>();
        DataScope.DirectoryScan directory = null;
        Class<?> declaringClass = adapter.getJavaPlugin().getClass();
        File jarFile = null;
        if (source != null && source.isDirectory()) {
            directory = DataScope.DirectoryScan.forExternal(source.path(), adapter.getScanPackage());
            entities.addAll(scanExternalEntityDirectory(source, adapter.getScanPackage(), owner, adapter.getPluginName()));
        } else if (source != null) {
            jarFile = source.path().toFile();
            entities.addAll(scanEntitiesInJar(source, owner, adapter.getPluginName()));
        }
        if (additionalEntities != null) {
            for (Class<?> entity : additionalEntities) {
                validateAdditionalEntity(manager, adapter.getPluginName(), declaringClass, jarFile, entity);
                entities.add(entity);
            }
        }
        return new DataScope(adapter.getPluginName(), adapter.getDataFolder(), entities, directory, adapter.getVersion());
    }

    /** Restricts discovery to the plugin's package even when plugins share one class directory. */
    Set<Class<?>> scanExternalEntityDirectory(PluginCodeSource source, String scanPackage, ClassLoader owner,
            String pluginName) {
        return scanEntities(source, List.of(scanPackage), owner, pluginName, List.of(), true);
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
     *   <li>{@code entityClass} already recorded in {@link PluginManager#entityOwnership} under a DIFFERENT
     *       plugin name -- refuse, naming the confirmed owner (matches
     *       {@code DataScope.refusalFor}'s message shape).</li>
     *   <li>{@code entityClass}'s own jar is itself the own jar of a DIFFERENT, already-discovered
     *       {@link UltiToolsPlugin} module ({@link PluginManager#pluginClassList}, populated by {@code init()}'s
     *       upfront jar scan BEFORE any individual plugin registers) or of a currently-loaded
     *       Bukkit plugin ({@code Bukkit.getPluginManager().getPlugins()}, populated by Bukkit's
     *       own plugin loading, independent of whether that plugin has called
     *       {@code UltiToolsAPI.connect(...)} yet) -- structurally confirmed as belonging to a
     *       different plugin, refuse. This is what closes the first-registration-wins window
     *       the ownership registry alone cannot: it does not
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
     *                             in {@link PluginManager#pluginClassList} and excluded from the
     *                             "belongs to another known plugin" check
     * @param declaringOwnJarFile the declaring plugin's own resolved jar, or {@code null} when
     *                             unresolvable (e.g. a directly-constructed test instance)
     * @param entityClass          the entity class named in {@code additionalEntities}
     * @throws PluginModuleException fail-closed (D-15), naming the declarer, the entity, and the
     *                                actual owner where one is known
     */
    void validateAdditionalEntity(PluginManager manager, String declaringPluginName, Class<?> declaringClass,
            File declaringOwnJarFile, Class<?> entityClass) {
        File entityJarFile = resolveOwnJarFile(entityClass);

        if (entityJarFile != null && declaringOwnJarFile != null
                && canonicalPath(entityJarFile).equals(canonicalPath(declaringOwnJarFile))) {
            return; // same physical jar as the declarer's own artifact -- legitimate (D-19)
        }

        String owner = manager.findOwningPlugin(entityClass);
        if (owner != null && !owner.equals(declaringPluginName)) {
            throw new PluginModuleException(ErrorCode.ENTITY_NOT_OWNED,
                    additionalEntityRefusalMessage(declaringPluginName, entityClass, owner));
        }

        if (entityJarFile != null && belongsToAnotherKnownPlugin(manager, entityJarFile, declaringClass)) {
            throw new PluginModuleException(ErrorCode.ENTITY_NOT_OWNED,
                    additionalEntityRefusalMessage(declaringPluginName, entityClass, null));
        }
    }

    /**
     * Whether {@code entityJarFile} is itself the own jar of some plugin OTHER than
     * {@code declaringClass} -- checked against every internal module {@code init()} has already
     * discovered ({@link PluginManager#pluginClassList}, regardless of load order) and every Bukkit plugin
     * currently loaded ({@code Bukkit.getPluginManager().getPlugins()}, regardless of whether it
     * has called {@code UltiToolsAPI.connect(...)} yet). See the caller directly above this method
     * for the full reasoning.
     *
     * @param entityJarFile  the entity's resolved own jar, never null
     * @param declaringClass the declaring plugin's own class, excluded from the comparison
     * @return true if a different, already-known plugin's own jar matches
     */
    private boolean belongsToAnotherKnownPlugin(PluginManager manager, File entityJarFile, Class<?> declaringClass) {
        String entityPath = canonicalPath(entityJarFile);
        for (Class<? extends UltiToolsPlugin> known : manager.pluginClassList) {
            if (known == declaringClass) {
                continue;
            }
            File knownJar = resolveOwnJarFile(known);
            if (knownJar != null && entityPath.equals(canonicalPath(knownJar))) {
                return true;
            }
        }
        for (Plugin loaded : plugins.get().getPlugins()) {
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

    static String findOwningPlugin(PluginManager manager, Class<?> entityClass) {
        EntityClaim claim = manager.entityOwnership.get(entityClass);
        return claim == null ? null : claim.pluginName();
    }

    /**
     * Records an external plugin's {@link DataScope} under its data folder's canonical path, so
     * {@link PluginManager#findScopeForDataFolder} can resolve a data folder back to a scope (D-18) -- the same canonical-path keying 02-02's Task 2 used for the
     * SQLite pool map, so two spellings of the same folder resolve to one entry.
     * <p>
     * Refuses a folder already claimed by a different plugin name. Same-name connections each
     * record their own scope. The newest claim answers the lookup; an older claim remains
     * available if the newer connection fails while the older one is still registered.
     *
     * @param path  the canonical path of the external plugin's data folder
     * @param scope the scope just minted for it
     * @throws PluginModuleException if the folder is already claimed by a different plugin name
     */
    private static void registerExternalScope(PluginManager manager, String path, DataScope scope) {
        manager.externalScopesByFolder.compute(path, (key, existing) -> {
            if (existing == null) {
                return List.of(scope);
            }
            String registeredName = existing.getLast().getPluginName();
            if (!registeredName.equals(scope.getPluginName())) {
                throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                        "Refusing to register external plugin '" + scope.getPluginName() + "' for data folder '"
                                + key + "': already registered to '" + registeredName + "' -- an "
                                + "external scope registration cannot displace an existing one.");
            }
            List<DataScope> updated = new ArrayList<>(existing);
            updated.add(scope);
            return List.copyOf(updated);
        });
    }

    static DataScope findScopeForDataFolder(PluginManager manager, File dataFolder) {
        List<DataScope> scopes = manager.externalScopesByFolder.get(canonicalPath(dataFolder));
        return scopes == null ? null : scopes.getLast();
    }

    static String canonicalPath(File folder) {
        try {
            return folder.getCanonicalPath();
        } catch (IOException e) {
            return folder.getAbsolutePath();
        }
    }

    static String[] getPluginScanPackages(Class<? extends UltiToolsPlugin> pluginClass) {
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

    /** Retains this scope's entity claims and records how to release its share of them. */
    static void reserveEntityOwnership(PluginManager manager, DataScope scope, RegistrationLedger ledger) {
        for (Class<?> entity : scope.getOwnedEntities()) {
            String pluginName = Objects.requireNonNull(scope.getPluginName());
            manager.entityOwnership.compute(entity, (type, claim) -> {
                if (claim == null) {
                    return new EntityClaim(pluginName, 1);
                }
                if (!claim.pluginName().equals(pluginName)) {
                    throw new PluginModuleException(ErrorCode.PLUGIN_LOAD_FAILED,
                            additionalEntityRefusalMessage(pluginName, type, claim.pluginName()));
                }
                return new EntityClaim(pluginName, claim.scopes() + 1);
            });
            ledger.push(() -> manager.entityOwnership.computeIfPresent(entity, (type, claim) ->
                    claim.scopes() == 1 ? null : new EntityClaim(claim.pluginName(), claim.scopes() - 1)));
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    static void registerExternalScope(PluginManager manager, File folder, DataScope scope, RegistrationLedger ledger) {
        String path = canonicalPath(folder);
        registerExternalScope(manager, path, scope);
        ledger.push("unregister the data scope", () -> manager.externalScopesByFolder.computeIfPresent(path, (key, registered) -> {
            List<DataScope> remaining = registered.stream().filter(registeredScope -> registeredScope != scope).toList();
            return remaining.isEmpty() ? null : remaining;
        }));
    }
}
