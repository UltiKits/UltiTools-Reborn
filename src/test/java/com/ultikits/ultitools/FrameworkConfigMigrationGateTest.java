package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.ConfigLoadResult;
import com.ultikits.ultitools.entities.Capability;

/**
 * The framework's own {@code plugins/UltiTools/config.yml} gets its missing panel keys through the config write gate,
 * insert only (inventory B1, UltiKits/UltiTools-Reborn#605; maintainer decision of 2026-10-04 "what code may write, by
 * file type": shipped files get missing keys and the framework's own comments, never a change to existing content).
 * <p>
 * Measured on every released 6.2.x {@code config.yml} (copied as bytes from the released jars, see
 * {@code src/test/resources/framework-config/MANIFEST.md}) and on the current one: the keys and their comments are
 * inserted and every original line keeps its bytes. A file whose other lines the renderer would change is not
 * written: one WARNING names the keys and the reason, the migration does not ask for a reload, and the built-in
 * defaults - the jar's {@code config.yml}, which {@code JavaPlugin#getConfig()} uses as defaults - answer for the
 * missing keys.
 */
class FrameworkConfigMigrationGateTest {

    /**
     * The logger this test captures from, held strongly for the whole run. {@code LogManager} keeps named loggers
     * only weakly, so one looked up in {@code setUp()} and not referenced again can be collected before the code
     * under test first asks for it; that code then gets a fresh logger without this test's handler.
     */
    private static final Logger CAPTURED_LOGGER =
            Logger.getLogger("com.ultikits.ultitools.config.document.OperatorFileWriter");

    /** Every key the migration inserts. */
    private static final List<List<String>> MIGRATED = migratedPaths();

    @TempDir
    Path directory;

