package com.ultikits.ultitools.testkit.internal;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.logging.Logger;
import java.util.regex.Pattern;

import org.bukkit.Bukkit;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.opentest4j.TestAbortedException;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.bootstrap.BootstrapResult;
import com.ultikits.ultitools.bootstrap.ModuleSource;
import com.ultikits.ultitools.bootstrap.UltiToolsBootstrap;
import com.ultikits.ultitools.context.InvalidTestBeanReplacement;
import com.ultikits.ultitools.testkit.UltiToolsTest.ModuleCodeSource;
import com.ultikits.ultitools.testkit.config.ConfigOverride;
import com.ultikits.ultitools.utils.DirectoryModuleDescriptor;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.ServerRoot;

/** Owns the server and the framework; the extension separately registers the test's modules. */
final class FrameworkBoot implements AutoCloseable {
    static final String REGISTRY_MAPPING = "registries/registry_key_class_relation.json";
    private static final Pattern VERSION = Pattern.compile("(\\d+\\.\\d+)\\.\\d+(?:[-+].+)?");
    private static final Logger LOGGER = Logger.getLogger("UltiTools-testkit");

    private ServerRoot.TestScope root;
    private Path temporaryRoot;
    private ExternalPlugins externalPlugins;
    private ServerMock server;
    private BootstrapResult bootstrap;
    private UltiTools framework;

    static FrameworkBoot start(List<Class<? extends UltiToolsPlugin>> modules, List<ConfigOverride> overrides,
                               Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements) {
        return start(modules, overrides, replacements, List.of());
    }

