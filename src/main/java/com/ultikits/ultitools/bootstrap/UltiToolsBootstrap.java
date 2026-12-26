package com.ultikits.ultitools.bootstrap;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Logger;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.manager.ModuleJarAdmission;
import com.ultikits.ultitools.utils.ModuleContentLedger;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.ModuleFileTransactions;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.bootstrap.PluginProviderContext;

/**
 * Paper's early-start entry point. Internal; not an API for modules.
 * An overall preparation failure is retained for enable, where the framework reports it and is
 * disabled. It is not a successful start with no modules. Virtual machine failures may propagate.
 */
@ApiStatus.Internal
public final class UltiToolsBootstrap implements PluginBootstrap {
    private @Nullable BootstrapResult result;
    private @Nullable Throwable bootstrapFailure;

    @Override
    public void bootstrap(BootstrapContext context) {
        result = null;
        bootstrapFailure = null;
        Logger logger = null;
        try {
            logger = BootstrapLogger.paper(context.getLogger());
            // Not undone at the end of this method: Paper runs the content handlers after it, before the server starts.
            BootstrapLogger.redirectFrameworkLoggers(context.getLogger());
            result = prepare(context, context.getDataDirectory().toFile(), logger, List.of(), null);
        } catch (VirtualMachineError failure) {
            throw failure;
        } catch (Throwable failure) { // NOPMD - a module failure must never abort the framework bootstrap
            bootstrapFailure = failure;
            // Do not construct transactions again here: their server-root resolution may have failed.
            if (logger != null) {
                ModuleBootstraps.logFailure(logger,
                        "[UltiTools] Failed to prepare module bootstrap; the framework will be disabled during enable.", failure);
            }
        }
    }

    /**
     * Runs the shared preparation for an in-process test server that has no Paper bootstrap context.
     * Only pass a successful handover to {@link UltiTools#UltiTools(BootstrapResult)}: treat a
     * non-null {@link BootstrapResult#classPathFailure()} as a preparation failure, and report a
     * non-empty {@link BootstrapResult#modulesRequiringRealServer()} as needing a real Paper server.
     * Unlike the Paper entry point, this method lets exceptions escaping preparation propagate
     * directly rather than deferring them to enable. Test boot does not install bootstrap content
     * or replace the installed content ledger, even when only JARs are present. The framework
     * lifecycle for this handover also skips bStats and console mirroring.
     *
     * <p>Test server root integration belongs at this entry: acquire a scope with
     * {@code ServerRoot.overrideForTestBoot(File)} before preparation opens module file transactions.
     * Its owner must retain it through plugin disable and release it after cleanup on every failed or
     * aborted start as well. Without that scope, the data folder must have the isolated test server
     * root as its grandparent, as it does on Paper.
     *
     * @param dataFolder the same framework data directory that the test server will give the plugin
     * @param logger where preparation reports go
     * @return this test start's handover or its explicit content-channel block
     */
    @ApiStatus.Internal
    public static BootstrapResult prepareWithoutPaperContext(File dataFolder, Logger logger) {
        return prepareWithoutPaperContext(dataFolder, logger, List.of());
    }

    /**
     * Runs {@link #prepareWithoutPaperContext(File, Logger)} with explicit modules already visible
     * to the framework's class loader. Their hooks run after the admitted JARs, without changing
     * the JAR admission snapshot or treating a parent-loaded class as belonging to a JAR.
     * An explicit module whose API level fails the same minimum check as a JAR, or whose hook
     * fails, blocks the test boot through {@link BootstrapResult#classPathFailure()}. Such a
     * refusal takes precedence over a request to verify valid content on a real Paper server.
     *
     * @param dataFolder the framework data directory of the isolated test server
     * @param logger where preparation reports go
     * @param classPathModules module descriptors paired with their compiled classes directories
     * @return this test start's handover or its explicit preparation or content-channel block
     * @throws IllegalArgumentException if an explicit module root is not a directory
     */
    @ApiStatus.Internal
    public static BootstrapResult prepareWithoutPaperContext(File dataFolder, Logger logger,
                                                            List<ModuleSource> classPathModules) {
        return prepareWithoutPaperContext(dataFolder, logger, classPathModules, Map.of());
    }

    /**
     * Prepares an in-process boot with bean replacements for explicitly supplied class-path modules.
     * The replacements are snapshotted before preparation and applied at module registration, after
     * discovering the real bean definitions and before constructing any of their instances. Paper's
     * bootstrap cannot supply this map, and ordinary external-plugin connections do not use it.
     *
     * <p>The caller owns each stand-in's initialization and cleanup. The framework binds it as given:
     * it does not autowire or proxy it, invoke {@code @PostConstruct} or {@code @PreDestroy}, or
     * automatically register it for scheduling, module events, player-cache cleanup, commands or
     * Bukkit events. AOP annotations such as {@code @Transactional} and {@code @ExceptionCatch} on
     * the original type do not apply to the stand-in.
     *
     * @param dataFolder the framework data directory of the isolated test server
     * @param logger where preparation reports go
     * @param classPathModules module descriptors paired with their compiled classes directories
     * @param replacements prebuilt stand-ins keyed by the module main class and then dependency type
     * @return this test start's handover or its explicit preparation or content-channel block
     * @throws IllegalArgumentException if a module was not supplied, its replacement map is null,
     *         or a stand-in is null or has the wrong type
     */
    @ApiStatus.Internal
    public static BootstrapResult prepareWithoutPaperContext(File dataFolder, Logger logger,
            List<ModuleSource> classPathModules, Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements) {
        return prepareWithoutPaperContext(dataFolder, logger, classPathModules, replacements, Map.of());
    }

