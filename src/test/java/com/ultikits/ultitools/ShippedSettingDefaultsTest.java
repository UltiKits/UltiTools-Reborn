package com.ultikits.ultitools;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.manager.FileOperationManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.services.impl.DefaultEmailService;
import com.ultikits.ultitools.text.internal.ConfiguredLocaleResolver;
import com.ultikits.ultitools.utils.TestHelper;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

/**
 * A setting missing from {@code config.yml} is inserted with its shipped value at the next start (#2405). So the shipped
 * value must be what the code uses without the setting. Bukkit answers {@code getString(path)} with the shipped value,
 * but {@code getString(path, fallback)} with the fallback. A new setting whose two values differ, or whose reading this
 * test does not find, fails here.
 */
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ShippedSettingDefaultsTest {
    private static final Path SOURCES = Path.of("src/main/java/com/ultikits/ultitools");

    /** A reading that names the setting and, if there is a fallback, gives it as a literal. */
    private static final Pattern READING = Pattern.compile(
            "\\bget(?:String|Int|Long|Double|Boolean|StringList)?\\(\\s*\"([a-z][\\w.-]+)\"\\s*"
                    + "(?:,\\s*(\"[^\"]*\"|-?[\\d.]+|true|false|null)\\s*)?\\)");

    /** Values that differ, but have the same effect. Each has a test below. */
    private static final Set<String> SAME_EFFECT = Set.of("language", "fallback-language", "email.smtp.host");

    /** {@code DialogPanelConfigMigrationTest} compares what the dialogs do with and without these. */
    private static final Set<String> DIALOG_PANEL = Set.of("dialog-panel.mode", "dialog-panel.url",
            "dialog-panel.controls", "dialog-panel.controls-url", "dialog-panel.animations",
            "dialog-panel.images.disabled", "dialog-panel.images.merged");

    @TempDir Path directory;

    @Test void everyShippedValueIsWhatTheCodeUsesWithoutTheSetting() throws Exception {
        Map<String, Object> shipped = shipped();
        Map<String, Set<String>> used = new HashMap<>();
        readInSources(shipped, used);
        readAtRunTime(used);

        assertThat(used.keySet()).as("the scan and the run really find readings")
                .contains("datasource.type", "email.debug", "ultipanel.capabilities.logs");
        shipped.forEach((key, value) -> {
            if (DIALOG_PANEL.contains(key) || SAME_EFFECT.contains(key)) { return; }
            assertThat(used).as("no reading of this setting was found, so compare it in this test").containsKey(key);
            assertThat(used.get(key)).as(key).containsOnly(String.valueOf(value));
        });
    }

    @Test void aMissingLanguageIsAutomatic() {
        YamlConfiguration without = new YamlConfiguration();
        YamlConfiguration with = new YamlConfiguration();
        with.set("language", "auto");
        with.set("fallback-language", "auto");
        for (String language : new String[] {null, "zh", "en", "zh-myserver"}) {
            if (language != null) {
                without.set("language", language);
                with.set("language", language);
            }
            var before = ConfiguredLocaleResolver.forConfig(() -> without, Logger.getAnonymousLogger());
            var after = ConfiguredLocaleResolver.forConfig(() -> with, Logger.getAnonymousLogger());
            assertThat(after.forced()).as(language).isEqualTo(before.forced());
            assertThat(after.fallback()).as(language).isEqualTo(before.fallback());
        }
    }

    @Test void aMissingMailServerKeepsMailOff() {
        YamlConfiguration config = new YamlConfiguration();
        config.set("email.enable", true);
        config.set("email.smtp.username", "me@example.invalid");
        config.set("email.smtp.password", "x");
        TestHelper.mockUltiToolsInstance(plugin -> org.mockito.Mockito.when(plugin.getConfig()).thenReturn(config));
        assertThat(new DefaultEmailService().isEnabled()).isFalse();
        config.set("email.smtp.host", "smtp.example.com");
        assertThat(new DefaultEmailService().isEnabled()).isFalse();
        config.set("email.smtp.host", "mail.example.invalid");
        assertThat(new DefaultEmailService().isEnabled()).isTrue();
    }

    private static void readInSources(Map<String, Object> shipped, Map<String, Set<String>> used) throws IOException {
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                Matcher reading = READING.matcher(Files.readString(file));
                while (reading.find()) {
                    String key = reading.group(1);
                    if (!shipped.containsKey(key)) { continue; }
                    String fallback = reading.group(2);
                    // Without a fallback Bukkit gives the shipped value.
                    add(used, key, fallback == null ? shipped.get(key) : new Yaml().load(fallback));
                }
            }
        }
    }

    /** The readings through constants. The configuration is empty and notes the fallback of each. */
    private void readAtRunTime(Map<String, Set<String>> used) throws Exception {
        YamlConfiguration config = new YamlConfiguration() {
            @Override public Object get(String path, Object fallback) {
                if (fallback != null) { add(used, path, fallback); }
                return super.get(path, fallback);
            }
        };
        TestHelper.mockUltiToolsInstance(plugin -> org.mockito.Mockito.when(plugin.getConfig()).thenReturn(config));
        for (Capability capability : Capability.values()) { capability.isEnabled(); }
        new ErrorReportCollector().loadConfiguration();
        RemoteActionLog actions = new RemoteActionLog();
        actions.init(directory.toFile());
        actions.shutdown();

        // These ask whether the setting exists, so what they use is compared.
        var blocked = (Set<?>) field(CommandExecutionManager.class, "blockedCommands", new CommandExecutionManager());
        List<?> blocklist = (List<?>) shipped().get("ultipanel.commands.blocklist");
        add(used, "ultipanel.commands.blocklist", blocked.equals(new HashSet<>(blocklist)) ? blocklist : blocked);
        add(used, "ultipanel.files.editable-roots",
                new FileOperationManager().getEditableRoots().stream().map(java.io.File::getName).toList());
        Class<?> page = Class.forName("com.ultikits.ultitools.manager.PlayerSettingsCommand");
        ((Map<?, ?>) field(page, "DEFAULTS", null)).forEach((key, value) -> add(used, key.toString(), value));
        assertThat(field(page, "FIXED", null)).isEqualTo("player-settings.fixed");
        add(used, "player-settings.fixed", null); // Read without a fallback.
    }

    private static void add(Map<String, Set<String>> used, String key, Object value) {
        used.computeIfAbsent(key, unused -> new HashSet<>()).add(String.valueOf(value));
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // The values in use have no other access.
    private static Object field(Class<?> type, String name, Object from) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(from);
    }

    /** The shipped settings by dotted path. An empty section or list is a value. */
    private static Map<String, Object> shipped() throws Exception {
        try (InputStream in = UltiTools.class.getResourceAsStream("/config.yml")) {
            Map<String, Object> settings = new LinkedHashMap<>();
            collect("", ConfigDocument.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)).toPlain(), settings);
            return settings;
        }
    }

    private static void collect(String parent, Map<?, ?> section, Map<String, Object> settings) {
        section.forEach((key, value) -> {
            if (value instanceof Map<?, ?> nested && !nested.isEmpty()) { collect(parent + key + ".", nested, settings); }
            else { settings.put(parent + key, value); }
        });
    }
}
