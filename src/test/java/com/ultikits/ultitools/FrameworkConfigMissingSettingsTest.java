package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.services.impl.DefaultEmailService;
import com.ultikits.ultitools.utils.TestLogCapture;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import javax.mail.internet.MimeMessage;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** An existing {@code config.yml} gains every shipped setting it is missing, insert only (#2405). */
class FrameworkConfigMissingSettingsTest {
    /** Follows a key in the shipped file, so it belongs to no inserted key. The comment above the key names it too. */
    private static final String EXAMPLE_BELOW_FIXED = "#   module:MyTree/fell-tree: off";

    @TempDir Path directory;
    private final List<String> log = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private final UltiTools plugin = mock(UltiTools.class);
    private Path file;

    @BeforeEach void setUp() {
        file = directory.resolve("config.yml");
        logger.setUseParentHandlers(false);
        logger.addHandler(record(log));
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(logger);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7.0.0", "7.10.0", "7.14.1", "7.16.0"})
    void anUpgradedServerSeesEveryShippedSetting(String version) throws Exception {
        String before = resource("/framework-config/config-" + version + ".yml");

        start(before);

        String after = Files.readString(file);
        assertLinesKept(before, after);
        assertThat(missing(after)).isEmpty();
        assertSameSettings(before, after);
        assertThat(log).isEmpty();
        verify(plugin).reloadConfig();
    }

    /** The comments come along, those of sections included. */
    @Test void everyCommentOfAnInsertedSettingIsShown() throws Exception {
        start(resource("/framework-config/config-7.0.0.yml"));

        List<String> written = Files.readString(file).lines().map(String::strip).toList();
        String shipped = resource("/config.yml");
        for (String section : List.of("sqlite:", "player-settings:", "logging:", "snapshots:", "item-names:", "dialog-panel:")) {
            assertThat(written).as(section).containsSubsequence(block(shipped, section));
        }
        assertThat(written).contains("# Restart after changing this setting.", "allow-json-fallback: false")
                .doesNotContain(EXAMPLE_BELOW_FIXED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"7.0.0", "7.10.0", "7.16.0"})
    void theSecondStartLeavesTheFileAlone(String version) throws Exception {
        start(resource("/framework-config/config-" + version + ".yml"));
        byte[] first = Files.readAllBytes(file);

        step();

        assertThat(Files.readAllBytes(file)).isEqualTo(first);
        verify(plugin).reloadConfig(); // By the first start only.
        assertThat(log).isEmpty();
    }

    @Test void aNewServerNeedsNothing() throws Exception {
        start(resource("/config.yml"));

        assertThat(Files.readString(file)).isEqualTo(resource("/config.yml"));
        verify(plugin, never()).reloadConfig();
    }

    /** The comment tells the operator to write lines below {@code fixed:}, so nothing may follow the colon. */
    @Test void aLineWrittenBelowTheInsertedFixedKeyIsRead() throws Exception {
        start(resource("/framework-config/config-7.10.0.yml"));

        String after = Files.readString(file);
        assertThat(after).contains("\n  fixed:\n");
        assertThat(yaml(after.replace("\n  fixed:\n", "\n  fixed:\n    module:MyTree/fell-tree: off\n"))
                .get("player-settings.fixed.module:MyTree/fell-tree")).isEqualTo(false);
    }

    /** Hand-written files. What the operator set keeps its bytes and its meaning, and the rest is completed. */
    @ParameterizedTest
    @ValueSource(strings = {
        "language: zh\n",
        "language: zh   # ours\r\ndatasource:\r\n  type: json\r\n",
        "datasource:\n  type: mysql\nmysql:\n  enable: true\n  host: db\n  password: 'p#1'\nlanguage: zh\n",
        "language: zh\n#snapshots:\n#  enabled: false\n#logging:\n#  redact-sensitive-commands: false\n",
        "language: zh\nsnapshots:\n    enabled: no # ours\n\n\n# end\n",
        "player-settings:\n  fixed:\n    module:MyTree/glow: on\nlanguage: zh",
        "language: zh\nours: {a: 0x1F}\no.O: x\n"})
    void whatTheOperatorWroteStays(String before) throws Exception {
        start(before);

        String after = Files.readString(file);
        assertLinesKept(before, after);
        assertThat(missing(after)).isEmpty();
        assertSameSettings(before, after);
        assertThat(log).isEmpty();
    }

    /** The code answers a missing sender itself, so the inserted one must lead to the same mail (#2405). */
    @ParameterizedTest
    @ValueSource(strings = {"", "  from:\n    address: me@example.invalid\n", "  from:\n    name: Ours\n",
            "  from:\n    #address: \"other@example.invalid\"\n    name: Ours\n", "  from:\n"})
    void mailKeepsItsSenderAddressAndName(String from) throws Exception {
        String before = "email:\n  enable: true\n  smtp:\n    host: mail.example.invalid\n"
                + "    username: login@example.invalid\n    password: x\n" + from + "language: zh\n";
        String sender = sender(before);
        assertThat(sender).contains(from.contains("\n    address") ? "<me@example.invalid>" : "<login@example.invalid>");

        start(before);

        assertThat(yaml(Files.readString(file)).isSet("email.from.address")).isEqualTo(!"  from:\n".equals(from));
        assertThat(sender(Files.readString(file))).isEqualTo(sender);
    }

    /** The comment says two spaces deeper than {@code fixed}, whatever indentation the file has. */
    @Test void theFixedCommentHoldsInAFileIndentedByFourSpaces() throws Exception {
        start("snapshots:\n    enabled: true\n");

        String after = Files.readString(file);
        assertThat(after).contains("two spaces deeper than fixed", "\n    fixed:\n");
        assertThat(yaml(after.replace("\n    fixed:\n", "\n    fixed:\n      module:MyTree/fell-tree: off\n"))
                .get("player-settings.fixed.module:MyTree/fell-tree")).isEqualTo(false);
    }

    /** A deleted setting comes back with its default, which already applied. An empty section is a way to keep it out. */
    @Test void aDeletedSectionComesBackAndAnEmptyOneStays() throws Exception {
        String shipped = resource("/config.yml");
        int from = shipped.indexOf("logging:\n");
        String deleted = shipped.substring(0, from) + shipped.substring(shipped.indexOf("snapshots:\n"));
        start(deleted);
        assertThat(yaml(Files.readString(file)).getBoolean("logging.redact-sensitive-commands")).isTrue();
        assertSameSettings(deleted, Files.readString(file));

        String empty = shipped.substring(0, from) + "logging:\n" + shipped.substring(shipped.indexOf("snapshots:\n"));
        start(empty);
        assertThat(Files.readString(file)).isEqualTo(empty);
        assertSameSettings(shipped, empty);
    }

    /** One section that cannot be completed does not keep the others out. */
    @ParameterizedTest
    @ValueSource(strings = {"snapshots: off", "snapshots: ~", "snapshots:", "snapshots: []"})
    void aValueInPlaceOfASectionStays(String written) throws Exception {
        String before = "language: zh\n" + written + "\n";
        start(before);

        String after = Files.readString(file);
        assertLinesKept(before, after);
        assertThat(missing(after)).containsExactly("snapshots.enabled");
        assertThat(log).isEmpty();
    }

    @Test void flatDottedKeysKeepTheirMeaningAndOneWarningNamesEachSection() throws Exception {
        String before = "mysql.password: private-password\nmysql.enable: true\ndatasource.type: mysql\nlanguage: zh\n";
        start(before);

        String after = Files.readString(file);
        assertLinesKept(before, after);
        assertSameSettings(before, after);
        assertThat(missing(after)).allMatch(key -> key.startsWith("mysql.") || key.startsWith("datasource."))
                .contains("mysql.host", "datasource.flushRate");
        assertThat(log).hasSize(2).allMatch(line -> line.contains(file.toString()) && line.contains("unchanged"))
                .noneMatch(line -> line.contains("private-password"));
    }

    /** The write gate refuses the whole file, which is said once and not for each section. */
    @Test void aFileWithAnchorsStaysWithOneWarning() throws Exception {
        List<String> refusals = new ArrayList<>();
        try (var gate = new TestLogCapture()) {
            gate.attach(OperatorFileWriter.class, record(refusals));
            String before = "base: &b {x: 1}\ncopy: *b\n";
            start(before);

            assertThat(Files.readString(file)).isEqualTo(before);
            assertThat(refusals).singleElement().asString().contains("anchors");
            assertThat(log).isEmpty();
            verify(plugin, never()).reloadConfig();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"password: [private\n", "# nothing set\n", ""})
    void aFileWithoutUsableSettingsStays(String before) throws Exception {
        start(before);

        assertThat(Files.readString(file)).isEqualTo(before);
        assertThat(log).hasSizeLessThanOrEqualTo(1).noneMatch(line -> line.contains("private"));
        verify(plugin, never()).reloadConfig();
    }

    /** A server that may not write gets one report, and the start goes on. */
    @Test void aReadOnlyFileIsReportedOnce() throws Exception {
        assumeThat(directory.getFileSystem().supportedFileAttributeViews()).contains("posix");
        assumeThat(System.getProperty("user.name")).isNotEqualTo("root");
        String before = resource("/framework-config/config-7.10.0.yml");
        Files.writeString(file, before);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--------"));
        Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("r-x------"));
        try {
            step();
        } finally {
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        }

        assertThat(Files.readString(file)).isEqualTo(before);
        assertThat(log).singleElement().asString().contains(file.toString());
        verify(plugin, never()).reloadConfig();
    }

    /** What was written before the failure is read again. */
    @Test void aWriteThatFailsHalfwayIsReportedOnceAndDoesNotStopTheStart() throws Exception {
        String before = resource("/framework-config/config-7.0.0.yml");
        Files.writeString(file, before);
        try (var gate = mockStatic(OperatorFileWriter.class, CALLS_REAL_METHODS)) {
            int[] writes = {0};
            gate.when(() -> OperatorFileWriter.write(any(), any(), any(), any())).thenAnswer(call -> {
                if (++writes[0] == 3) { throw new IOException("disk full"); }
                return call.callRealMethod();
            });
            step();
            assertThat(writes[0]).isEqualTo(3);
        }

        assertLinesKept(before, Files.readString(file));
        assertThat(log).singleElement().asString().contains(file.toString(), "disk full");
        verify(plugin).reloadConfig();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Builds the mail without a mail server.
    private static String sender(String text) throws Exception {
        Method create = DefaultEmailService.class.getDeclaredMethod("createMessage", FileConfiguration.class, String.class,
                String.class, String.class, boolean.class);
        create.setAccessible(true);
        return ((MimeMessage) create.invoke(new DefaultEmailService(), onServer(text), "to@example.invalid", "s", "c", false))
                .getFrom()[0].toString();
    }

    private void start(String text) throws Exception {
        Files.writeString(file, text);
        step();
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // A private start-up step. It needs no server.
    private void step() throws Exception {
        Method step = UltiTools.class.getDeclaredMethod("migrateCapabilitiesConfig");
        step.setAccessible(true);
        step.invoke(plugin);
    }

    /** Every line of the operator, with its line ending, in the same order. Only the last line may gain an ending. */
    private static void assertLinesKept(String before, String after) {
        List<String> kept = new ArrayList<>(List.of(before.split("(?<=\n)")));
        String last = kept.removeLast();
        List<String> now = List.of(after.split("(?<=\n)"));
        if (!kept.isEmpty()) { assertThat(now).containsSubsequence(kept); }
        assertThat(now.stream().map(String::stripTrailing)).contains(last.stripTrailing());
    }

    /** Every setting reads as before, with the shipped file as the defaults, as on a server. */
    private static void assertSameSettings(String before, String after) throws Exception {
        YamlConfiguration was = onServer(before);
        YamlConfiguration is = onServer(after);
        for (String key : was.getKeys(true)) {
            if (!was.isConfigurationSection(key)) { assertThat(is.get(key)).as(key).isEqualTo(was.get(key)); }
        }
        YamlConfiguration shipped = yaml(resource("/config.yml"));
        for (String key : shipped.getKeys(true)) {
            if (!shipped.isConfigurationSection(key)) { assertThat(is.get(key)).as(key).isEqualTo(was.get(key)); }
        }
    }

    private static YamlConfiguration onServer(String text) throws Exception {
        YamlConfiguration config = yaml(text);
        config.setDefaults(yaml(resource("/config.yml")));
        return config;
    }

    /** The shipped settings that a text does not show, {@code player-settings.fixed} without a value included. */
    private static List<String> missing(String text) throws Exception {
        ConfigDocument document = ConfigDocument.parse(text);
        List<String> missing = new ArrayList<>();
        collectMissing(ConfigDocument.parse(resource("/config.yml")).toPlain(), List.of(), document, missing);
        return missing;
    }

    private static void collectMissing(java.util.Map<?, ?> shipped, List<String> parent, ConfigDocument document,
                                       List<String> missing) {
        shipped.forEach((key, value) -> {
            List<String> path = new ArrayList<>(parent);
            path.add(key.toString());
            if (value instanceof java.util.Map<?, ?> nested && !nested.isEmpty()) {
                collectMissing(nested, path, document, missing);
            } else if (!document.contains(path)) {
                missing.add(String.join(".", path));
            }
        });
    }

    /** The lines of a shipped section and of the comment above it, without blank lines and quotes. */
    private static List<String> block(String shipped, String section) {
        List<String> lines = shipped.lines().toList();
        int key = lines.indexOf(section);
        int from = key;
        while (lines.get(from - 1).startsWith("#")) { from--; }
        int to = key + 1;
        while (to < lines.size() && (lines.get(to).isBlank() || lines.get(to).startsWith(" "))) { to++; }
        return lines.subList(from, to).stream().map(String::strip)
                .filter(line -> line.startsWith("#") && !line.equals(EXAMPLE_BELOW_FIXED)).toList();
    }

    private static Handler record(List<String> lines) {
        return new Handler() {
            @Override public void publish(LogRecord line) { lines.add(line.getMessage()); }

            @Override public void flush() { /* Lines are kept in memory. */ }

            @Override public void close() { /* No resource is held. */ }
        };
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(text);
        return config;
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = UltiTools.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
