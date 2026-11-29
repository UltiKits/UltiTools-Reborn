package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.resourcesource.ResourceSourceModule;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.utils.ResourceHashSidecar;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

class PluginManagerResourceCodeSourceTest {
    private static final String NAME = "ResourceSourceFixture";
    private static final String DEFAULT_CONFIG = "config/nested/default.yml";
    private static final String EDITED_CONFIG = "config/edited.yml";
    private static final String DEFAULT_RESOURCE = "res-extra/data.bin";
    private static final String NO_EXTENSION = "config/README";
    private static final String OTHER_RESOURCE = "assets/outside.yml";
    private static final byte[] DEFAULT = "enabled: true\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] EDITED = "# Operator's comment\r\nenabled: false\r\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] DATA = {0, 1, -1};

    @ParameterizedTest(name = "directory code source: {0}")
    @ValueSource(booleans = {true, false})
    void registersWithDefaultsWithoutOverwritingOperatorFiles(boolean directory, @TempDir Path temp)
            throws Exception {
        Path source = fixtureSource(temp, directory);
        Path dataFolder = temp.resolve("UltiTools");
        Path moduleFolder = dataFolder.resolve("pluginConfig").resolve(NAME);
        Path edited = moduleFolder.resolve(EDITED_CONFIG);
        Files.createDirectories(edited.getParent());
        Files.write(edited, EDITED);

        List<LogRecord> logs = new ArrayList<>();
        Logger logger = capturingLogger(logs);
        SimpleContainer parent = new SimpleContainer();
        DependenceManagers dependencies = mock(DependenceManagers.class);
        when(dependencies.getContext()).thenReturn(parent);
        UltiTools framework = mock(UltiTools.class);
        when(framework.getDependenceManagers()).thenReturn(dependencies);
        when(framework.getDataFolder()).thenReturn(dataFolder.toFile());
        when(framework.getConfigManager()).thenReturn(new ConfigManager());
        when(framework.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
        when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
        when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
        when(framework.getLogger()).thenReturn(logger);

        PluginManager manager = new PluginManager();
        try (var loader = new FixtureLoader(source.toUri().toURL());
             var tools = mockStatic(UltiTools.class);
             var bukkit = mockStatic(Bukkit.class)) {
            tools.when(UltiTools::getInstance).thenReturn(framework);
            tools.when(UltiTools::getPluginVersion).thenReturn(700);
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            Class<? extends UltiToolsPlugin> moduleClass = loader.loadFixture();
            assertThat(moduleClass.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .isEqualTo(source.toUri());

            try {
                boolean registered = manager.register(moduleClass);
                List<String> severe = logs.stream()
                        .filter(record -> record.getLevel().intValue() >= Level.SEVERE.intValue())
                        .map(LogRecord::getMessage).toList();
                assertSoftly(check -> {
                    check.assertThat(registered).as("registration; logs: %s",
                            logs.stream().map(LogRecord::getMessage).toList()).isTrue();
                    check.assertThat(manager.getPluginList()).extracting(UltiToolsPlugin::getPluginName)
                            .containsExactly(NAME);
                    check.assertThat(severe).as("SEVERE logs during registration").isEmpty();
                    check.assertThat(moduleFolder.resolve(DEFAULT_CONFIG)).hasBinaryContent(DEFAULT);
                    check.assertThat(moduleFolder.resolve(DEFAULT_RESOURCE)).hasBinaryContent(DATA);
                    check.assertThat(edited).hasBinaryContent(EDITED);
                    check.assertThat(moduleFolder.resolve(NO_EXTENSION)).doesNotExist();
                    check.assertThat(moduleFolder.resolve(OTHER_RESOURCE)).doesNotExist();
                    check.assertThat(ResourceHashSidecar.readRecordedHash(moduleFolder.toFile(), DEFAULT_CONFIG))
                            .contains(ResourceHashSidecar.sha256(DEFAULT));
                    check.assertThat(ResourceHashSidecar.readRecordedHash(moduleFolder.toFile(), DEFAULT_RESOURCE))
                            .contains(ResourceHashSidecar.sha256(DATA));
                    check.assertThat(ResourceHashSidecar.readRecordedHash(moduleFolder.toFile(), EDITED_CONFIG))
                            .isEmpty();
                });
            } finally {
                manager.getPluginList().forEach(manager::unregister);
            }
        } finally {
            parent.close();
        }
    }

    private static Path fixtureSource(Path temp, boolean directory) throws IOException {
        String className = ResourceSourceModule.class.getName();
        String classEntry = className.replace('.', '/') + ".class";
        byte[] classBytes;
        try (var input = ResourceSourceModule.class.getResourceAsStream("/" + classEntry)) {
            classBytes = input.readAllBytes();
        }
        byte[] descriptor = ("name: " + NAME + "\nmain: " + className + "\nversion: 1.0.0\napi-version: 700\n")
                .getBytes(StandardCharsets.UTF_8);
        var entries = Map.of(classEntry, classBytes, "plugin.yml", descriptor, DEFAULT_CONFIG, DEFAULT,
                EDITED_CONFIG, DEFAULT, DEFAULT_RESOURCE, DATA, NO_EXTENSION, DATA, OTHER_RESOURCE, DEFAULT);
        if (directory) {
            Path source = temp.resolve("module classes é");
            for (var entry : entries.entrySet()) {
                Path file = source.resolve(entry.getKey());
                Files.createDirectories(file.getParent());
                Files.write(file, entry.getValue());
            }
            return source;
        }
        Path jar = temp.resolve("module é.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var entry : entries.entrySet()) {
                output.putNextEntry(new JarEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return jar;
    }

    private static Logger capturingLogger(List<LogRecord> logs) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { logs.add(record); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        return logger;
    }

    private static final class FixtureLoader extends URLClassLoader {
        FixtureLoader(URL source) {
            super(new URL[]{source}, ResourceSourceModule.class.getClassLoader());
        }

        Class<? extends UltiToolsPlugin> loadFixture() throws ClassNotFoundException {
            // Define the module from the fixture artifact, not the parent's test classpath.
            return findClass(ResourceSourceModule.class.getName()).asSubclass(UltiToolsPlugin.class);
        }
    }
}
