package com.ultikits.ultitools.bootstrap;

import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.ModuleApiLevels;
import com.ultikits.ultitools.manager.ModuleJarAdmission;
import com.ultikits.ultitools.utils.CodeSourceLocations;
import com.ultikits.ultitools.utils.PluginYmlReader;

/** The boundary of one module's early hook, with no Bukkit server or module construction. */
final class ModuleBootstraps {
    private ModuleBootstraps() {
        // Internal runner; there is no global bootstrap state.
    }

    static Run runAll(ModuleJarAdmission admission, ClassLoader loader, Logger logger, ContributionRegistry contributions) {
        return runAll(admission, loader, logger, contributions, List.of());
    }

    static Run runAll(ModuleJarAdmission admission, ClassLoader loader, Logger logger,
                      ContributionRegistry contributions, List<ModuleSource> classPathModules) {
        Map<Path, Throwable> failures = new LinkedHashMap<>();
        Set<String> mains = new HashSet<>();
        int attempted = 0;
        int ceiling = bundledApiLevel();
        // Filename order makes diagnostics repeatable; it is not an ordering contract for modules.
        for (Map.Entry<Path, ModuleJarAdmission.Entry> module : admission.entries().entrySet()) {
            PluginYmlReader.PluginYmlInfo metadata = module.getValue().getMetadata();
            if (!module.getValue().isApiAllowed()) {
                continue;
            }
            String main = metadata.getMain();
            // The shared loader supplies the first copy, even if that copy has no early hook.
            // Discovery retains responsibility for the ordinary duplicate-copy warning.
            if (main != null && !main.isBlank() && !mains.add(main)) {
                continue;
            }
            if (module.getValue().getApiLevel() > ceiling) continue;
            attempted += attempt(new ModuleSource(metadata, module.getKey()), loader, logger, contributions,
                    failures::put, admission);
        }
        // Do not deduplicate these against installed JARs: a class loaded from its own directory
        // can be a legitimate test hook while that same definition is refused for a JAR.
        List<IOException> classDirectoryFailures = new ArrayList<>();
        for (ModuleSource source : classPathModules) {
            Integer apiLevel = ModuleApiLevels.parse(source.descriptor().getApiVersion());
            if (!ModuleApiLevels.isLoadable(apiLevel)) {
                String reason = apiLevel == null ? "missing or invalid api-version"
                        : "api-version " + apiLevel + " is below the minimum";
                classDirectoryFailures.add(new IOException("Class-path module '"
                        + moduleName(source.codeRoot(), source.descriptor()) + "' refused: " + reason
                        + "; expected an integer at or above " + ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL));
                continue;
            }
            if (apiLevel > ceiling) continue;
            attempted += attempt(source, loader, logger, contributions, (root, cause) -> {
                failures.put(root, cause);
                // Capture the actual source now: different test modules can share a code root.
                classDirectoryFailures.add(new IOException("Class-path module '" + moduleName(root, source.descriptor())
                        + "': bootstrap hook failed", cause));
            }, null);
        }
        return new Run(failures, attempted, combineDirectoryFailures(classDirectoryFailures));
    }

    // Bootstrap precedes the plugin instance. The bundled build always uses the 7.10+ encoding.
    private static int bundledApiLevel() {
        try (var input = ModuleBootstraps.class.getResourceAsStream("/env.yml")) {
            var reader = new InputStreamReader(java.util.Objects.requireNonNull(input, "Missing env.yml"), StandardCharsets.UTF_8);
            String[] parts = PluginYmlReader.load(reader).getString("version", "").split("[.-]", 4);
            return Integer.parseInt(parts[0]) * 10_000 + Integer.parseInt(parts[1]) * 100 + Integer.parseInt(parts[2]);
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException failure) {
            throw new IllegalStateException("Cannot read the bundled UltiTools version", failure);
        }
    }

    private static @Nullable IOException combineDirectoryFailures(List<IOException> failures) {
        if (failures.isEmpty()) {
            return null;
        }
        if (failures.size() == 1) {
            return failures.getFirst();
        }
        var combined = new IOException("Class-path module preparation failed: "
                + String.join("; ", failures.stream().map(IOException::getMessage).toList()));
        failures.forEach(combined::addSuppressed);
        return combined;
    }

    private static int attempt(ModuleSource source, ClassLoader loader, Logger logger, ContributionRegistry contributions,
                               BiConsumer<Path, Throwable> recordFailure, @Nullable ModuleJarAdmission jarAdmission) {
        Path root = source.codeRoot();
        String bootstrapper = source.descriptor().getBootstrapper();
        if (bootstrapper == null || bootstrapper.isBlank()) {
            contributions.recordWithoutHook(moduleName(root, source.descriptor()));
            return 0;
        }
        try {
            contributions.accept(runOne(source, bootstrapper, loader, logger, contributions, jarAdmission == null));
            if (jarAdmission != null) {
                jarAdmission.markBootstrapContributionsAccepted(root);
            }
        } catch (VirtualMachineError failure) {
            throw failure;
        } catch (Throwable cause) { // NOPMD - a module failure must never abort the framework bootstrap
            if (jarAdmission != null) {
                jarAdmission.markBootstrapFailed(root, cause);
            }
            recordFailure.accept(root, cause);
            if (jarAdmission != null) {
                // Early output stays English; translated discovery diagnostics follow during enable.
                Diagnostic specific = Diagnostic.findIn(cause, ErrorCode.MODULE_BOOTSTRAP_FAILED).orElse(null);
                String details = specific == null ? describe(cause) : specific.whatHappened();
                ErrorCode code = specific == null ? ErrorCode.MODULE_BOOTSTRAP_FAILED : specific.code();
                Diagnostic diagnostic = new Diagnostic(code, "Module '" + root.getFileName()
                        + "' failed in its bootstrap phase (" + bootstrapper + "): " + details
                        + " -- the module is not loaded at this start. Update rollback is checked during enable.");
                logSafely(() -> diagnostic.log(logger, Level.SEVERE, cause));
            } else {
                logFailure(logger, String.format("[UltiTools] Class-path module '%s' failed in its bootstrap phase (%s): %s",
                        moduleName(root, source.descriptor()), bootstrapper, describe(cause)), cause);
            }
        }
        return 1;
    }

