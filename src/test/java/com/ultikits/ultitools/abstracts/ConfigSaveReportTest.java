package com.ultikits.ultitools.abstracts;

import static com.ultikits.ultitools.text.ModuleTextStubs.stubModuleTexts;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.lenient;

import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.document.AtomicConfigWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/** Each new change that {@link AbstractConfigEntity#save()} cannot write is named once in the log (#2410). */
class ConfigSaveReportTest {
    private static final String PATH = "report.yml";
    private static final String BROKEN = "limit: [broken\n";
    private static final String UNREAD = "could not be read or parsed when it was last loaded";

    @TempDir Path directory;
    private UltiToolsPlugin plugin;

    @ConfigEntity(PATH)
    public static class Values extends AbstractConfigEntity {
        @ConfigEntry(path = "limit") int limit = 10;
        @ConfigEntry(path = "name") String name = "default";
        @ConfigEntry(path = "homes") Map<String, String> homes = new LinkedHashMap<>();
        public Values(String path) { super(path); }
    }

    @ConfigEntity(PATH)
    public static class Timed extends AbstractConfigEntity {
        @ConfigEntry(path = "cooldown") Duration cooldown = Duration.ofSeconds(5);
        @ConfigEntry(path = "limit") int limit = 10;
        public Timed(String path) { super(path); }
    }

    @BeforeEach void setUp() {
        plugin = Mockito.mock(UltiToolsPlugin.class);
        lenient().when(plugin.getPluginName()).thenReturn("ReportModule");
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
        stubModuleTexts(plugin);
    }

    private Path file() { return directory.resolve(PATH); }

    /** The server could read the file, but not insert the missing settings. */
    private Values withFailedStartupWrite(String text) throws IOException {
        Files.writeString(file(), text);
        Values config = new Values(PATH);
        try (var writer = Mockito.mockStatic(AtomicConfigWriter.class, CALLS_REAL_METHODS)) {
            writer.when(() -> AtomicConfigWriter.stage(Mockito.any(Path.class), Mockito.anyString()))
                    .thenThrow(new IOException("disk full"));
            assertThatThrownBy(() -> config.init(plugin)).isInstanceOf(IOException.class);
        }
        assertThat(config.isProtectedByFailedInitializationWrite()).isTrue();
        return config;
    }

    private Values loaded(String text) throws IOException {
        Files.writeString(file(), text);
        Values config = new Values(PATH);
        config.init(plugin);
        return config;
    }

    /** What one save logs about the file. */
    private List<String> save(AbstractConfigEntity config) throws Exception {
        try (ConfigWarningCapture log = ConfigWarningCapture.install()) {
            config.save();
            return log.messagesContaining(PATH);
        }
    }

    private void assertNamed(List<String> lines, String... parts) {
        assertThat(lines).singleElement().asString().contains(file().toString(), "were not written").contains(parts);
    }

    @Test void aChangeAfterAFailedFirstLoadIsNamed() throws Exception {
        Values config = loaded(BROKEN);
        config.name = "private-value";

        List<String> lines = save(config);

        assertNamed(lines, "ULTI-5012", "'name'", UNREAD, "nothing is saved");
        assertThat(lines.getFirst()).doesNotContain("private-value", "'limit'");
        assertThat(file()).hasContent(BROKEN);
        assertThat(config.name).isEqualTo("private-value");
    }

    @Test void aChangeAfterAFailedReloadIsNamed() throws Exception {
        Values config = loaded("limit: 5\nname: mine\nhomes: {}\n");
        Files.writeString(file(), BROKEN);
        assertThatThrownBy(config::reload).hasMessageContaining(PATH);
        config.limit = 6;
        config.homes.put("spawn", "world");

        assertNamed(save(config), "'limit'", "'homes.spawn'", UNREAD);
        assertThat(file()).hasContent(BROKEN);
    }

    @Test void theSameChangeIsNamedOnceAndANewOneAgain() throws Exception {
        Values config = loaded(BROKEN);
        config.limit = 11;
        assertThat(save(config)).hasSize(1);
        assertThat(save(config)).isEmpty();

        config.limit = 12;
        assertNamed(save(config), "'limit'");
        config.name = "other";
        assertNamed(save(config), "'limit'", "'name'");
        assertThat(save(config)).isEmpty();
    }

    @Test void aChangeInsideTheSameMapIsNew() throws Exception {
        Values config = loaded(BROKEN);
        config.homes.put("spawn", "world");
        assertNamed(save(config), "'homes.spawn'");
        config.homes.put("spawn", "nether");
        assertNamed(save(config), "'homes.spawn'");
        config.homes.put("base", "world");
        assertNamed(save(config), "'homes.base'");
        assertThat(save(config)).isEmpty();
    }

    @Test void aSaveWithoutChangesLogsNothing() throws Exception {
        Values config = loaded(BROKEN);
        assertThat(save(config)).isEmpty();

        config.limit = 11;
        assertThat(save(config)).hasSize(1);
        config.limit = 10;
        assertThat(save(config)).as("nothing is unsaved").isEmpty();
        config.limit = 11;
        assertThat(save(config)).as("the change was made again").hasSize(1);
    }

