package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static com.ultikits.ultitools.testkit.internal.InProcessScenarios.assertClassFailure;
import static com.ultikits.ultitools.testkit.internal.InProcessScenarios.assertScenarioSucceeds;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockito.ArgumentCaptor;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.config.ConfigOverride;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureNote;
import fixture.inprocess.FixtureSettings;
import fixture.inprocess.OptionalGreeting;
import example.alsoinstall.moduleb.AlsoInstallModuleB;

class ConfigAndSQLiteTest {
    @Test
    void preservesMaintenanceFilesNextToBundledDefaults(@TempDir Path directory) throws IOException {
        Path source = Files.createDirectories(directory.resolve("bundled"));
        Path defaults = source.resolve(CONFIG_FILE);
        Files.createDirectories(defaults.getParent());
        Files.writeString(defaults, "speed: 1\n");
        Path temporary = Files.writeString(defaults.resolveSibling(defaults.getFileName() + ".tmp-0123456789abcdef"), "temporary");
        Path backup = Files.writeString(defaults.resolveSibling(defaults.getFileName() + ".ultitools-backup-0123456789abcdef"), "backup");
        Path data = Files.createDirectory(directory.resolve("data"));
        var override = FractionalFileValue.class.getAnnotation(UltiToolsTest.class).config()[0];

        ConfigOverrides.stage(data, Map.of(FixtureModule.class, new ConfigOverrides.ModuleDefaults("Fixture", source)),
                List.of(override));

        assertThat(temporary).hasContent("temporary");
        assertThat(backup).hasContent("backup");
        assertThat(defaults).hasContent("speed: 1");
        assertThat(data.resolve("pluginConfig/Fixture").resolve(CONFIG_FILE)).content().contains("speed: 1.5");
    }

    @Test
    void stagesDefaultsFromTheMatchingSplitResourceDirectory(@TempDir Path directory) throws Exception {
        String className = AlsoInstallModuleB.class.getName();
        String classEntry = className.replace('.', '/') + ".class";
        Path classes = Files.createDirectory(directory.resolve("classes"));
        Path resources = Files.createDirectory(directory.resolve("resources"));
        Path moduleClass = classes.resolve(classEntry);
        Files.createDirectories(moduleClass.getParent());
        try (var bytes = AlsoInstallModuleB.class.getResourceAsStream("/" + classEntry)) {
            Files.copy(bytes, moduleClass);
        }
        Path config = resources.resolve(CONFIG_FILE);
        Files.createDirectories(config.getParent());
        Files.writeString(config, "speed: 1\n");
        Files.writeString(resources.resolve("plugin.yml"), "name: SplitFixture\nmain: " + className
                + "\nversion: 1.0.0\napi-version: 700\n");

        try (var loader = new URLClassLoader(new URL[]{classes.toUri().toURL(), resources.toUri().toURL()},
                AlsoInstallModuleB.class.getClassLoader()) {
            Class<?> defineModule() throws ClassNotFoundException { return findClass(className); }
        }) {
            var module = loader.defineModule().asSubclass(UltiToolsPlugin.class);
            var override = mock(ConfigOverride.class);
            doReturn(module).when(override).module();
            doReturn(AbstractConfigEntity.class).when(override).entity();
            when(override.file()).thenReturn(CONFIG_FILE);
            when(override.key()).thenReturn("speed");
            when(override.value()).thenReturn("1.5");
            try (var boot = FrameworkBoot.start(List.of(module), List.of(override), Map.of())) {
                var framework = (UltiTools) boot.server().getPluginManager().getPlugin("UltiTools");
                assertThat(framework.getDataFolder().toPath().resolve("pluginConfig/SplitFixture").resolve(CONFIG_FILE))
                        .content().contains("speed: 1.5");
            }
        }
    }

    private static final String CONFIG_FILE = "config/test-options.yml";
    private static final String MODULE_NAME = "InProcessFixture";