    /** Prepares a test boot with additional scan roots explicitly owned by listed class-path modules. */
    @ApiStatus.Internal
    public static BootstrapResult prepareWithoutPaperContext(File dataFolder, Logger logger,
            List<ModuleSource> classPathModules, Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements,
            Map<Class<? extends UltiToolsPlugin>, List<Path>> additionalModuleRoots) {
        List<ModuleSource> sources = List.copyOf(classPathModules);
        for (ModuleSource source : sources) {
            if (!Files.isDirectory(source.codeRoot())) {
                throw new IllegalArgumentException("Class-path module code root is not a directory: " + source.codeRoot());
            }
        }
        var testBoot = new BootstrapResult.TestBootState(List.of(), snapshotReplacements(sources, replacements),
                snapshotAdditionalCodeSources(sources, additionalModuleRoots));
        return new UltiToolsBootstrap().prepare(null, dataFolder, logger, sources, testBoot);
    }

    private static Map<Class<? extends UltiToolsPlugin>, List<PluginCodeSource>> snapshotAdditionalCodeSources(
            List<ModuleSource> modules, Map<Class<? extends UltiToolsPlugin>, List<Path>> additionalRoots) {
        Map<Class<? extends UltiToolsPlugin>, List<PluginCodeSource>> result = new HashMap<>();
        additionalRoots.forEach((module, paths) -> {
            requireTestModule(modules, module);
            result.put(module, paths.stream().map(path -> path.toAbsolutePath().normalize()).distinct().map(path -> {
                var source = PluginCodeSource.fromPath(path);
                if (source == null || !source.isDirectory()) {
                    throw new IllegalArgumentException("Additional test code root for " + module.getName()
                            + " is not a directory: " + path);
                }
                return source;
            }).toList());
        });
        return Map.copyOf(result);
    }

    private static void requireTestModule(List<ModuleSource> sources, Class<? extends UltiToolsPlugin> module) {
        if (sources.stream().noneMatch(source -> module.getName().equals(source.descriptor().getMain()))) {
            throw new IllegalArgumentException("No class-path module " + module.getName() + " was supplied for this test boot");
        }
    }

    /** Copies both map levels before the in-process boot starts; Paper does not take this path. */
    private static Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> snapshotReplacements(
            List<ModuleSource> sources, Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements) {
        Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> result = new HashMap<>();
        var orderedModules = replacements.keySet().stream().sorted(Comparator.comparing(Class::getName)).toList();
        for (Class<? extends UltiToolsPlugin> module : orderedModules) {
            requireTestModule(sources, module);
            result.put(module, snapshotBindings(module, replacements.get(module)));
        }
        return Map.copyOf(result);
    }

    private static Map<Class<?>, Object> snapshotBindings(Class<?> module, @Nullable Map<Class<?>, Object> bindings) {
        if (bindings == null) {
            throw new IllegalArgumentException("Test replacements for " + module.getName() + " must not be null");
        }
        Map<Class<?>, Object> copy = new HashMap<>();
        var orderedTypes = bindings.keySet().stream().sorted(Comparator.comparing(Class::getName)).toList();
        for (Class<?> type : orderedTypes) {
            Object standIn = bindings.get(type);
            if (standIn == null) {
                throw new IllegalArgumentException("Test replacement for " + module.getName() + " / " + type.getName()
                        + " must not be null");
            }
            if (!type.isInstance(standIn)) {
                throw new IllegalArgumentException("Test replacement for " + module.getName() + " needs an instance of "
                        + type.getName() + ", not " + standIn.getClass().getName());
            }
            copy.put(type, standIn);
        }
        return Map.copyOf(copy);
    }

