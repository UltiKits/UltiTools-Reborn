package com.ultikits.ultitools.testkit.internal;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.jar.JarFile;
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
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.ServerRoot;

/** Owns the server and the framework; the extension separately registers the test's modules. */
final class FrameworkBoot implements AutoCloseable {
    static final String REGISTRY_MAPPING = "registries/registry_key_class_relation.json";
    private static final Pattern VERSION = Pattern.compile("(\\d+\\.\\d+)\\.\\d+(?:[-+].+)?");
    private final ServerRoot.TestScope root;
    private final Path serverRoot;
    private ExternalPlugins externalPlugins;
    private ServerMock server;
    private BootstrapResult bootstrap;
    private UltiTools framework;

    private FrameworkBoot(Path root) {
        this.serverRoot = root;
        this.root = ServerRoot.overrideForTestBoot(root.toFile());
    }

    static FrameworkBoot start(Path root, List<Class<? extends UltiToolsPlugin>> modules) {
        PluginDescriptionFile description = checkedDescription();
        if (MockBukkit.isMocked() || Bukkit.getServer() != null) {
            throw InProcessDiagnostic.CONFIGURATION.failure("A Bukkit server is already active in this JVM.", null);
        }
        // Hold the root override until after unmock, including when bootstrap or enable fails.
        FrameworkBoot boot = new FrameworkBoot(root);
        try {
            requireKitRegistryMapping(MockBukkit.class.getResource("/" + REGISTRY_MAPPING), codeSource(FrameworkBoot.class));
            var sources = new ArrayList<ModuleSource>();
            for (var module : modules) {
                Path source = moduleDirectory(module);
                sources.add(new ModuleSource(PluginYmlReader.read(module), source));
            }
            boot.server = MockBukkit.mock();
            File dataFolder = new File(boot.server.getPluginManager().getParentTemporaryDirectory(),
                    description.getName() + "-" + description.getVersion());
            boot.bootstrap = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder,
                    Logger.getLogger("UltiTools-testkit"), sources);
            if (boot.bootstrap.classPathFailure() != null) {
                throw InProcessDiagnostic.BOOT.failure("Framework bootstrap rejected the test class path.",
                        boot.bootstrap.classPathFailure());
            }
            var blockers = boot.bootstrap.modulesRequiringRealServer();
            if (!blockers.isEmpty()) {
                throw new TestAbortedException(InProcessDiagnostic.BOOTSTRAP_CONTENT.message(
                        "These modules declare bootstrap content: " + String.join(", ", blockers) + "."));
            }
            boot.framework = MockBukkit.loadWith(UltiTools.class, description, boot.bootstrap);
            if (!boot.framework.isEnabled() || boot.framework.getPluginManager() == null) {
                throw InProcessDiagnostic.BOOT.failure("UltiTools did not finish enabling on MockBukkit.", null);
            }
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
            if (!manager.register(module)) {
                throw InProcessDiagnostic.REGISTRATION.failure("Could not register " + module.getName() + ".", null);
            }
            instances.add(manager.getPluginList().stream().filter(module::isInstance).findFirst()
                    .orElseThrow(() -> InProcessDiagnostic.REGISTRATION.failure(
                            "No registered instance of " + module.getName() + " was found.", null)));
        }
        return List.copyOf(instances);
    }

    void enableExternalPlugins(List<Class<? extends JavaPlugin>> plugins) {
        if (!plugins.isEmpty()) {
            externalPlugins = new ExternalPlugins(server, serverRoot);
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