    @Test
    void reportsAnUndeletedServerRootWithoutFailingTeardown() throws IOException {
        Logger logger = Logger.getLogger("UltiTools-testkit");
        Handler handler = mock(Handler.class);
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
            Path root = boot.server().getPluginManager().getParentTemporaryDirectory().toPath();
            logger.addHandler(handler);
            try (var mockBukkit = mockStatic(MockBukkit.class, invocation -> {
                Object result = invocation.callRealMethod();
                if ("unmock".equals(invocation.getMethod().getName())) {
                    Files.createDirectories(root);
                }
                return result;
            })) {
                boot.close();
                assertThat(root).isDirectory();
                var records = ArgumentCaptor.forClass(LogRecord.class);
                verify(handler, atLeastOnce()).publish(records.capture());
                assertThat(records.getAllValues()).anySatisfy(record -> {
                    assertThat(record.getLevel()).isEqualTo(Level.WARNING);
                    assertThat(record.getMessage()).contains("ULTI-TEST-INPROC-008", root.toString());
                });
            } finally {
                logger.removeHandler(handler);
                Files.deleteIfExists(root);
            }
        }
    }

    @Test
    void twoClassesReadTheirOwnConfigurationAndSQLiteFiles() throws IOException {
        byte[] original = bundledDefaults();
        assertScenarioSucceeds(OverriddenConfig.class);
        assertScenarioSucceeds(DefaultConfig.class);

        assertThat(OverriddenConfig.database).isNotEqualTo(DefaultConfig.database).doesNotExist();
        assertThat(DefaultConfig.database).doesNotExist();
        assertThat(bundledDefaults()).containsExactly(original);
    }

    @Test void quotedPlaceholderStringReachesTheModule() {
        assertScenarioSucceeds(QuotedPlaceholder.class);
    }

    @UltiToolsTest(value = FixtureModule.class, config = @ConfigOverride(module = FixtureModule.class,
            entity = FixtureSettings.class, key = "greeting", value = "'Welcome {player}'"))
    static class QuotedPlaceholder {
        @Autowired private FixtureModule module;
        @Test void readsPlaceholder() {
            assertThat(module.getConfig(FixtureSettings.class).getGreeting()).isEqualTo("Welcome {player}");
        }
    }

    @Test void invalidPlaceholderExplainsHowToQuoteIt() {
        assertClassFailure(UnquotedPlaceholder.class, "ULTI-TEST-INPROC-016", "'Welcome {player}'");
    }

    @UltiToolsTest(value = FixtureModule.class, config = @ConfigOverride(module = FixtureModule.class,
            entity = FixtureSettings.class, key = "greeting", value = "Welcome {player}"))
    static class UnquotedPlaceholder {
        @Test void mustNotRun() { fail("Invalid placeholder was accepted"); }
    }

    @Test
    void integerDefaultDoesNotRestrictADoubleField() {
        assertScenarioSucceeds(FractionalSpeed.class);
    }

    @Test
    void numericTextBindsToAnIntField() {
        assertScenarioSucceeds(QuotedPort.class);
    }

    @UltiToolsTest(value = FixtureModule.class, config = @ConfigOverride(module = FixtureModule.class,
            entity = FixtureSettings.class, key = "speed", value = "1.5"))
    static class FractionalSpeed {
        @Autowired private FixtureModule module;

        @Test void readsFraction() {
            assertThat(module.getConfig(FixtureSettings.class).getSpeed()).isEqualTo(1.5);
        }
    }

    @UltiToolsTest(value = FixtureModule.class, config = @ConfigOverride(module = FixtureModule.class,
            entity = FixtureSettings.class, key = "port", value = "'25565'"))
    static class QuotedPort {
        @Autowired private FixtureModule module;

        @Test void readsPort() {
            assertThat(module.getConfig(FixtureSettings.class).getPort()).isEqualTo(25565);
        }
    }

    @Test
    void fileModeTreatsWholeAndFractionalDefaultsAsNumbers() {
        assertScenarioSucceeds(FractionalFileValue.class);
    }

    @UltiToolsTest(value = FixtureModule.class, config = @ConfigOverride(module = FixtureModule.class,
            file = CONFIG_FILE, key = "speed", value = "1.5"))
    static class FractionalFileValue {
        @Autowired private FixtureModule module;

        @Test void readsFraction() {
            assertThat(module.getConfig(FixtureSettings.class).getSpeed()).isEqualTo(1.5);
        }
    }

    @Test
    void rejectsUnconvertibleTextForAnIntField() {
        assertClassFailure(InvalidPort.class, "ULTI-TEST-INPROC-016", "port", "int");
    }

    @UltiToolsTest(value = FixtureModule.class, config = @ConfigOverride(module = FixtureModule.class,
            entity = FixtureSettings.class, key = "port", value = "'not a number'"))
    static class InvalidPort {
        @Test void mustNotRun() { fail("Class setup accepted an unconvertible value"); }
    }

    @Test
    void unknownKeyFailsClassSetup() {
        assertClassFailure(UnknownKey.class, "ULTI-TEST-INPROC-015", "features.misspelling");
    }

    @Test
    void wrongYamlTypeFailsClassSetup() {
        assertClassFailure(WrongType.class, "ULTI-TEST-INPROC-016", "features.greeting");
    }

    @Test
    void existingFileIsNeverOverwritten(@TempDir Path dataFolder) throws Exception {
        Path existing = dataFolder.resolve("pluginConfig").resolve(MODULE_NAME).resolve(CONFIG_FILE);
        Files.createDirectories(existing.getParent());
        byte[] operatorContent = "# Operator's comment\r\nfeatures:\r\n  greeting: false\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(existing, operatorContent);
        var overrides = List.of(OverriddenConfig.class.getAnnotation(UltiToolsTest.class).config());
        Path resources = Path.of(FixtureModule.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var module = new ConfigOverrides.ModuleDefaults(MODULE_NAME, resources);

        assertThatThrownBy(() -> ConfigOverrides.stage(dataFolder, Map.of(FixtureModule.class, module), overrides))
                .hasMessageContaining("ULTI-TEST-INPROC-017");
        assertThat(Files.readAllBytes(existing)).containsExactly(operatorContent);
    }

    private static byte[] bundledDefaults() throws IOException {
        try (var input = FixtureModule.class.getResourceAsStream("/" + CONFIG_FILE)) {
            assertThat(input).isNotNull();
            return input.readAllBytes();
        }
    }

    private static Path useSQLite(FixtureModule module, ServerMock server, String label) throws Exception {
        Path root = server.getPluginManager().getParentTemporaryDirectory().toPath().toRealPath();
        var notes = module.getDataOperator(FixtureNote.class);
        assertThat(notes.getAll()).isEmpty();
        notes.insert(new FixtureNote(label));
        assertThat(notes.getAll()).extracting(FixtureNote::getLabel).containsExactly(label);

        Path database = UltiTools.getInstance().getDataFolder().toPath().resolve("sqliteDB").resolve(MODULE_NAME + ".db");
        assertThat(database).isRegularFile();
        assertThat(database.toRealPath().startsWith(root)).isTrue();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database);
             var statement = connection.createStatement();
             var rows = statement.executeQuery("SELECT label FROM fixture_notes")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString(1)).isEqualTo(label);
            assertThat(rows.next()).isFalse();
        }
        return database;
    }

    @UltiToolsTest(value = FixtureModule.class, config = {
            @ConfigOverride(module = FixtureModule.class, file = CONFIG_FILE, key = "features.greeting", value = "true"),
            @ConfigOverride(module = FixtureModule.class, entity = FixtureSettings.class, key = "features.attempts", value = "5")
    })
    static class OverriddenConfig {
        private static Path database;
        @Autowired private FixtureModule module;
        @Autowired private OptionalGreeting optionalGreeting;

        @Test void bindsOverridesBeforeScanningServices(ServerMock server) throws Exception {
            var config = module.getConfig(FixtureSettings.class);
            assertThat(config.isGreetingEnabled()).isTrue();
            assertThat(config.getGreeting()).isEqualTo("Hello from YAML");
            assertThat(config.getAttempts()).isEqualTo(5);
            assertThat(optionalGreeting).isNotNull();
            database = useSQLite(module, server, "first class");
        }
    }

    @UltiToolsTest(FixtureModule.class)
    static class DefaultConfig {
        private static Path database;
        @Autowired private FixtureModule module;
        @Autowired(required = false) private OptionalGreeting optionalGreeting;

        @Test void loadsDefaultsWithAnEmptyStore(ServerMock server) throws Exception {
            var config = module.getConfig(FixtureSettings.class);
            assertThat(config.isGreetingEnabled()).isFalse();
            assertThat(config.getGreeting()).isEqualTo("Hello from YAML");
            assertThat(config.getAttempts()).isEqualTo(2);
            assertThat(optionalGreeting).isNull();
            database = useSQLite(module, server, "second class");
        }
    }

    @UltiToolsTest(value = FixtureModule.class, config =
            @ConfigOverride(module = FixtureModule.class, file = CONFIG_FILE, key = "features.misspelling", value = "true"))
    static class UnknownKey {
        @Test void mustNotRun() {
            fail("Class setup accepted an unknown key");
        }
    }

    @UltiToolsTest(value = FixtureModule.class, config =
            @ConfigOverride(module = FixtureModule.class, file = CONFIG_FILE, key = "features.greeting", value = "\"true\""))
    static class WrongType {
        @Test void mustNotRun() {
            fail("Class setup accepted the wrong YAML type");
        }
    }
}