    private BootstrapResult prepare(@Nullable BootstrapContext context, File dataFolder, Logger logger,
                                    List<ModuleSource> classPathModules,
                                    @Nullable BootstrapResult.TestBootState testBoot) {
        BootstrapFiles.cleanStaleTemporaries(dataFolder.toPath(), logger);
        ModuleFileTransactions transactions = new ModuleFileTransactions(dataFolder);
        ModuleJarAdmission admission = new ModuleJarAdmission();
        URL serverJar = ModuleClassPath.serverJarOf(logger);
        IOException classPathFailure = null;
        URL[] urls;
        try {
            urls = classPath(transactions, dataFolder, serverJar, admission);
        } catch (IOException failure) {
            classPathFailure = failure;
            admission = new ModuleJarAdmission();
            urls = serverJar == null ? new URL[0] : new URL[] {serverJar};
        }
        ModuleClassLoader loader = ModuleClassLoader.create(urls, getClass().getClassLoader());
        var contributions = new ContributionRegistry(admission, logger);
        try {
            var run = ModuleBootstraps.runAll(admission, loader, logger, contributions,
                    classPathFailure == null ? classPathModules : List.of());
            // Early output is English only: neither the language dictionary nor panel capture exists yet.
            int moduleJars = urls.length - (serverJar == null ? 0 : 1);
            logger.info(String.format("[UltiTools] Bootstrap: processed pending module changes; %d module JAR(s) "
                    + "on the module class path; %d module bootstrap(s) ran, %d failed.", moduleJars, run.attempted, run.failures.size()));
            if (context == null) {
                return finishTestBoot(transactions, admission, loader, classPathFailure, run, contributions,
                        Objects.requireNonNull(testBoot));
            }
            ContributionLedger ledger = classPathFailure == null
                    ? installPaperContent(context, dataFolder, admission, contributions, logger)
                    : ContributionLedger.EMPTY;
            return new BootstrapResult(transactions, admission, loader, classPathFailure, run.failures, run.attempted,
                    contributions, ledger, null);
        } catch (RuntimeException | Error failure) {
            try {
                loader.close();
            } catch (IOException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    /** Transfers test configuration only for test boots that reach enable. */
    private static BootstrapResult finishTestBoot(ModuleFileTransactions transactions, ModuleJarAdmission admission,
                                                  ModuleClassLoader loader, @Nullable IOException classPathFailure,
                                                  ModuleBootstraps.Run run, ContributionRegistry contributions,
                                                  BootstrapResult.TestBootState testBoot) {
        IOException directoryFailure = run.classDirectoryFailure;
        // A rejected module needs fixing, not a run on real Paper. Otherwise only
        // sealed declarations from successful hooks count as content blockers.
        List<String> testBootBlockers = directoryFailure != null ? List.of() : contributions.modules().stream()
                .filter(module -> !module.ledgerEntries().isEmpty())
                .map(ModuleContributions::name).distinct().toList();
        if (directoryFailure != null || !testBootBlockers.isEmpty()) {
            try {
                loader.close();
            } catch (IOException failure) {
                throw new UncheckedIOException("Failed to close the aborted test boot's module class loader", failure);
            }
            return new BootstrapResult(null, admission, loader, directoryFailure, run.failures, run.attempted,
                    contributions, ContributionLedger.EMPTY, new BootstrapResult.TestBootState(testBootBlockers, Map.of(), Map.of()));
        }
        return new BootstrapResult(transactions, admission, loader, classPathFailure, run.failures, run.attempted,
                contributions, ContributionLedger.EMPTY, new BootstrapResult.TestBootState(testBootBlockers,
                        classPathFailure == null ? testBoot.replacements() : Map.of(),
                        classPathFailure == null ? testBoot.additionalModuleCodeSources() : Map.of()));
    }

    private ContributionLedger installPaperContent(BootstrapContext context, File dataFolder,
                                                   ModuleJarAdmission admission, ContributionRegistry contributions,
                                                   Logger logger) {
        EmbeddedDatapacks.prepare(dataFolder.toPath(), contributions, logger);
        ContributionLedger ledger = ContributionLedger.update(dataFolder.toPath(), admission, contributions, logger);
        BootstrapContentReport.declared(contributions, logger);
        channelInstaller(context, contributions, logger);
        ModuleContentLedgers.install(ledger.rows().isEmpty() && !ledger.unreadable()
                ? ModuleContentLedger.NONE : ledger);
        return ledger;
    }

    // Tests can exercise preparation without depending on Paper's event type providers.
    void channelInstaller(BootstrapContext context, ContributionRegistry contributions, Logger logger) {
        if (contributions.hasEnchantments() || !contributions.tagRegistries().isEmpty() || contributions.hasDatapacks()) {
            PaperChannelInstaller.install(context.getLifecycleManager(), contributions, logger);
        }
    }

    // Package-private fault seam: transactions themselves collect and defer filesystem errors.
    URL[] classPath(ModuleFileTransactions transactions, File dataFolder, @Nullable URL serverJar,
                    ModuleJarAdmission admission) throws IOException {
        return ModuleClassPath.moduleClassPath(transactions, ModuleFileTransactions.modulesFolder(dataFolder),
                serverJar, admission);
    }

    @Override
    public JavaPlugin createPlugin(PluginProviderContext context) {
        BootstrapLogger.restoreFrameworkLoggers();
        return new UltiTools(result());
    }

    BootstrapResult result() {
        if (result == null) {
            result = BootstrapResult.failed(new IOException("Failed to prepare module class path", bootstrapFailure));
        }
        return result;
    }
}
