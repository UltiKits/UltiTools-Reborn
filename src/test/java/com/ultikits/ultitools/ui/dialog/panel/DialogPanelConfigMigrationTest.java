package com.ultikits.ultitools.ui.dialog.panel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.config.document.OperatorFileWriter;
import com.ultikits.ultitools.utils.TestLogCapture;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** An upgraded server's {@code config.yml} gains the shipped {@code dialog-panel} keys, insert only (#2392). */
class DialogPanelConfigMigrationTest {
    @TempDir Path directory;
    private final List<String> log = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private Path file;

    @BeforeEach void captureLog() {
        file = directory.resolve("config.yml");
        logger.setUseParentHandlers(false);
        logger.addHandler(record(log));
    }

    private static Handler record(List<String> lines) {
        return new Handler() {
            @Override public void publish(LogRecord line) { lines.add(line.getMessage()); }

            @Override public void flush() { /* Lines are kept in memory. */ }

            @Override public void close() { /* No resource is held. */ }
        };
    }

    @Test void aServerFromBeforeTheSectionGainsEveryShippedKeyWithItsComments() throws Exception {
        String before = resource("/framework-config/config-7.14.1.yml");
        assertThat(before).doesNotContain("dialog-panel");
        Files.writeString(file, before);

        assertThat(migrate()).isTrue();

        String after = Files.readString(file);
        assertThat(after).startsWith(before);
        String current = resource("/config.yml");
        YamlConfiguration shipped = yaml(current);
        shipped.set("item-names", null); // Added by a step of its own.
        YamlConfiguration server = yaml(after);
        assertThat(server.getKeys(true)).containsExactlyElementsOf(shipped.getKeys(true));
        for (String key : shipped.getKeys(true)) {
            if (key.startsWith("dialog-panel.") && !shipped.isConfigurationSection(key)) assertThat(server.get(key)).as(key).isEqualTo(shipped.get(key));
        }
        // Every comment line of the shipped section, in order.
        List<String> comments = current.substring(current.indexOf("# Offer the panel pack")).lines()
                .filter(line -> line.contains("# ")).map(line -> line.substring(line.indexOf("# "))).toList();
        assertThat(after.substring(before.length()).lines().map(String::strip).toList()).containsSubsequence(comments);
        assertThat(log).isEmpty();
    }

    /** The start-up step itself. Both writes happen and the server's settings are read again. */
    @Test void startUpShowsTheSectionOnAnUpgradedServer() throws Exception {
        Files.writeString(file, resource("/framework-config/config-7.14.1.yml"));
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(logger);

        open(UltiTools.class.getDeclaredMethod("migrateCapabilitiesConfig")).invoke(plugin);

        assertThat(yaml(Files.readString(file)).isSet("dialog-panel.self-host")).isTrue();
        assertThat(yaml(Files.readString(file)).getBoolean("item-names.enabled")).isTrue();
        assertThat(Files.readString(file)).contains("# Set false to always show English and download nothing.");
        verify(plugin).reloadConfig();
    }

    /** One section that cannot be completed does not keep the panel switches out. */
    @Test void aValueInPlaceOfTheSectionDoesNotStopThePanelSwitches() throws Exception {
        Files.writeString(file, "language: zh\ndialog-panel: off\n");
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getLogger()).thenReturn(logger);

        open(UltiTools.class.getDeclaredMethod("migrateCapabilitiesConfig")).invoke(plugin);

