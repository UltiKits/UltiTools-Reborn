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

    @BeforeEach void setUp() {
        plugin = Mockito.mock(UltiToolsPlugin.class);
        lenient().when(plugin.getPluginName()).thenReturn("ReportModule");
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
        stubModuleTexts(plugin);
    }

    private Path file() { return directory.resolve(PATH); }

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
        Files.writeString(file(), "limit: 5\n");
        Values config = new Values(PATH);
        try (var writer = Mockito.mockStatic(AtomicConfigWriter.class, CALLS_REAL_METHODS)) {
            writer.when(() -> AtomicConfigWriter.stage(Mockito.any(Path.class), Mockito.anyString()))
                    .thenThrow(new IOException("disk full"));
            assertThatThrownBy(() -> config.init(plugin)).isInstanceOf(IOException.class);
        }
        assertThat(config.isProtectedByFailedInitializationWrite()).isTrue();
        assertThat(save(config)).as("the defaults are not a change").isEmpty();
        config.limit = 6;

        assertNamed(save(config), "'limit'", "could not be written when it was last loaded");
        assertThat(save(config)).isEmpty();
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
