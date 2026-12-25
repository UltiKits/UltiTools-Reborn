package com.ultikits.ultitools.manager;

import static java.nio.file.StandardOpenOption.APPEND;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.resourcesource.ResourceSourceModule;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.ResourceHashSidecar;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
    private static final String OTHER_MODULE_CONFIG = "config/other-module.yml";
    private static final String LINKED_RESOURCE = "res/linked.yml";
    private static final byte[] DEFAULT = "enabled: true\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] EDITED = "# Operator's comment\r\nenabled: false\r\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] DATA = {0, 1, -1};

    private enum Layout { JAR, DIRECTORY, GRADLE, GRADLE_WITH_OTHER_MODULE }

    @Test
    void splitDescriptorRefusesMissingDependencyBeforeConstruction(@TempDir Path temp) throws Exception {
        URL[] sources = fixtureSources(temp, Layout.GRADLE_WITH_OTHER_MODULE);
        Path descriptor = Path.of(sources[2].toURI()).resolve("plugin.yml");
        Files.writeString(descriptor, "depend: [MissingFixtureDependency]\n", APPEND);
        List<LogRecord> logs = new ArrayList<>();
        var manager = new PluginManager();
        var bukkitPlugins = mock(org.bukkit.plugin.PluginManager.class);
        try (var loader = new FixtureLoader(sources); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(capturingLogger(logs));
            bukkit.when(Bukkit::getPluginManager).thenReturn(bukkitPlugins);
            assertThat(manager.register(loader.loadFixture())).isFalse();
            assertThat(logs).filteredOn(record -> record.getLevel() == Level.WARNING).singleElement()
                    .satisfies(record -> {
                        assertThat(record.getMessage()).contains("ULTI-6003");
                        assertThat(record.getThrown()).isNull();
                    });
            verify(bukkitPlugins).getPlugin("MissingFixtureDependency");
        }
    }

    @ParameterizedTest(name = "resource layout: {0}")
    @EnumSource(Layout.class)
    void registersWithDefaultsWithoutOverwritingOperatorFiles(Layout layout, @TempDir Path temp)
            throws Exception {
        URL[] sources = fixtureSources(temp, layout);
        if (layout == Layout.DIRECTORY && Files.getFileStore(temp).supportsFileAttributeView("posix")) {
            Path link = Path.of(sources[0].toURI()).resolve(LINKED_RESOURCE);
            Files.createDirectories(link.getParent());
            Files.createSymbolicLink(link, Files.write(temp.resolve("outside.yml"), DEFAULT));
        }
        Path dataFolder = temp.resolve("UltiTools");
        Path moduleFolder = dataFolder.resolve("pluginConfig").resolve(NAME);
        Path edited = moduleFolder.resolve(EDITED_CONFIG);
        Files.createDirectories(edited.getParent());
        Files.write(edited, EDITED);

        List<LogRecord> logs = new ArrayList<>();
        Logger logger = capturingLogger(logs);
        SimpleContainer parent = new SimpleContainer();
        UltiTools framework = framework(dataFolder, logger, parent);

        PluginManager manager = new PluginManager();
        try (var loader = new FixtureLoader(sources);
             var tools = mockStatic(UltiTools.class);
             var bukkit = mockStatic(Bukkit.class)) {
            tools.when(UltiTools::getInstance).thenReturn(framework);
            tools.when(UltiTools::getPluginVersion).thenReturn(700);
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            Class<? extends UltiToolsPlugin> moduleClass = loader.loadFixture();
            assertThat(moduleClass.getProtectionDomain().getCodeSource().getLocation().toURI())
                    .isEqualTo(sources[0].toURI());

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
                    check.assertThat(severe).as("SEVERE logs from the framework or Bukkit logger during registration").isEmpty();
                    check.assertThat(moduleFolder.resolve(DEFAULT_CONFIG)).hasBinaryContent(DEFAULT);
                    check.assertThat(moduleFolder.resolve(DEFAULT_RESOURCE)).hasBinaryContent(DATA);
                    check.assertThat(edited).hasBinaryContent(EDITED);
                    check.assertThat(moduleFolder.resolve(NO_EXTENSION)).doesNotExist();
                    check.assertThat(moduleFolder.resolve(OTHER_RESOURCE)).doesNotExist();
                    check.assertThat(moduleFolder.resolve(OTHER_MODULE_CONFIG)).doesNotExist();
                    check.assertThat(moduleFolder.resolve(LINKED_RESOURCE)).doesNotExist();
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

    private static UltiTools framework(Path dataFolder, Logger logger, SimpleContainer parent) {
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
        return framework;
    }

    @Test
    void directRegistrationRetainsNumericUpperBound(@TempDir Path temp) throws Exception {
        URL[] sources = fixtureSources(temp, Layout.JAR, "999.5");
        List<LogRecord> logs = new ArrayList<>();
        Logger logger = capturingLogger(logs);
        SimpleContainer parent = new SimpleContainer();
        UltiTools framework = framework(temp, logger, parent);
        PluginManager manager = new PluginManager();
        try (var loader = new FixtureLoader(sources);
             var tools = mockStatic(UltiTools.class);
             var bukkit = mockStatic(Bukkit.class)) {
            tools.when(UltiTools::getInstance).thenReturn(framework);
            tools.when(UltiTools::getPluginVersion).thenReturn(700);
            bukkit.when(Bukkit::getLogger).thenReturn(logger);
            try {
                assertThat(manager.register(loader.loadFixture())).isFalse();
                assertThat(logs).extracting(LogRecord::getMessage)
                        .anyMatch(message -> message.contains("requires api-version 999"));
            } finally {
                manager.getPluginList().forEach(manager::unregister);
            }
        } finally {
            parent.close();
        }
    }

    @ParameterizedTest(name = "multiple matching descriptors: {0}")
    @ValueSource(booleans = {false, true})
    void refusesGradleModulesWithoutAUniqueMatchingDescriptor(boolean multiple, @TempDir Path temp)
            throws Exception {
        URL[] sources = fixtureSources(temp, Layout.GRADLE_WITH_OTHER_MODULE);
        Path descriptor = Path.of(sources[2].toURI()).resolve("plugin.yml");
        if (multiple) {
            Path otherDescriptor = Path.of(sources[1].toURI()).resolve("plugin.yml");
            Files.copy(descriptor, otherDescriptor, StandardCopyOption.REPLACE_EXISTING);
        } else {
            Files.delete(descriptor);
        }
        UltiTools framework = mock(UltiTools.class);
        when(framework.getLogger()).thenReturn(capturingLogger(new ArrayList<>()));
        try (var loader = new FixtureLoader(sources); var tools = mockStatic(UltiTools.class)) {
            tools.when(UltiTools::getInstance).thenReturn(framework);
            Class<? extends UltiToolsPlugin> moduleClass = loader.loadFixture();
            assertThatThrownBy(() -> moduleClass.getConstructor().newInstance())
                    .cause().isInstanceOf(PluginModuleException.class)
                    .hasMessageContaining(moduleClass.getName())
                    .hasMessageContaining(multiple ? "Multiple" : "No matching");
        }
    }

    @ParameterizedTest
    @MethodSource("com.ultikits.ultitools.bootstrap.BootstrapFixtures#malformedDescriptorLines")
    void malformedDescriptorRefusesTheModuleAndNamesItsFile(String line, @TempDir Path temp) throws Exception {
        URL[] sources = fixtureSources(temp, Layout.JAR, "700\n" + line);
        UltiTools framework = mock(UltiTools.class);
        List<LogRecord> logs = new ArrayList<>();
        when(framework.getLogger()).thenReturn(capturingLogger(logs));
        when(framework.getDataFolder()).thenReturn(temp.toFile());
        try (var loader = new FixtureLoader(sources); var tools = mockStatic(UltiTools.class);
             var bukkit = mockStatic(Bukkit.class)) {
            tools.when(UltiTools::getInstance).thenReturn(framework);
            bukkit.when(Bukkit::getLogger).thenReturn(capturingLogger(logs));
            Class<? extends UltiToolsPlugin> moduleClass = loader.loadFixture();
            assertThatThrownBy(() -> moduleClass.getConstructor().newInstance())
                    .cause().isInstanceOf(PluginModuleException.class)
                    .hasMessageContainingAll("plugin.yml", "module é.jar", moduleClass.getName());
            logs.clear();
            assertThat(new PluginManager().register(moduleClass)).isFalse();
            assertThat(logs).extracting(LogRecord::getMessage).anySatisfy(message ->
                    assertThat(message).contains("plugin.yml").contains("module é.jar"));
        }
    }

    @ParameterizedTest
    @MethodSource("com.ultikits.ultitools.bootstrap.BootstrapFixtures#malformedDescriptorLines")
    void malformedDescriptorOfAnotherModuleIsPassedOver(String line, @TempDir Path temp) throws Exception {
        URL[] sources = fixtureSources(temp, Layout.GRADLE_WITH_OTHER_MODULE);
        Files.writeString(Path.of(sources[1].toURI()).resolve("plugin.yml"), line, APPEND);
        try (var loader = new FixtureLoader(sources)) {
            assertThat(PluginYmlReader.read(loader.loadFixture()).getName()).isEqualTo(NAME);
        }
    }

    @ParameterizedTest
    @CsvSource(quoteCharacter = '`', value = {
            "700, 700", "'700', 700", "\"700\", 700",
            "999, 999", "'999', 999", "\"999\", 999",
            "abc, 0", "700.5, 700"
    })
    void readsModuleApiLevel(String declaration, int expected, @TempDir Path temp) throws Exception {
        URL[] sources = fixtureSources(temp, Layout.JAR, declaration);
        UltiTools framework = mock(UltiTools.class);
        when(framework.getDataFolder()).thenReturn(temp.toFile());
        try (var loader = new FixtureLoader(sources); var tools = mockStatic(UltiTools.class)) {
            tools.when(UltiTools::getInstance).thenReturn(framework);
            var module = loader.loadFixture().getConstructor().newInstance();
            try {
                assertThat(module.getMinUltiToolsVersion()).isEqualTo(expected);
                if (expected >= 700) {
                    ConfigBindings.checkApiVersionFloor(module, "@Scheduled");
                    assertThat(ModuleDiscovery.requiresNewerFramework(module.getMinUltiToolsVersion(), 700))
                            .isEqualTo(expected > 700);
                }
            } finally {
                ConverterRegistry.releaseForOwner(UltiToolsPlugin.configOwner(module));
            }
        }
    }

    private static URL[] fixtureSources(Path temp, Layout layout) throws IOException {
        return fixtureSources(temp, layout, "700");
    }

    private static URL[] fixtureSources(Path temp, Layout layout, String apiVersion) throws IOException {
        String className = ResourceSourceModule.class.getName();
        String classEntry = className.replace('.', '/') + ".class";
        byte[] classBytes;
        try (var input = ResourceSourceModule.class.getResourceAsStream("/" + classEntry)) {
            classBytes = input.readAllBytes();
        }
        byte[] descriptor = ("name: " + NAME + "\nmain: " + className + "\nversion: 1.0.0\napi-version: " + apiVersion + "\n")
                .getBytes(StandardCharsets.UTF_8);
        var entries = Map.of(classEntry, classBytes, "plugin.yml", descriptor, DEFAULT_CONFIG, DEFAULT,
                EDITED_CONFIG, DEFAULT, DEFAULT_RESOURCE, DATA, NO_EXTENSION, DATA, OTHER_RESOURCE, DEFAULT);
        if (layout != Layout.JAR) {
            Path source = temp.resolve("module classes é");
            Path resources = layout == Layout.DIRECTORY ? source : temp.resolve("module resources é");
            for (var entry : entries.entrySet()) {
                Path root = entry.getKey().equals(classEntry) ? source : resources;
                Path file = root.resolve(entry.getKey());
                Files.createDirectories(file.getParent());
                Files.write(file, entry.getValue());
            }
            if (layout == Layout.GRADLE_WITH_OTHER_MODULE) {
                Path other = temp.resolve("other module resources");
                Files.createDirectories(other.resolve("config"));
                Files.write(other.resolve(OTHER_MODULE_CONFIG), DEFAULT);
                Files.writeString(other.resolve("plugin.yml"),
                        "name: OtherModule\nmain: example.OtherModule\nversion: 1.0.0\napi-version: 700\n");
                // Deliberately put the unrelated descriptor ahead of the matching one.
                return new URL[]{source.toUri().toURL(), other.toUri().toURL(), resources.toUri().toURL()};
            }
            return layout == Layout.DIRECTORY ? new URL[]{source.toUri().toURL()}
                    : new URL[]{source.toUri().toURL(), resources.toUri().toURL()};
        }
        Path jar = temp.resolve("module é.jar");
        try (var output = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var entry : entries.entrySet()) {
                output.putNextEntry(new JarEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return new URL[]{jar.toUri().toURL()};
    }

    private static Logger capturingLogger(List<LogRecord> logs) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.setLevel(Level.ALL);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) { logs.add(record); }
            @Override public void flush() { /* Records are kept in memory. */ }
            @Override public void close() { /* No resources to release. */ }
        });
        return logger;
    }

    private static final class FixtureLoader extends URLClassLoader {
        FixtureLoader(URL[] sources) {
            super(sources, ResourceSourceModule.class.getClassLoader());
        }

        Class<? extends UltiToolsPlugin> loadFixture() throws ClassNotFoundException {
            // Define the module from the fixture artifact, not the parent's test classpath.
            return findClass(ResourceSourceModule.class.getName()).asSubclass(UltiToolsPlugin.class);
        }
    }
}