        assertThat(Files.readString(file)).contains("dialog-panel: off\n", "    monitoring: true\n", "item-names:\n");
        assertThat(log).isEmpty();
    }

    @Test void theSecondStartLeavesTheFileAlone() throws Exception {
        Files.writeString(file, resource("/framework-config/config-7.14.1.yml"));
        assertThat(migrate()).isTrue();
        byte[] first = Files.readAllBytes(file);

        assertThat(migrate()).isFalse();

        assertThat(Files.readAllBytes(file)).isEqualTo(first);
        assertThat(log).isEmpty();
    }

    @Test void aNewServerNeedsNothing() throws Exception { assertUntouched(resource("/config.yml")); }

    @ParameterizedTest
    @ValueSource(strings = {
        "language: zh\n",
        "language: zh\ndialog-panel:\n  mode: \"off\" # ours\n",
        "dialog-panel:\n  self-host: off\n  controls: on\n  colors: {panel: \"#203040\"}\nlanguage: zh\n",
        "dialog-panel:\n  animations: false\n  images:\n    merged: [\"plugin:Harbor\"]\n",
        "dialog-panel:\n  mode:\n  colors:\n  url: bad url\nlanguage: zh\n",
        "dialog-panel:\n  images: []\nlanguage: zh\n"})
    void writtenLinesAndPanelBehaviourStayAsTheyWere(String text) throws Exception {
        Files.writeString(file, text);
        String before = behaviour(text);

        assertThat(migrate()).isTrue();

        String after = Files.readString(file);
        assertThat(after.lines().toList()).containsSubsequence(text.lines().toList());
        assertThat(after).contains("controls-url:");
        assertThat(behaviour(after)).isEqualTo(before);
        assertThat(migrate()).isFalse();
        assertThat(log).isEmpty();
    }

    @Test void aKeyWrittenWithoutAValueIsNotFilled() throws Exception {
        Files.writeString(file, "dialog-panel:\n  mode:\n  colors:\n");

        assertThat(migrate()).isTrue();

        assertThat(Files.readString(file)).startsWith("dialog-panel:\n  mode:\n  colors:\n").doesNotContain("mode: auto");
    }

    @ParameterizedTest
    @ValueSource(strings = {"dialog-panel: off\n", "dialog-panel: ~\n", "dialog-panel:\n", "dialog-panel: []\n"})
    void aValueInPlaceOfTheSectionStays(String text) throws Exception {
        assertUntouched("language: zh\n" + text);
        assertThat(log).isEmpty();
    }

    @Test void flatDottedKeysKeepTheirMeaning() throws Exception {
        assertUntouched("dialog-panel.mode: \"off\"\ndialog-panel.url: private-link\n");
        assertThat(log).singleElement().asString().contains(file.toString(), "dialog-panel.mode", "unchanged")
                .doesNotContain("private-link", "capability");
    }

    @Test void aFileWithOnlyCommentsStays() throws Exception {
        assertUntouched("# nothing set\n");
        assertThat(log).isEmpty();
    }

    /** The capability migration runs first and reports such a file. */
    @Test void anUnreadableFileStaysWithoutASecondReport() throws Exception {
        assertUntouched("password: [private\n");
        assertThat(log).isEmpty();
    }

    @Test void aFileTheWriteGateRefusesStays() throws Exception {
        List<String> refusals = new ArrayList<>();
        try (var gate = new TestLogCapture()) {
            gate.attach(OperatorFileWriter.class, record(refusals));
            assertUntouched("base: &b {x: 1}\ncopy: *b\n");
            assertThat(refusals).singleElement().asString().contains("anchors", "dialog-panel.mode");
        }
    }

    private void assertUntouched(String text) throws Exception {
        Files.writeString(file, text);
        assertThat(migrate()).isFalse();
        assertThat(Files.readString(file)).isEqualTo(text);
    }

    private boolean migrate() throws Exception {
        return (boolean) open(UltiTools.class.getDeclaredMethod("migrateShippedSection", File.class, Logger.class,
                String.class)).invoke(null, file.toFile(), logger, "dialog-panel");
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Private start-up steps. They need no server.
    private static Method open(Method step) {
        step.setAccessible(true);
        return step;
    }

    /** What the panel does with these settings on top of the shipped defaults, warnings included. */
    private String behaviour(String text) throws Exception {
        YamlConfiguration config = yaml(text);
        config.setDefaults(yaml(resource("/config.yml")));
        List<String> warnings = new ArrayList<>();
        PanelSettings settings = PanelSettings.read(config, "7.17.0", warnings::add);
        return settings.mode() + settings.url() + settings.animations() + settings.theme().colors()
                + PanelSettings.selfHost(config, warnings::add)
                + PanelSettings.Pack.read(config, "7.17.0", true, warnings::add, false)
                + config.get("dialog-panel.images.disabled") + config.get("dialog-panel.images.merged") + warnings;
    }

    private static YamlConfiguration yaml(String text) throws Exception {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(text);
        return config;
    }

    private static String resource(String name) throws Exception {
        try (InputStream in = UltiTools.class.getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
