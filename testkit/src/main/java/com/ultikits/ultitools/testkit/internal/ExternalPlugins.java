package com.ultikits.ultitools.testkit.internal;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarFile;

import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.exception.UnimplementedOperationException;
import org.mockbukkit.mockbukkit.plugin.MockBukkitConfiguredPluginClassLoader;

import com.ultikits.ultitools.api.UltiToolsAPI;

/** Owns ordinary MockBukkit plugins, not UltiTools module registrations. */
final class ExternalPlugins implements AutoCloseable {
    private final ServerMock server;
    private final Path pluginsFolder;
    private final List<JavaPlugin> loaded = new ArrayList<>();

    ExternalPlugins(ServerMock server, Path serverRoot) {
        this.server = server;
        this.pluginsFolder = serverRoot.resolve("plugins");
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
            if (!manager.isPluginEnabled("UltiTools")) {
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
        for (String file : List.of("paper-plugin.yml", "plugin.yml")) {
            var description = readDescription(source, file);
            if (description != null && type.getName().equals(description.getMain())) {
                return description;
            }
        }
        throw InProcessDiagnostic.EXTERNAL_LOAD.failure(
                "No plugin.yml or paper-plugin.yml in " + source + " declares " + type.getName() + " as its main class.", null);
    }

    private static PluginDescriptionFile readDescription(Path source, String file) throws IOException, InvalidDescriptionException {
        if (Files.isDirectory(source)) {
            Path path = source.resolve(file);
            if (!Files.isRegularFile(path)) {
                return null;
            }
            try (var input = Files.newInputStream(path)) {
                return new PluginDescriptionFile(input);
            }
        }
        try (var jar = new JarFile(source.toFile())) {
            var entry = jar.getJarEntry(file);
            if (entry == null) {
                return null;
            }
            try (var input = jar.getInputStream(entry)) {
                return new PluginDescriptionFile(input);
            }
        }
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
