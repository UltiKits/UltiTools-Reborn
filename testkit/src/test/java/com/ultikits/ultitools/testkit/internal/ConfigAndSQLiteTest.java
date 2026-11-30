package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.fail;
import static com.ultikits.ultitools.testkit.internal.InProcessScenarios.assertClassFailure;
import static com.ultikits.ultitools.testkit.internal.InProcessScenarios.assertScenarioSucceeds;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.config.ConfigOverride;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureNote;
import fixture.inprocess.FixtureSettings;
import fixture.inprocess.OptionalGreeting;

class ConfigAndSQLiteTest {
    private static final String CONFIG_FILE = "config/test-options.yml";
    private static final String MODULE_NAME = "InProcessFixture";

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
