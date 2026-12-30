package com.ultikits.ultitools.ui.dialog.panel;

import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class PanelSettingsTest {
    @Test void modeIgnoresUnusedUrlsAndRejectsUnknownNames() throws Exception {
        for (String value : java.util.List.of("off", "\"off\"", "merged", "custom", "github", "oops", "on")) {
            var config = new YamlConfiguration();
            config.loadFromString("dialog-panel:\n  mode: " + value + "\n  url: bad url");
            var warnings = new java.util.ArrayList<String>();
            var settings = PanelSettings.read(config, "7.15.0", warnings::add);
            assertThat(settings.url()).isNull();
            assertThat(settings.mode()).isEqualTo(value.equals("merged") ? "merged" : "off");
            if (value.contains("off") || value.equals("merged")) assertThat(warnings).isEmpty();
            else assertThat(warnings).singleElement().asString().contains("dialog-panel.mode");
        }
    }

    @Test void quotedAnimationFlagsWarnAndUseTheDefault() throws Exception {
        for (var flag : java.util.List.of("false", "off")) {
            var config = new YamlConfiguration();
            config.loadFromString("dialog-panel:\n  animations: \"" + flag + "\"");
            var messages = new java.util.ArrayList<String>();
            assertThat(PanelSettings.read(config, "7.15.0", messages::add).animations()).isTrue();
            assertThat(messages).singleElement().asString().contains("dialog-panel.animations");
        }
    }
    @Test
    void freshInstallUsesSelfHosting() throws Exception {
        YamlConfiguration defaults = new YamlConfiguration();
        String example = Files.readString(Path.of("src/main/resources/config.yml"));
        defaults.loadFromString(example);
        PanelTheme.read(java.util.Map.of(), ignored -> { }).colors().forEach((key, color) ->
                assertThat(example).contains(String.format(java.util.Locale.ROOT, "# %s #%06X ", key, color.value())));
        assertThat(defaults.getBoolean("dialog-panel.self-host")).isTrue();
        assertThat(defaults.getString("dialog-panel.mode")).isEqualTo("auto");
        assertThat(defaults.getString("dialog-panel.controls")).isEqualTo("auto");
        assertThat(defaults.getString("dialog-panel.controls-url")).isEmpty();
        assertThat(defaults.saveToString()).doesNotContain("/releases/download/v");
        assertThat(defaults.getString("dialog-panel.url")).isEmpty();
        assertThat(defaults.isConfigurationSection("dialog-panel.colors")).isTrue();
    }

    @Test
    void missingSettingsDoNotRewriteTheOperatorFileOrFollowTheFrameworkVersion() {
        var config = new YamlConfiguration();
        config.set("other", 4);
        String before = config.saveToString();
        var messages = new java.util.ArrayList<String>();
        String release = PanelSettings.read(config, "7.15.0", messages::add).url();
        assertThat(PanelSettings.read(config, "7.15.1", messages::add).url()).isEqualTo(release);
        assertThat(PanelSettings.read(config, "7.15.0-SNAPSHOT", messages::add).url()).isNull();
        assertThat(messages).hasSize(1);
        assertThat(config.saveToString()).isEqualTo(before);
    }

    @Test
    void unknownColorNamesAreReportedWithoutChangingDefaults() {
        var config = new YamlConfiguration();
        config.set("dialog-panel.colors.pannel", "#203040");
        config.set("dialog-panel.colors.Panel", "#203040");
        var messages = new java.util.ArrayList<String>();
        var settings = PanelSettings.read(config, "7.15.0", messages::add);
        assertThat(settings.theme().colors().get("panel").value()).isEqualTo(0x10141c);
        assertThat(messages).hasSize(2).anyMatch(m -> m.contains("pannel")).anyMatch(m -> m.contains("Panel"));
    }

    @Test
    void invalidOverridesAreLocalAndTheAddressStaysOutOfWarnings() {
        var config = new YamlConfiguration();
        var messages = new java.util.ArrayList<String>();
        config.set("dialog-panel.mode", "auto");
        config.set("dialog-panel.url", "https://example.org/panel.zip");
        config.set("dialog-panel.colors.primary", "#225533");
        config.set("dialog-panel.colors.secondary", 44);
        var settings = PanelSettings.read(config, "7.15.0-SNAPSHOT", messages::add);
        assertThat(settings.url()).isEqualTo("https://example.org/panel.zip");
        assertThat(settings.theme().colors().get("primary").value()).isEqualTo(0x225533);
        assertThat(settings.theme().colors().get("secondary").value()).isEqualTo(0xa8b4c6);
        assertThat(messages).anyMatch(m -> m.contains("secondary"));
        for (String bad : java.util.List.of("file:///test", "https://invalid path", "https://private@example.org/")) {
            config.set("dialog-panel.url", bad);
            assertThat(PanelSettings.read(config, "7.15.0", messages::add).url()).isNull();
        }
        assertThat(messages).noneMatch(m -> m.contains("private"));
        config.set("dialog-panel.mode", "oops");
        assertThat(PanelSettings.read(config, "7.15.0", messages::add).mode()).isEqualTo("off");
    }
}