    static FrameworkBoot start(List<Class<? extends UltiToolsPlugin>> modules, List<ConfigOverride> overrides,
                               Map<Class<? extends UltiToolsPlugin>, Map<Class<?>, Object>> replacements,
                               List<ModuleCodeSource> additionalCodeSources) {
        PluginDescriptionFile description = checkedDescription();
        if (MockBukkit.isMocked() || Bukkit.getServer() != null) {
            throw InProcessDiagnostic.CONFIGURATION.failure("A Bukkit server is already active in this JVM.", null);
        }
        FrameworkBoot boot = new FrameworkBoot();
        try {
            requireKitRegistryMapping(MockBukkit.class.getResource("/" + REGISTRY_MAPPING), codeSource(FrameworkBoot.class));
            var sources = new ArrayList<ModuleSource>();
            var defaults = new LinkedHashMap<Class<? extends UltiToolsPlugin>, ConfigOverrides.ModuleDefaults>();
            var additionalRoots = additionalModuleRoots(modules, additionalCodeSources);
            for (var module : modules) {
                Path source = moduleDirectory(module);
                var descriptor = PluginYmlReader.read(module);
                sources.add(new ModuleSource(descriptor, source));
                Path directoryDescriptor = DirectoryModuleDescriptor.find(module, source);
                defaults.put(module, new ConfigOverrides.ModuleDefaults(descriptor.getName(),
                        directoryDescriptor == null ? source : directoryDescriptor.getParent()));
            }
            boot.server = MockBukkit.mock(new InProcessServer());
            // MockBukkit owns a fresh parent directory per server and removes it on unmock.
            // Use that same directory as the framework root so plugin data (including SQLite)
            // and root-relative framework files belong to the same test class.
            File serverRoot = boot.server.getPluginManager().getParentTemporaryDirectory();
            boot.temporaryRoot = serverRoot.toPath();
            boot.root = ServerRoot.overrideForTestBoot(serverRoot);
            File dataFolder = new File(serverRoot, description.getName() + "-" + description.getVersion());
            boot.bootstrap = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder,
                    LOGGER, sources, replacements, additionalRoots);
            if (boot.bootstrap.classPathFailure() != null) {
                throw InProcessDiagnostic.BOOT.failure("Framework bootstrap rejected the test class path.",
                        boot.bootstrap.classPathFailure());
            }
            var blockers = boot.bootstrap.modulesRequiringRealServer();
            if (!blockers.isEmpty()) {
                throw new TestAbortedException(InProcessDiagnostic.BOOTSTRAP_CONTENT.message(
                        "These modules declare bootstrap content: " + String.join(", ", blockers) + "."));
            }
            writeFrameworkJar(serverRoot.toPath().resolve(dataFolder.getName() + ".jar"));
            boot.framework = MockBukkit.loadWith(UltiTools.class, description, boot.bootstrap);
            if (!boot.framework.isEnabled() || boot.framework.getPluginManager() == null) {
                throw InProcessDiagnostic.BOOT.failure("UltiTools did not finish enabling on MockBukkit.", null);
            }
            Path actualDataFolder = boot.framework.getDataFolder().toPath().toRealPath();
            Path expectedDataFolder = serverRoot.toPath().toRealPath().resolve(dataFolder.getName());
            if (!actualDataFolder.equals(expectedDataFolder)) {
                throw InProcessDiagnostic.BOOT.failure("MockBukkit used the plugin data folder " + actualDataFolder
                        + " instead of the prepared directory " + expectedDataFolder + ".", null);
            }
            // Replace the framework's system clock before any module or external plugin can receive it.
            boot.framework.getDependenceManagers().getContext().registerType(Clock.class,
                    new TickClock(boot.server.getScheduler()::getCurrentTick, Instant.now(), ZoneId.systemDefault()));
            ConfigOverrides.stage(actualDataFolder, defaults, overrides);
            return boot;
        } catch (TestAbortedException | InProcessDiagnostic.Failure failure) {
            boot.closeAfter(failure);
            throw failure;
        } catch (Exception | LinkageError failure) {
            boot.closeAfter(failure);
            throw InProcessDiagnostic.BOOT.failure("Could not start UltiTools on MockBukkit.", failure);
        } catch (Error failure) {
            boot.closeAfter(failure);
            throw failure;
        }
    }

    /** MockBukkit keeps an existing plugin JAR; otherwise it creates a 0-byte file, which UltiTools reports as broken. */
    private static void writeFrameworkJar(Path jar) throws IOException {
        try (var out = Files.newOutputStream(jar); var archive = new JarOutputStream(out, new Manifest())) {
            archive.finish();
        }
    }

    private static Map<Class<? extends UltiToolsPlugin>, List<Path>> additionalModuleRoots(
            List<Class<? extends UltiToolsPlugin>> modules, List<ModuleCodeSource> declarations)
            throws IOException, URISyntaxException {
        var roots = new LinkedHashMap<Class<? extends UltiToolsPlugin>, List<Path>>();
        for (var declaration : declarations) {
            var module = declaration.module();
            if (!modules.contains(module)) {
                throw InProcessDiagnostic.CONFIGURATION.failure(
                        "Additional code source declared for unlisted module " + module.getName() + ".", null);
            }
            Path root = codeSource(declaration.marker());
            if (!Files.isDirectory(root)) {
                throw InProcessDiagnostic.CONFIGURATION.failure(
                        "Additional code source marker " + declaration.marker().getName()
                                + " must be defined in a compiled class directory, not " + root + ".", null);
            }
            roots.computeIfAbsent(module, ignored -> new ArrayList<>()).add(root);
        }
        return roots;
    }

    static void requireKitRegistryMapping(URL selected, Path kitSource) throws IOException, URISyntaxException {
        if (selected != null) {
            if (Files.isDirectory(kitSource)) {
                if ("file".equals(selected.getProtocol()) && Files.isSameFile(
                        Path.of(selected.toURI()), kitSource.resolve(REGISTRY_MAPPING))) {
                    return;
                }
            } else if (selected.openConnection() instanceof JarURLConnection jar
                    && Files.isSameFile(Path.of(jar.getJarFileURL().toURI()), kitSource)) {
                return;
            }
        }
        throw InProcessDiagnostic.CONFIGURATION.failure(
                "The test kit's MockBukkit registry mapping was not selected (found: " + selected + "). "
                        + "Declare ultitools-testkit before any direct MockBukkit dependency, or remove that dependency.", null);
    }

    private static Path moduleDirectory(Class<? extends UltiToolsPlugin> module) throws IOException, URISyntaxException {
        Path source = codeSource(module);
        if (!Files.isDirectory(source)) {
            throw InProcessDiagnostic.CONFIGURATION.failure(module.getName() + " comes from " + source
                    + "; in-process tests only load modules from compiled class directories. Test it with @UltiToolsServerTest and list the dependency JAR in alsoInstall.", null);
        }
        return source;
    }

    ServerMock server() {
        return server;
    }

    List<UltiToolsPlugin> register(List<Class<? extends UltiToolsPlugin>> modules) {
        var manager = framework.getPluginManager();
        var instances = new ArrayList<UltiToolsPlugin>();
        for (var module : modules) {
            try {
                if (!manager.register(module)) {
                    throw InProcessDiagnostic.REGISTRATION.failure("Could not register " + module.getName() + ".", null);
                }
            } catch (InvalidTestBeanReplacement rejected) {
                throw InProcessDiagnostic.BEAN_TARGET.failure(rejected.getMessage(), rejected);
            }
            instances.add(manager.getPluginList().stream().filter(module::isInstance).findFirst()
                    .orElseThrow(() -> InProcessDiagnostic.REGISTRATION.failure(
                            "No registered instance of " + module.getName() + " was found.", null)));
        }
        return List.copyOf(instances);
    }

    void enableExternalPlugins(List<Class<? extends JavaPlugin>> plugins) {
        if (!plugins.isEmpty()) {
            externalPlugins = new ExternalPlugins(server, ServerRoot.workingDirectory().toPath());
            plugins.forEach(externalPlugins::enable);
        }
    }

    private static PluginDescriptionFile checkedDescription() {
        try (InputStream metadata = FrameworkBoot.class.getResourceAsStream("testkit-version.properties")) {
            var version = new Properties();
            if (metadata != null) {
                version.load(metadata);
            }
            var description = frameworkDescription();
            requireMatchingVersions(version.getProperty("version"), description.getVersion());
            return description;
        } catch (IOException | InvalidDescriptionException | URISyntaxException | LinkageError failure) {
            throw InProcessDiagnostic.VERSION.failure("Could not identify the loaded UltiTools-API or test kit version.", failure);
        }
    }

    static void requireMatchingVersions(String testKit, String api) {
        String line = versionLine(api);
        if (line == null || !line.equals(versionLine(testKit))) {
            throw InProcessDiagnostic.VERSION.failure("Loaded UltiTools-API " + api + " with ultitools-testkit " + testKit
                    + "." + (line == null ? "" : " Use ultitools-testkit " + line + ".x."), null);
        }
    }

    private static String versionLine(String version) {
        if (version == null) {
            return null;
        }
        var matcher = VERSION.matcher(version);
        return matcher.matches() ? matcher.group(1) : null;
    }

    private static PluginDescriptionFile frameworkDescription() throws IOException, InvalidDescriptionException, URISyntaxException {
        // Read the descriptor from the loaded API's artifact, not a plugin's same-named resource.
        Path source = codeSource(UltiTools.class);
        if (Files.isDirectory(source)) {
            try (var input = Files.newInputStream(source.resolve("paper-plugin.yml"))) {
                return new PluginDescriptionFile(input);
            }
        }
        try (var jar = new JarFile(source.toFile())) {
            var entry = jar.getJarEntry("paper-plugin.yml");
            if (entry == null) {
                throw new IOException("UltiTools-API does not contain paper-plugin.yml");
            }
            try (var input = jar.getInputStream(entry)) {
                return new PluginDescriptionFile(input);
            }
        }
    }

    static Path codeSource(Class<?> type) throws IOException, URISyntaxException {
        var source = type.getProtectionDomain().getCodeSource();
        if (source == null) {
            throw new IOException("No code source is available for " + type.getName());
        }
        return Path.of(source.getLocation().toURI());
    }

    /** The bean that a module's container returns when the module has none of its own, or null. */
    <T> T frameworkBean(Class<T> type) {
        return framework.getDependenceManagers().getContext().getBean(type);
    }

    void closeAfter(Throwable failure) {
        try {
            close();
        } catch (RuntimeException | Error cleanup) {
            // A cleanup failure must not be hidden by an otherwise expected abort.
            if (failure instanceof TestAbortedException) {
                cleanup.addSuppressed(failure);
                throw cleanup;
            }
            failure.addSuppressed(cleanup);
        }
    }

    private void unmock() {
        if (server != null && MockBukkit.isMocked() && MockBukkit.getMock() == server) {
            MockBukkit.unmock();
            if (temporaryRoot != null && !Files.notExists(temporaryRoot, LinkOption.NOFOLLOW_LINKS)) {
                LOGGER.warning(InProcessDiagnostic.TEARDOWN.message(
                        "Could not confirm removal of the temporary server root " + temporaryRoot + "."));
            }
        }
    }

    @Override
    public void close() {
        // unmock disables the real plugin (which unloads its modules), then unloads plugins and
        // resets MockBukkit. Independently close the bootstrap loader in case onEnable never ran.
        try (var scope = root; var loader = bootstrap == null ? null : bootstrap.classLoader()) {
            try (AutoCloseable resetServer = this::unmock; var plugins = externalPlugins) {
                // Close the external plugins first, even on a partially failed startup.
            }
        } catch (InProcessDiagnostic.Failure failure) {
            throw failure;
        } catch (Exception failure) {
            throw InProcessDiagnostic.TEARDOWN.failure("Could not fully reset the in-process server.", failure);
        }
    }
}