    @Test void aSuccessfulReloadStartsAnew() throws Exception {
        Values config = loaded(BROKEN);
        config.limit = 11;
        assertThat(save(config)).hasSize(1);

        Files.writeString(file(), "limit: 5\nname: mine\nhomes: {}\n");
        config.reload();
        config.limit = 11;
        assertThat(save(config)).isEmpty();
        assertThat(file()).content().contains("limit: 11");

        Files.writeString(file(), BROKEN);
        assertThatThrownBy(config::reload).hasMessageContaining(PATH);
        config.limit = 12;
        assertThat(save(config)).hasSize(1);
    }

    @Test void aFileThatCouldNotBeWrittenAtStartupIsNamedWithThatReason() throws Exception {
        Values config = withFailedStartupWrite("limit: 5\n");
        assertThat(save(config)).as("the defaults are not a change").isEmpty();
        config.limit = 6;

        assertNamed(save(config), "'limit'", "could not be written when it was last loaded");
        assertThat(save(config)).isEmpty();
        assertThat(file()).hasContent("limit: 5");
    }

    /** A duration below zero cannot be written, so it cannot be compared either. */
    @Test void aSettingThatCannotBeComparedIsNamedOnce() throws Exception {
        Files.writeString(file(), BROKEN);
        Timed config = new Timed(PATH);
        config.init(plugin);
        config.cooldown = Duration.ofSeconds(-7);

        List<String> lines = save(config);
        assertNamed(lines, "ULTI-5012", "'cooldown' (cannot be compared)", UNREAD);
        assertThat(lines.getFirst().replace(file().toString(), "")).as("without the random path").doesNotContain("'limit'", "-7", "PT");
        assertThat(save(config)).isEmpty();
        config.limit = 11;
        assertNamed(save(config), "'cooldown' (cannot be compared)", "'limit'");
        assertThat(save(config)).isEmpty();

        config.cooldown = Duration.ofSeconds(5);
        config.limit = 10;
        assertThat(save(config)).as("nothing is unsaved").isEmpty();
        config.cooldown = Duration.ofSeconds(-7);
        assertThat(save(config)).hasSize(1);
    }

    @Test void aWrittenSaveStartsAnew() throws Exception {
        String anchors = "base: &b {x: 1}\ncopy: *b\n";
        Values config = loaded("limit: 5\nname: mine\nhomes: {}\n" + anchors);
        config.limit = 6;
        assertThat(save(config)).isNotEmpty();
        Files.writeString(file(), "limit: 5\nname: mine\nhomes: {}\n");
        config.limit = 7;
        assertThat(save(config)).isEmpty();
        assertThat(file()).content().contains("limit: 7");

        Files.writeString(file(), "limit: 7\nname: mine\nhomes: {}\n" + anchors);
        config.limit = 6;
        assertNamed(save(config), "'limit'", "anchors");
    }

    /** The 7.18 notes tell server owners what becomes of a change that was not saved. */
    @Test void aReloadAfterAFailedFirstLoadTakesTheValuesOfTheFile() throws Exception {
        Values config = loaded(BROKEN);
        config.limit = 6;
        config.name = "changed";
        Files.writeString(file(), "limit: 5\n");
        config.reload();
        assertThat(config.limit).isEqualTo(5);
        assertThat(config.name).as("the file does not hold it").isEqualTo("changed");
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aReloadKeepsALaterChangeUnlessTheFileChangedThatSetting(boolean startupWrite) throws Exception {
        String text = "limit: 5\nname: mine\n" + (startupWrite ? "" : "homes: {}\n");
        Values config = startupWrite ? withFailedStartupWrite(text) : loaded(text);
        if (!startupWrite) {
            Files.writeString(file(), BROKEN);
            assertThatThrownBy(config::reload).hasMessageContaining(PATH);
        }
        config.limit = 6;
        config.name = "changed";
        Files.writeString(file(), text.replace("mine", "edited"));
        config.reload();
        assertThat(config.limit).isEqualTo(6);
        assertThat(config.name).isEqualTo("edited");
        assertThat(save(config)).isEmpty();
        assertThat(file()).hasContent(text.replace("mine", "edited").replace("limit: 5", "limit: 6"));
    }

    @Test void aKeptChangeOfASettingThatTheFileLacksIsStillNotWritten() throws Exception {
        Values config = withFailedStartupWrite("limit: 5\n");
        config.name = "changed";
        config.reload();
        assertThat(config.name).isEqualTo("changed");
        assertNamed(save(config), "ULTI-5021", "'name'");
        assertThat(file()).hasContent("limit: 5");
    }

    /** The write gate names such a file once per server run, usually at startup, long before the change. */
    @ParameterizedTest
    @ValueSource(strings = {"limit: 5\n", "limit: 5\nname: mine\nhomes: {}\n"})
    void aFileWithAnchorsIsNamedForEachNewChange(String settings) throws Exception {
        String text = settings + "base: &b {x: 1}\ncopy: *b\n";
        Values first = loaded(text);
        first.limit = 4;
        save(first);

        Values config = loaded(text);
        config.limit = 6;
        assertNamed(save(config), "ULTI-5021", "'limit'", "anchors");
        assertThat(save(config)).isEmpty();
        config.limit = 7;
        assertNamed(save(config), "'limit'", "anchors");
        config.limit = 5;
        assertThat(save(config)).as("nothing is unsaved").isEmpty();
        config.limit = 7;
        assertNamed(save(config), "'limit'", "anchors");
        assertThat(file()).hasContent(text);
    }
}
