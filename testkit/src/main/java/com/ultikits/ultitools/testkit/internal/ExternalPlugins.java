package com.ultikits.ultitools.testkit.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarFile;

import org.bukkit.Bukkit;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.exception.UnimplementedOperationException;
import org.mockbukkit.mockbukkit.plugin.MockBukkitConfiguredPluginClassLoader;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.server.ServerDiagnostic;

/** Owns ordinary MockBukkit plugins, not UltiTools module registrations. */
@ApiStatus.Internal
public final class ExternalPlugins implements AutoCloseable {
    private static final String FRAMEWORK_NAME = "UltiTools";
    private static final String PAPER_DESCRIPTOR = "paper-plugin.yml";
    private final ServerMock server;
    private final Path pluginsFolder;
    private final List<JavaPlugin> loaded = new ArrayList<>();

    ExternalPlugins(ServerMock server, Path serverRoot) {
        this.server = server;
        this.pluginsFolder = serverRoot.resolve("plugins");
    }

    public static void assertConnected(JavaPlugin plugin) {
        String name = plugin == null ? "<missing plugin>" : plugin.getName();
        var server = Bukkit.getServer();
        var current = server == null ? null : server.getPluginManager().getPlugin(name);
        if (current == null || current != plugin || !current.isEnabled() || !UltiToolsAPI.isConnected(plugin)) {
            throw new AssertionError(ServerDiagnostic.EXTERNAL_NOT_CONNECTED.message(
                    "MockBukkit does not have '" + name + "' enabled or UltiTools does not report it connected."));
        }
    }

    void enable(Class<? extends JavaPlugin> type) {
        try {
            Path source = FrameworkBoot.codeSource(type);
            var description = description(type, source);
            String name = description.getName();
            var manager = server.getPluginManager();
            if (manager.getPlugin(name) != null) {
                throw InProcessDiagnostic.CONFIGURATION.failure("A Bukkit plugin named '" + name + "' is already loaded.", null);
            }

            // Mirror MockBukkit's class-based loading, but supply Paper's data-folder layout
            // inside the JUnit server root instead of MockBukkit's separate name-version directory.
            Path folder = Files.createDirectories(pluginsFolder.resolve(name));
            var loader = new MockBukkitConfiguredPluginClassLoader(server, description, folder.toFile(), source.toFile());
            var plugin = loader.loadProxyClass(type).asSubclass(JavaPlugin.class).getConstructor().newInstance();
            loaded.add(plugin);
            manager.registerLoadedPlugin(plugin);
            if (!manager.isPluginEnabled(FRAMEWORK_NAME)) {
                throw InProcessDiagnostic.EXTERNAL_BEFORE_FRAMEWORK.failure(
                        "Cannot enable '" + name + "' before UltiTools is enabled.", null);
            }
            manager.enablePlugin(plugin);
            if (!plugin.isEnabled() || !UltiToolsAPI.isConnected(plugin)) {
                throw InProcessDiagnostic.EXTERNAL_NOT_CONNECTED.failure(
                        "External plugin '" + name + "' did not connect to UltiTools during startup.", null);
            }
        } catch (UnimplementedOperationException | InProcessDiagnostic.Failure failure) {
            throw failure;
        } catch (Exception | LinkageError failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                // Retain the framework's public diagnostic and add test-kit context.
                if (cause instanceof IllegalStateException && cause.getMessage() != null
                        && cause.getMessage().startsWith("UltiTools is not loaded!")) {
                    throw InProcessDiagnostic.EXTERNAL_BEFORE_FRAMEWORK.failure(
                            type.getName() + " tried to connect before UltiTools was enabled. " + cause.getMessage(), failure);
                }
            }
            throw InProcessDiagnostic.EXTERNAL_LOAD.failure("Could not load and enable " + type.getName() + ".", failure);
        }
    }

    private static PluginDescriptionFile description(Class<?> type, Path source) throws IOException, InvalidDescriptionException {
        for (String file : List.of(PAPER_DESCRIPTOR, "plugin.yml")) {
            byte[] bytes = readDescriptor(source, file);
            if (bytes == null) {
                continue;
            }
            var description = new PluginDescriptionFile(new ByteArrayInputStream(bytes));
            if (type.getName().equals(description.getMain())) {
                String problem = dependencyProblem(file, description, bytes);
                if (problem != null) {
                    String message = ServerDiagnostic.EXTERNAL_DEPENDENCY.message("External plugin '" + description.getName()
                            + "' in " + file + " " + problem + ": " + source);
                    throw new InProcessDiagnostic.Failure(message, null);
                }
                return description;
            }
        }
        throw InProcessDiagnostic.EXTERNAL_LOAD.failure(
                "No plugin.yml or paper-plugin.yml in " + source + " declares " + type.getName() + " as its main class.", null);
    }

    private static byte[] readDescriptor(Path source, String file) throws IOException {
        if (Files.isDirectory(source)) {
            Path path = source.resolve(file);
            return Files.isRegularFile(path) ? Files.readAllBytes(path) : null;
        }
        try (var jar = new JarFile(source.toFile())) {
            var entry = jar.getJarEntry(file);
            if (entry == null || entry.isDirectory()) {
                return null;
            }
            try (var input = jar.getInputStream(entry)) {
                return input.readAllBytes();
            }
        }
    }

    private static String dependencyProblem(String file, PluginDescriptionFile description, byte[] bytes) {
        if (!PAPER_DESCRIPTOR.equals(file)) {
            return description.getDepend().contains(FRAMEWORK_NAME) ? null : "needs depend: [UltiTools]";
        }
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Object yaml = new Yaml(new SafeConstructor(options)).load(new ByteArrayInputStream(bytes));
        Object serverDependencies = yamlValue(yamlValue(yaml, "dependencies"), "server");
        if (!(yamlValue(serverDependencies, FRAMEWORK_NAME) instanceof Map<?, ?> dependency)) {
            return "needs dependencies.server.UltiTools";
        }
        if (dependency.containsKey("required") && !Boolean.TRUE.equals(dependency.get("required"))) {
            return "needs required: true under dependencies.server.UltiTools";
        }
        if (!"BEFORE".equals(dependency.get("load"))) {
            return "needs load: BEFORE under dependencies.server.UltiTools";
        }
        if (dependency.containsKey("join-classpath") && !Boolean.TRUE.equals(dependency.get("join-classpath"))) {
            return "needs join-classpath: true under dependencies.server.UltiTools";
        }
        return null;
    }

    private static Object yamlValue(Object node, String key) {
        return node instanceof Map<?, ?> map ? map.get(key) : null;
    }

    @Override
    public void close() {
        InProcessDiagnostic.Failure first = null;
        for (var plugin : loaded.reversed()) {
            try {
                server.getPluginManager().disablePlugin(plugin);
                // isConnected checks membership in UltiToolsAPI's static adapter map, not the
                // adapter's enabled flag. Check now: framework shutdown also empties that map.
                if (plugin.isEnabled() || UltiToolsAPI.isConnected(plugin)) {
                    throw new IllegalStateException("MockBukkit still reports the plugin enabled or UltiTools still holds its adapter.");
                }
            } catch (RuntimeException | LinkageError failure) {
                var diagnostic = InProcessDiagnostic.EXTERNAL_TEARDOWN.failure("Could not shut down '" + plugin.getName() + "'.", failure);
                if (first == null) {
                    first = diagnostic;
                } else {
                    first.addSuppressed(diagnostic);
                }
            }
        }
        loaded.clear();
        if (first != null) {
            throw first;
        }
    }
}