    private final List<LogRecord> gateWarnings = new ArrayList<>();
    private final Handler capture = new Handler() {
        @Override
        public void publish(LogRecord record) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                gateWarnings.add(record);
            }
        }

        @Override
        public void flush() {
            // Records are kept in memory; there is nothing to flush.
        }

        @Override
        public void close() {
            // No resource is held; there is nothing to close.
        }
    };
    private final List<LogRecord> migrationLog = new ArrayList<>();
    private Logger logger;

    @BeforeEach
    void setUp() {
        CAPTURED_LOGGER.addHandler(capture);
        logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                migrationLog.add(record);
            }

            @Override
            public void flush() {
                // Records are kept in memory; there is nothing to flush.
            }

            @Override
            public void close() {
                // No resource is held; there is nothing to close.
            }
        });
    }

    @AfterEach
    void tearDown() {
        CAPTURED_LOGGER.removeHandler(capture);
    }

    static Stream<String> releasedFixtures() {
        return Stream.of("6.2.0", "6.2.1", "6.2.2", "6.2.3", "6.2.4", "6.2.5");
    }

    @ParameterizedTest(name = "released {0} config.yml")
    @MethodSource("releasedFixtures")
    void everyReleasedConfigGetsTheKeysWithEveryOriginalByteKept(String version) throws Exception {
        byte[] original = resource("/framework-config/config-" + version + ".yml");

        assertInsertedOnly(original);
    }

    @Test
    void theCurrentShippedConfigWithoutItsCapabilityBlockGetsTheBlockBackWithEveryOtherByteKept() throws Exception {
        String shipped = new String(resource("/config.yml"), StandardCharsets.UTF_8);
        int block = shipped.indexOf("  # 远程能力开关");
        assertThat(block).as("the shipped file carries the capability block").isPositive();
        byte[] withoutBlock = shipped.substring(0, block).getBytes(StandardCharsets.UTF_8);

        assertInsertedOnly(withoutBlock);
    }

    @Test
    void theCurrentShippedConfigNeedsNoWrite() throws Exception {
        File file = write(resource("/config.yml"));
        long modified = file.lastModified();

        assertThat(migrate(file)).isFalse();

        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(resource("/config.yml"));
        assertThat(file.lastModified()).isEqualTo(modified);
        assertThat(gateWarnings).isEmpty();
    }

    @Test
    void aMissingBlocklistIsInsertedInExactlyTheShippedOrder() throws Exception {
        File file = write("language: en\n".getBytes(StandardCharsets.UTF_8));
        YamlConfiguration shipped = new YamlConfiguration();
        shipped.loadFromString(new String(resource("/config.yml"), StandardCharsets.UTF_8));

        assertThat(migrate(file)).isTrue();

        assertThat(YamlConfiguration.loadConfiguration(file).getStringList("ultipanel.commands.blocklist"))
                .containsExactlyElementsOf(shipped.getStringList("ultipanel.commands.blocklist"));
    }

    @Test
    void anExistingOperatorBlocklistIsNotExtendedOrRewritten() throws Exception {
        String shipped = new String(resource("/config.yml"), StandardCharsets.UTF_8);
        String original = shipped.replaceFirst("(?m)^    blocklist:\\n(?:      - [^\\n]+\\n)+",
                "    blocklist: [stop] # operator policy\n");
        assertThat(original).isNotEqualTo(shipped);
        File file = write(original.getBytes(StandardCharsets.UTF_8));

        assertThat(migrate(file)).isFalse();

        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original.getBytes(StandardCharsets.UTF_8));
        assertThat(YamlConfiguration.loadConfiguration(file).getStringList("ultipanel.commands.blocklist"))
                .containsExactly("stop");
    }

    @Test
    void anExistingTenEntryDefaultBlocklistIsNotExtendedOrRewritten() throws Exception {
        String shipped = new String(resource("/config.yml"), StandardCharsets.UTF_8);
        String original = shipped.replace("      - execute\n", "")
                .replace("      - return\n", "").replace("      - function\n", "");
        assertThat(original).isNotEqualTo(shipped);
        File file = write(original.getBytes(StandardCharsets.UTF_8));

        assertThat(migrate(file)).isFalse();

        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original.getBytes(StandardCharsets.UTF_8));
        assertThat(YamlConfiguration.loadConfiguration(file).getStringList("ultipanel.commands.blocklist"))
                .containsExactly("op", "deop", "stop", "restart", "reload", "ban-ip", "pardon-ip",
                        "whitelist", "save-off", "save-all");
    }

    @Test
    void insertingDefaultsPreservesAnAlignedTrailingComment() throws Exception {
        assertInsertedOnly("language: zh   # my note\ndatasource:\n  type: sqlite\n".getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void anAnchoredFileIsNotWrittenAndTheBuiltInDefaultsAnswer() throws Exception {
        assertRefused("base: &b {x: 1}\ncopy: *b\nlanguage: zh\n", "anchors");
    }

    @Test
    void aHexNumberKeepsItsTextWhenTheKeysAreInserted() throws Exception {
        byte[] original = "language: zh\nhex: 0x1F\n".getBytes(StandardCharsets.UTF_8);

        assertInsertedOnly(original);
    }

    @Test
    void aDottedKeyStaysOneKeyWhenTheKeysAreInserted() throws Exception {
        byte[] original = "language: zh\no.O: x\n".getBytes(StandardCharsets.UTF_8);

        Path written = assertInsertedOnly(original);

        Map<String, Object> plain = ConfigDocument.parse(new String(Files.readAllBytes(written), StandardCharsets.UTF_8))
                .toPlain();
        assertThat(plain).containsEntry("o.O", "x").doesNotContainKey("o");
    }

    @Test
    void anExplicitNullOperatorValueIsNeverReplaced() throws Exception {
        byte[] original = "language: zh\nultipanel:\n  capabilities:\n    commands:\n".getBytes(StandardCharsets.UTF_8);
        File file = write(original);

        migrate(file);

        String after = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        Map<String, Object> plain = ConfigDocument.parse(after).toPlain();
        @SuppressWarnings("unchecked")
        Map<String, Object> capabilities = (Map<String, Object>) ((Map<String, Object>) plain.get("ultipanel"))
                .get("capabilities");
        assertThat(capabilities).containsEntry("commands", null);
        assertThat(after).startsWith(new String(original, StandardCharsets.UTF_8).trim());
    }

    /**
     * PR #611 local Codex run 2 (P1): the server reads {@code config.yml} through Bukkit, which splits a flat dotted key.
     * Capabilities the operator turned off as {@code ultipanel.capabilities.logs: false} must still read {@code false}
     * after the migration: the keys count as present, and a nested {@code ultipanel} section that would replace them as
     * Bukkit reads the file is never written.
     */
    @Test
    void flatDottedCapabilityKeysTheOperatorTurnedOffStayOff() throws Exception {
        byte[] original = "ultipanel.capabilities.logs: false\nultipanel.capabilities.monitoring: false\n"
                .getBytes(StandardCharsets.UTF_8);
        File file = write(original);
        long modified = file.lastModified();

        assertThat(migrate(file)).as("nothing is written, so no reload is requested").isFalse();

        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
        assertThat(file.lastModified()).isEqualTo(modified);
        YamlConfiguration server = YamlConfiguration.loadConfiguration(file);
        assertThat(server.getBoolean("ultipanel.capabilities.logs", true)).isFalse();
        assertThat(server.getBoolean("ultipanel.capabilities.monitoring", true)).isFalse();
        List<String> warnings = new ArrayList<>();
        for (LogRecord record : migrationLog) {
            if (record.getLevel().intValue() >= Level.WARNING.intValue()) {
                warnings.add(record.getMessage());
            }
        }
        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0)).contains(file.getAbsolutePath()).contains("ultipanel.capabilities.logs")
                .doesNotContain("false");
        assertThat(gateWarnings).isEmpty();
    }

    @Test
    void aFlatDottedKeyAfterTheNestedSectionCountsAsPresentAndIsNotInsertedAgain() throws Exception {
        String original = "ultipanel:\n  capabilities:\n    commands: false\nultipanel.capabilities.logs: false\n";
        File file = write(original.getBytes(StandardCharsets.UTF_8));

        assertThat(migrate(file)).as("the genuinely missing keys are inserted").isTrue();

        String after = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        assertThat(after).contains("ultipanel.capabilities.logs: false\n").contains("    monitoring: true\n")
                .contains("    commands: false\n");
        assertThat(after).as("logs is present as Bukkit reads it, so no nested logs line is added")
                .doesNotContain("    logs:");
        YamlConfiguration server = YamlConfiguration.loadConfiguration(file);
        assertThat(server.getBoolean("ultipanel.capabilities.logs", true)).isFalse();
        assertThat(server.getBoolean("ultipanel.capabilities.commands", true)).isFalse();
        assertThat(server.getBoolean("ultipanel.capabilities.monitoring", false)).isTrue();
        assertThat(server.getStringList("ultipanel.files.editable-roots")).containsExactly("plugins", "logs");
        assertThat(gateWarnings).isEmpty();
    }

    @Test
    void aGenuinelyMissingCapabilityIsStillInsertedNextToTheOperatorsNestedValues() throws Exception {
        File file = write("ultipanel:\n  capabilities:\n    logs: false\n".getBytes(StandardCharsets.UTF_8));

        assertThat(migrate(file)).isTrue();

        YamlConfiguration server = YamlConfiguration.loadConfiguration(file);
        assertThat(server.getBoolean("ultipanel.capabilities.logs", true)).isFalse();
        assertThat(server.isSet("ultipanel.capabilities.monitoring")).isTrue();
        assertThat(server.isSet("ultipanel.logging.action-log.max-files")).isTrue();
        assertThat(gateWarnings).isEmpty();
    }

    /**
     * The two operator switches this plan adds reach an existing file the same way every other
     * capability does: inserted with the framework's comments, and nothing else touched.
     */
    @Test
    void aConfigWithoutTheRemoteActionSwitchesGainsExactlyThoseTwoKeys() throws Exception {
        String shipped = new String(resource("/config.yml"), StandardCharsets.UTF_8);
        String without = shipped
                .replace(switchBlock(Capability.POWER_ACTIONS), "")
                .replace(switchBlock(Capability.PLAYER_ACTIONS), "");
        assertThat(without).doesNotContain("power-actions").doesNotContain("player-actions");

        Path written = assertInsertedOnly(without.getBytes(StandardCharsets.UTF_8));

        YamlConfiguration server = YamlConfiguration.loadConfiguration(written.toFile());
        assertThat(server.getBoolean(Capability.POWER_ACTIONS.getConfigPath(), true)).isFalse();
        assertThat(server.getBoolean(Capability.PLAYER_ACTIONS.getConfigPath(), true)).isFalse();
        assertThat(server.getComments(Capability.POWER_ACTIONS.getConfigPath()))
                .containsExactlyElementsOf(Capability.POWER_ACTIONS.getCommentLines());
        assertThat(server.getComments(Capability.PLAYER_ACTIONS.getConfigPath()))
                .containsExactlyElementsOf(Capability.PLAYER_ACTIONS.getCommentLines());
    }

    /** A toggle that the operator set does not keep a later version from adding its keys. */
    @ParameterizedTest
    @ValueSource(strings = {"  fixed:\n    module:MyTree/glow: on\n  #   module:MyTree/fell-tree: off\n",
            "  fixed:\n    module:MyTree/fell-tree: off\n"})
    void aConfigWithASetToggleGainsKeysToo(String fixed) throws Exception {
        String shipped = new String(resource("/config.yml"), StandardCharsets.UTF_8);
        String without = shipped.replace(switchBlock(Capability.PLAYER_BANS), "")
                .replace("  fixed:\n  #   module:MyTree/fell-tree: off\n", fixed);
        assertThat(without).doesNotContain("player-bans").contains("module:MyTree/", fixed);

        assertInsertedOnly(without.getBytes(StandardCharsets.UTF_8));
    }

    /** A file of an earlier version gains the switch, off, with its comment; what the operator has is kept. */
    @Test
    void aConfigWithoutThePlayerBansSwitchGainsOnlyThatSwitch() throws Exception {
        String shipped = new String(resource("/config.yml"), StandardCharsets.UTF_8);
        String block = switchBlock(Capability.PLAYER_BANS);
        String without = shipped.replace(block, "").replace("player-actions: false", "player-actions: true");
        assertThat(without).doesNotContain("player-bans").contains("player-actions: true");
        File file = write(without.getBytes(StandardCharsets.UTF_8));

        assertThat(migrate(file)).isTrue();

        String after = Files.readString(file.toPath());
        assertThat(after).contains(block);
        assertThat(after.replace(block, "")).isEqualTo(without);
        assertThat(gateWarnings).isEmpty();
    }

    /**
     * An operator who already turned the switch on keeps that value: the migration inserts missing
     * keys only and never rewrites a value it finds.
     */
    @Test
    void anOperatorSetRemoteActionSwitchIsNeverRewritten() throws Exception {
        byte[] original = "ultipanel:\n  capabilities:\n    power-actions: true\n"
                .getBytes(StandardCharsets.UTF_8);
        File file = write(original);

        assertThat(migrate(file)).isTrue();

        YamlConfiguration server = YamlConfiguration.loadConfiguration(file);
        assertThat(server.getBoolean(Capability.POWER_ACTIONS.getConfigPath())).isTrue();
        assertThat(server.getBoolean(Capability.PLAYER_ACTIONS.getConfigPath(), true)).isFalse();
        assertThat(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .startsWith(new String(original, StandardCharsets.UTF_8).trim());
    }

    @Test
    void anUnparseableFileLogsOnlyItsSafeLocationWithoutAParserSnippetOrThrowable() throws Exception {
        String secret = "migration-secret-sentinel";
        byte[] original = ("password: [" + secret + "\n").getBytes(StandardCharsets.UTF_8);
        File file = write(original);
        ConfigLoadResult loaded = ConfigDocument.load(file.toPath());
        assertThat(loaded.state()).isEqualTo(ConfigLoadResult.State.UNPARSEABLE);
        assertThat(loaded.parserMessage()).as("the parser message really contains the fictional secret").contains(secret);

        assertThat(migrate(file)).isFalse();

        assertThat(migrationLog).hasSize(1);
        LogRecord record = migrationLog.get(0);
        assertThat(record.getLevel()).isEqualTo(Level.SEVERE);
        assertThat(record.getMessage()).contains(file.getAbsolutePath(), "invalid YAML at line 2, column 1")
                .doesNotContain(secret).doesNotContain("password:");
        assertThat(record.getThrown()).as("logging a sanitized message with the raw throwable still leaks").isNull();
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
        assertThat(gateWarnings).isEmpty();
    }

    @Test
    void anIndentationErrorReportsTheProblemMarkInsteadOfTheEnclosingBlock() throws Exception {
        byte[] original = "a:\n  b: migration-secret-sentinel\n  c: 2\n d: 3\n".getBytes(StandardCharsets.UTF_8);
        File file = write(original);

        assertThat(migrate(file)).isFalse();

        assertThat(migrationLog).hasSize(1);
        LogRecord record = migrationLog.get(0);
        assertThat(record.getLevel()).isEqualTo(Level.SEVERE);
        assertThat(record.getMessage()).contains("invalid YAML at line 4, column 2")
                .doesNotContain("migration-secret-sentinel", "line 1, column 1", "\n", "\r");
        assertThat(record.getThrown()).isNull();
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
    }

    @Test
    void anUnreadableLoadLogsItsFailureClassButNotItsMessageOrThrowable() throws Exception {
        File file = write("language: zh\n".getBytes(StandardCharsets.UTF_8));
        byte[] original = Files.readAllBytes(file.toPath());
        ConfigLoadResult unreadable = mock(ConfigLoadResult.class);
        when(unreadable.state()).thenReturn(ConfigLoadResult.State.UNREADABLE);
        when(unreadable.cause()).thenReturn(new IOException("migration-secret-sentinel"));

        try (MockedStatic<ConfigDocument> reads = mockStatic(ConfigDocument.class)) {
            reads.when(() -> ConfigDocument.load(file.toPath())).thenReturn(unreadable);
            assertThat(migrate(file)).isFalse();
        }

        assertThat(migrationLog).hasSize(1);
        assertThat(migrationLog.get(0).getMessage()).contains(file.getAbsolutePath(), "unreadable", "IOException")
                .doesNotContain("migration-secret-sentinel");
        assertThat(migrationLog.get(0).getThrown()).isNull();
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
    }

    @Test
    void anAbsentFileIsNamedWithoutBeingCreated() throws Exception {
        File file = directory.resolve("absent-config.yml").toFile();

        assertThat(migrate(file)).isFalse();

        assertThat(file).doesNotExist();
        assertThat(migrationLog).hasSize(1);
        assertThat(migrationLog.get(0).getLevel()).isEqualTo(Level.SEVERE);
        assertThat(migrationLog.get(0).getMessage()).contains(file.getAbsolutePath(), "absent");
        assertThat(migrationLog.get(0).getThrown()).isNull();
    }

    static Stream<String> blockingScalars() {
        return Stream.of("ultipanel: migration-secret-sentinel\n", "ultipanel:\n  capabilities: false\n");
    }

    @ParameterizedTest
    @MethodSource("blockingScalars")
    void aScalarBlockingASectionIsNotMisreportedAsADottedKeyCollision(String text) throws Exception {
        byte[] original = text.getBytes(StandardCharsets.UTF_8);
        File file = write(original);

        assertThat(migrate(file)).isFalse();

        assertMigrationValidationWarning(file, text.startsWith("ultipanel: migration") ? "ultipanel" : "ultipanel.capabilities");
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
    }

    @Test
    void aFileChangedBeforeValidationIsNotMisreportedAsADottedKeyCollision() throws Exception {
        byte[] original = "language: zh\n".getBytes(StandardCharsets.UTF_8);
        File file = write(original);
        ConfigLoadResult loaded = ConfigDocument.load(file.toPath());
        ConfigLoadResult changed = mock(ConfigLoadResult.class);
        when(changed.state()).thenReturn(ConfigLoadResult.State.LOADED);
        when(changed.fingerprint()).thenReturn("different-fingerprint");

        try (MockedStatic<ConfigDocument> reads = mockStatic(ConfigDocument.class)) {
            reads.when(() -> ConfigDocument.load(file.toPath())).thenReturn(loaded, loaded, changed);
            assertThat(migrate(file)).isFalse();
        }

        assertMigrationValidationWarning(file, "the whole file");
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
    }

    @Test
    void anUnreadableRenderingIsNotMisreportedAsADottedKeyCollision() throws Exception {
        byte[] original = "language: zh\n".getBytes(StandardCharsets.UTF_8);
        File file = write(original);
        ConfigLoadResult loaded = ConfigDocument.load(file.toPath());
        ConfigLoadResult fresh = mock(ConfigLoadResult.class);
        ConfigDocument candidate = mock(ConfigDocument.class);
        when(fresh.state()).thenReturn(ConfigLoadResult.State.LOADED);
        when(fresh.fingerprint()).thenReturn(loaded.fingerprint());
        when(fresh.document()).thenReturn(candidate);
        when(candidate.render()).thenReturn("password: [migration-secret-sentinel\n");

        try (MockedStatic<ConfigDocument> reads = mockStatic(ConfigDocument.class)) {
            reads.when(() -> ConfigDocument.load(file.toPath())).thenReturn(loaded, loaded, fresh);
            assertThat(migrate(file)).isFalse();
        }

        assertMigrationValidationWarning(file, "the whole file");
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
    }

    @Test
    void aChangedFileDuringTheBukkitRereadWarnsOnceWithoutWritingAndRetriesNextStart() throws Exception {
        File file = write("language: zh\n".getBytes(StandardCharsets.UTF_8));
        ConfigLoadResult loaded = ConfigDocument.load(file.toPath());
        byte[] edited = "language: en\n# operator edit\n".getBytes(StandardCharsets.UTF_8);
        Files.write(file.toPath(), edited);
        ConfigLoadResult changed = ConfigDocument.load(file.toPath());

        try (MockedStatic<ConfigDocument> reads = mockStatic(ConfigDocument.class)) {
            reads.when(() -> ConfigDocument.load(file.toPath())).thenReturn(loaded, changed);
            assertThat(migrate(file)).isFalse();
        }

        assertBukkitRereadWarning(file);
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(edited);
        assertThat(migrate(file)).as("the next start retries rather than permanently protecting the file").isTrue();
    }

    @Test
    void anUnavailableBukkitRereadWarnsOnceWithoutWriting() throws Exception {
        byte[] original = "language: zh\n".getBytes(StandardCharsets.UTF_8);
        File file = write(original);
        ConfigLoadResult loaded = ConfigDocument.load(file.toPath());
        ConfigLoadResult unreadable = mock(ConfigLoadResult.class);
        when(unreadable.state()).thenReturn(ConfigLoadResult.State.UNREADABLE);

        try (MockedStatic<ConfigDocument> reads = mockStatic(ConfigDocument.class)) {
            reads.when(() -> ConfigDocument.load(file.toPath())).thenReturn(loaded, unreadable);
            assertThat(migrate(file)).isFalse();
        }

        assertBukkitRereadWarning(file);
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
    }

    @Test
    void aBukkitParserFailureWarnsWithoutItsMessageOrThrowable() throws Exception {
        byte[] original = "language: zh\n".getBytes(StandardCharsets.UTF_8);
        File file = write(original);

        try (MockedConstruction<YamlConfiguration> parsers = mockConstruction(YamlConfiguration.class,
                (parser, context) -> doThrow(new InvalidConfigurationException("migration-secret-sentinel"))
                        .when(parser).loadFromString(anyString()))) {
            assertThat(migrate(file)).isFalse();
            assertThat(parsers.constructed()).hasSize(1);
        }

        assertBukkitRereadWarning(file);
        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
    }

    private void assertMigrationValidationWarning(File file, String key) {
        assertThat(migrationLog).hasSize(1);
        assertThat(migrationLog.get(0).getLevel()).isEqualTo(Level.WARNING);
        assertThat(migrationLog.get(0).getMessage()).contains(file.getAbsolutePath(), key, "validation")
                .doesNotContain("a flat dotted key").doesNotContain("migration-secret-sentinel").doesNotContain("false");
        if ("the whole file".equals(key)) {
            assertThat(migrationLog.get(0).getMessage()).doesNotContain("for example");
        } else {
            // #826: a named key says why, with examples covering both layouts that produce it.
            assertThat(migrationLog.get(0).getMessage()).contains("would change how the server reads '" + key + "'",
                    "for example", "dotted key and as a nested section", "a value where the inserted keys need a section");
        }
        assertThat(migrationLog.get(0).getThrown()).isNull();
        assertThat(gateWarnings).isEmpty();
    }

    private void assertBukkitRereadWarning(File file) {
        assertThat(migrationLog).hasSize(1);
        assertThat(migrationLog.get(0).getLevel()).isEqualTo(Level.WARNING);
        assertThat(migrationLog.get(0).getMessage()).contains(file.getAbsolutePath(), "read", "next start", "unchanged")
                .doesNotContain("migration-secret-sentinel");
        assertThat(migrationLog.get(0).getThrown()).isNull();
        assertThat(gateWarnings).isEmpty();
    }

    /** The comment and key lines the capability migration writes for one switch. */
    private static String switchBlock(Capability capability) {
        StringBuilder text = new StringBuilder();
        for (String line : capability.getCommentLines()) {
            text.append("    # ").append(line).append('\n');
        }
        return text.append("    ").append(capability.getConfigKey()).append(": ")
                .append(capability.getDefaultEnabled()).append('\n').toString();
    }

    /** Runs the migration on {@code original}; asserts written, every original line kept in order, values = original + keys. */
    private Path assertInsertedOnly(byte[] original) throws Exception {
        File file = write(original);

        assertThat(migrate(file)).as("the migration wrote the file").isTrue();

        byte[] after = Files.readAllBytes(file.toPath());
        List<String> before = lines(new String(original, StandardCharsets.UTF_8));
        List<String> now = lines(new String(after, StandardCharsets.UTF_8));
        int matched = 0;
        for (String line : now) {
            if (matched < before.size() && line.equals(before.get(matched))) {
                matched++;
            }
        }
        assertThat(matched).as("every original line is kept, byte for byte and in order").isEqualTo(before.size());
        Map<String, Object> expected = ConfigDocument.parse(new String(original, StandardCharsets.UTF_8)).toPlain();
        Map<String, Object> actual = ConfigDocument.parse(new String(after, StandardCharsets.UTF_8)).toPlain();
        for (List<String> path : MIGRATED) {
            if (!contains(expected, path)) {
                assertThat(contains(actual, path)).as("inserted %s", path).isTrue();
                remove(actual, path, expected);
            }
        }
        assertThat(actual).as("nothing but the migrated keys changed").isEqualTo(expected);
        for (Capability capability : Capability.values()) {
            if (capability.getConfigKey() != null) {
                assertThat(new String(after, StandardCharsets.UTF_8)).contains("# " + capability.getCommentLines().get(0));
            }
        }
        assertThat(gateWarnings).isEmpty();
        return file.toPath();
    }

    private void assertRefused(String text, String reasonWord) throws Exception {
        byte[] original = text.getBytes(StandardCharsets.UTF_8);
        File file = write(original);
        long modified = file.lastModified();

        assertThat(migrate(file)).as("no reload is requested after a refusal").isFalse();

        assertThat(Files.readAllBytes(file.toPath())).isEqualTo(original);
        assertThat(file.lastModified()).isEqualTo(modified);
        long warnings = gateWarnings.size() + migrationLog.stream()
                .filter(record -> record.getLevel().intValue() >= Level.WARNING.intValue()).count();
        assertThat(warnings).as("one WARNING").isEqualTo(1);
        String message = gateWarnings.isEmpty() ? "" : gateWarnings.get(0).getMessage();
        assertThat(message).contains(reasonWord).contains("ultipanel.capabilities.monitoring")
                .contains("ultipanel.commands.blocklist").contains("ultipanel.files.editable-roots")
                .contains("ultipanel.logging.action-log.max-files");

        // What JavaPlugin#getConfig() returns for the refused file: the file, with the jar's config.yml as defaults.
        YamlConfiguration effective = YamlConfiguration.loadConfiguration(file);
        try (InputStream jar = getClass().getResourceAsStream("/config.yml")) {
            effective.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(jar, StandardCharsets.UTF_8)));
        }
        for (Capability capability : Capability.values()) {
            if (capability.getConfigKey() != null) {
                assertThat(effective.get(capability.getConfigPath())).as(capability.getConfigPath())
                        .isEqualTo(capability.getDefaultEnabled());
            }
        }
        assertThat(effective.getStringList("ultipanel.commands.blocklist"))
                .containsExactly("op", "deop", "stop", "restart", "reload", "ban-ip", "pardon-ip", "whitelist", "save-off",
                        "save-all", "execute", "return", "function");
        assertThat(effective.getStringList("ultipanel.files.editable-roots")).containsExactly("plugins", "logs");
        assertThat(effective.getLong("ultipanel.logging.action-log.max-size-bytes")).isEqualTo(1_048_576L);
        assertThat(effective.getInt("ultipanel.logging.action-log.max-files")).isEqualTo(5);
    }

    private File write(byte[] bytes) throws IOException {
        Path file = Files.createTempDirectory(directory, "cfg").resolve("config.yml");
        Files.write(file, bytes);
        file.toFile().setLastModified(file.toFile().lastModified() - 10_000L);
        return file.toFile();
    }

    private boolean migrate(File file) throws Exception {
        Method method = UltiTools.class.getDeclaredMethod("migrateCapabilitiesConfig", File.class, Logger.class);
        trustAccess(method);
        try {
            return (boolean) method.invoke(null, file, logger);
        } catch (InvocationTargetException failure) {
            throw (Exception) failure.getCause();
        }
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private static void trustAccess(Method method) {
        // The migration is a private static test seam of the plugin main class (no live server needed).
        method.setAccessible(true);
    }

    private byte[] resource(String name) throws IOException {
        try (InputStream in = getClass().getResourceAsStream(name)) {
            assertThat(in).as(name).isNotNull();
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    private static List<String> lines(String text) {
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                result.add(text.substring(start, i + 1));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            result.add(text.substring(start));
        }
        return result;
    }

    private static List<List<String>> migratedPaths() {
        List<List<String>> paths = new ArrayList<>();
        for (Capability capability : Capability.values()) {
            if (capability.getConfigKey() != null) {
                paths.add(Arrays.asList(capability.getConfigPath().split("\\.")));
            }
        }
        paths.add(Arrays.asList("ultipanel", "commands", "blocklist"));
        paths.add(Arrays.asList("ultipanel", "files", "editable-roots"));
        paths.add(Arrays.asList("ultipanel", "logging", "action-log", "max-size-bytes"));
        paths.add(Arrays.asList("ultipanel", "logging", "action-log", "max-files"));
        return paths;
    }

    @SuppressWarnings("unchecked")
    private static boolean contains(Map<String, Object> tree, List<String> path) {
        Object node = tree;
        for (String key : path) {
            if (!(node instanceof Map) || !((Map<String, Object>) node).containsKey(key)) {
                return false;
            }
            node = ((Map<String, Object>) node).get(key);
        }
        return true;
    }

    /** Removes {@code path} from {@code tree}, then every mapping on the way that is now empty and absent from {@code base}. */
    @SuppressWarnings("unchecked")
    private static void remove(Map<String, Object> tree, List<String> path, Map<String, Object> base) {
        List<Map<String, Object>> chain = new ArrayList<>();
        Map<String, Object> node = tree;
        for (int i = 0; i < path.size() - 1; i++) {
            chain.add(node);
            node = (Map<String, Object>) node.get(path.get(i));
        }
        node.remove(path.get(path.size() - 1));
        for (int i = path.size() - 2; i >= 0; i--) {
            Map<String, Object> child = (Map<String, Object>) chain.get(i).get(path.get(i));
            if (child.isEmpty() && !contains(base, path.subList(0, i + 1))) {
                chain.get(i).remove(path.get(i));
            }
        }
    }
}