    private static ModuleContributions runOne(ModuleSource source, String className, ClassLoader loader,
                                              Logger logger, ContributionRegistry registry, boolean classDirectory)
            throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(loader);
            // nosemgrep: java.lang.security.audit.unsafe-reflection.unsafe-reflection -- name comes from the module's own plugin.yml.
            Class<?> type = Class.forName(className, true, loader);
            Path root = source.codeRoot();
            requireOwnSource(type, root, classDirectory);
            if (!ModuleBootstrap.class.isAssignableFrom(type)) {
                if (classDirectory) {
                    throw new IllegalStateException("bootstrapper does not implement ModuleBootstrap");
                }
                throw new IllegalStateException(new Diagnostic(ErrorCode.MODULE_BOOTSTRAPPER_TYPE_INVALID,
                        "JAR '" + root.getFileName() + "' declares bootstrapper: '" + className
                                + "', which does not implement ModuleBootstrap.").render());
            }
            ModuleBootstrap hook = construct(type);
            ModuleContributions contributions = new ModuleContributions(moduleName(root, source.descriptor()), root,
                    classDirectory);
            try {
                hook.bootstrap(new Context(contributions, logger));
            } finally {
                contributions.seal();
                var refusal = contributions.worldgenRefusal();
                if (refusal != null) {
                    registry.recordWorldgenRefusal(refusal);
                }
            }
            var refusal = contributions.worldgenRefusal();
            if (refusal != null) {
                throw refusal.failure();
            }
            return contributions;
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    static String moduleName(Path codeRoot, PluginYmlReader.PluginYmlInfo metadata) {
        String declared = metadata.getName();
        if (declared != null) {
            return declared;
        }
        String main = metadata.getMain();
        return main != null && Files.isDirectory(codeRoot) ? main : codeRoot.getFileName().toString();
    }

    private static ModuleBootstrap construct(Class<?> type) throws Throwable {
        try {
            return type.asSubclass(ModuleBootstrap.class).getConstructor().newInstance();
        } catch (InvocationTargetException failure) {
            throw failure.getCause() == null ? failure : failure.getCause();
        }
    }

    static String describe(Throwable failure) {
        String description = failure.getClass().getName() + ": " + safeMessage(failure);
        try {
            Throwable cause = failure.getCause();
            return cause == null ? description : description + "; caused by "
                    + cause.getClass().getName() + ": " + safeMessage(cause);
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) { // NOPMD - a module's diagnostic method must not abort bootstrap
            return description + "; cause unavailable";
        }
    }

    private static String safeMessage(Throwable failure) {
        try {
            String message = failure.getMessage();
            Diagnostic rendered = Diagnostic.readRendered(message);
            return rendered != null ? rendered.whatHappened() : message == null ? "(no message)" : message;
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) { // NOPMD - a module's diagnostic method must not abort bootstrap
            return "message unavailable";
        }
    }

    static void logFailure(Logger logger, String message, Throwable failure) {
        log(logger, Level.SEVERE, message, failure);
    }

    static void log(Logger logger, Level level, String message, Throwable failure) {
        logSafely(() -> logger.log(level, message, failure));
    }

    private static void logSafely(Runnable logEntry) {
        try {
            logEntry.run();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) { // NOPMD - a logging handler must not let a module abort bootstrap
            // The failure remains in admission/the handover for enable even if early logging fails.
        }
    }

    private static void requireOwnSource(Class<?> type, Path codeRoot, boolean classDirectory) throws Exception {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null
                || !CodeSourceLocations.toFile(source.getLocation()).getCanonicalFile()
                        .equals(codeRoot.toFile().getCanonicalFile())) {
            if (classDirectory) {
                throw new IllegalStateException("bootstrapper class is not in this module's code root directory");
            }
            throw new IllegalStateException(new Diagnostic(ErrorCode.MODULE_BOOTSTRAPPER_CLASS_FOREIGN,
                    "JAR '" + codeRoot.getFileName() + "' declares bootstrapper: '" + type.getName()
                            + "', but the class is not in this module's JAR.").render());
        }
    }

    static final class Run {
        final Map<Path, Throwable> failures;
        final int attempted;
        final @Nullable IOException classDirectoryFailure;

        Run(Map<Path, Throwable> failures, int attempted, @Nullable IOException classDirectoryFailure) {
            this.failures = failures;
            this.attempted = attempted;
            this.classDirectoryFailure = classDirectoryFailure;
        }
    }

    private static final class Context implements ModuleBootstrapContext {
        private final ModuleContributions contributions;
        private final Logger logger;

        Context(ModuleContributions contributions, Logger parent) {
            this.contributions = contributions;
            this.logger = BootstrapLogger.module(parent, contributions.name());
        }

        @Override public String moduleName() { return contributions.name(); }
        @Override public Path moduleJar() { return contributions.jar(); }
        @Override public Logger logger() { return logger; }
        @Override public EnchantmentChannel enchantments() { return contributions.enchantments(); }
        @Override public TagChannel tags() { return contributions.tags(); }
        @Override public DatapackChannel datapacks() { return contributions.datapacks(); }
    }
}
