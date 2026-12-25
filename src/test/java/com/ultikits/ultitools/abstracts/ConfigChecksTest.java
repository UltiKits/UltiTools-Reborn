package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.testfixtures.configchecks.ChannelSettings;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.OnViolation;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.annotations.config.Size;
import com.ultikits.ultitools.config.ConfigProblems;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.config.EntryPresence;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.manager.ConfigManager;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;

/** #1855: an author chooses per setting whether an invalid value refuses or falls back, and checks settings together. */
class ConfigChecksTest {
    private static final String KEPT = " in memory (the file is not changed)";

    @TempDir Path directory;
    private Path file;
    private UltiToolsPlugin plugin;
    private ConfigWarningCapture log;

    @BeforeEach
    void setUp() {
        file = directory.resolve("channels.yml");
        plugin = Mockito.mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn("Channels");
        when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
        log = ConfigWarningCapture.install();
    }

    @AfterEach
    void tearDown() {
        log.close();
    }

    private ChannelSettings load(String text) throws IOException {
        Files.writeString(file, text);
        var settings = new ChannelSettings();
        settings.init(plugin);
        return settings;
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    @Test
    void invalidValuesRunOnTheirDefaultsAndTheFileKeepsThem() throws IOException {
        ChannelSettings settings = load("volume: 300\nprefix: UPPER\nchannels: [a, b, c, d]\n");

        assertThat(settings.volume).isEqualTo(0.5);
        assertThat(settings.prefix).isEqualTo("chat");
        assertThat(settings.channels).containsExactly("global", "staff");
        assertThat(settings.loadWarnings()).containsExactly(
                "File 'channels.yml', key 'volume': value 300.0 is out of range [0.0, 1.0]; using the declared default 0.5" + KEPT,
                "File 'channels.yml', key 'prefix': value 'UPPER' does not match pattern '[a-z]+'; using the declared default chat" + KEPT,
                "File 'channels.yml', key 'channels': size 4 is out of bounds [1, 3]; using the declared default [global, staff]" + KEPT);
        assertThat(log.messages()).hasSize(3).allSatisfy(line -> assertThat(line).contains("ULTI-5004"));

        settings.save();
        assertThat(Files.readString(file)).startsWith("volume: 300\nprefix: UPPER\nchannels: [a, b, c, d]\n");
        settings.volume = 0.7;
        settings.save();
        assertThat(Files.readString(file)).as("a module's change never replaces the value it did not start from")
                .startsWith("volume: 300\n");
    }

    private static void assertRefused(org.assertj.core.api.ThrowableAssert.ThrowingCallable write, String key) {
        assertThatThrownBy(write).isInstanceOf(ConfigWriteRefusedException.class).hasMessageContaining("the value of '" + key
                + "' in the file is invalid and the declared default is in use; correct the file and reload it first");
    }

    @Test
    void anOperatorCommandCannotReplaceTheInvalidValueWithTheDefaultItStartedFrom() throws IOException {
        String text = "volume: 300\nchannels: [a, b, c, d]\ninterest: 0.2\n";
        ChannelSettings settings = load(text);
        settings.channels = List.of("global", "staff", "trade");
        settings.interest = 0.3;

        assertRefused(() -> settings.saveOperatorChange("channels"), "channels");
        assertRefused(() -> settings.saveOperatorChange("interest", "channels"), "channels");
        assertThat(Files.readString(file)).startsWith(text);
        settings.saveOperatorChange("interest");
        assertThat(Files.readString(file)).startsWith(text.replace("0.2", "0.3"));

        Files.writeString(file, "interest: 3\nchannels: [a, b]\n");
        assertThatThrownBy(settings::reload).isInstanceOf(ConfigurationException.class);
        assertRefused(() -> settings.saveOperatorChange("channels"), "channels");

        settings.channels = List.of("global", "staff");
        Files.writeString(file, "channels: [global]\n");
        settings.reload();
        settings.channels = List.of("global", "trade");
        settings.saveOperatorChange("channels");
        assertThat(Files.readString(file)).contains("trade").doesNotContain("staff");
    }

    @Test
    void aPanelEditToAValidValueEndsTheProtectionOfTheInvalidOne() throws IOException {
        ChannelSettings settings = load("volume: 300\n");
        settings.updateProperties(json("{\"volume\":0.8}"));
        assertThat(Files.readString(file)).startsWith("volume: 0.8\n");

        settings.volume = 0.9;
        settings.saveOperatorChange("volume");
        assertThat(Files.readString(file)).startsWith("volume: 0.9\n");
    }

    @Test
    void theRefusalOfASecretShapedSettingShowsNeitherValue() throws IOException {
        ChannelSettings settings = load("api-token: HUNTER2\n");
        assertThatThrownBy(() -> settings.saveOperatorChange("api-token")).isInstanceOf(ConfigWriteRefusedException.class)
                .hasMessageContaining("'api-token'").hasMessageNotContainingAny("HUNTER2", "unset");
    }

    @Test
    void anUnreadableValueIsProtectedOnlyWhereTheAuthorChoseTheDefault() throws IOException {
        ChannelSettings settings = load("volume: loud\ninterest: high\n");
        assertRefused(() -> settings.saveOperatorChange("volume"), "volume");
        settings.saveOperatorChange("interest");
        assertThat(Files.readString(file)).as("unchanged since 6.3.0 without onViolation").startsWith("volume: loud\ninterest: 0.1\n");
    }

    @Test
    void noEntryIsWrittenIntoAnInvalidMap() throws IOException {
        String text = "limits:\n  a: 1\n  b: 2\n  c: 3\nnote: old\n";
        Files.writeString(file, text);
        var limits = new Limits();
        limits.init(plugin);
        limits.limits.put("x", 2);
        limits.limits.put("y", 3);

        assertRefused(() -> limits.saveOperatorMapEntry("limits", "y"), "limits");
        assertRefused(() -> limits.saveOperatorMapEntry(EntryPresence.MUST_BE_ABSENT, "limits", "y"), "limits");
        limits.save();
        assertThat(log.messages()).last().asString().contains("'limits.x', 'limits.y' were not written");
        assertThatThrownBy(() -> limits.updateProperties(json("{\"limits.a\":5}")))
                .isInstanceOf(ConfigurationException.class).hasMessageContaining("correct the file and reload it first");
        assertThat(Files.readString(file)).isEqualTo(text);

        limits.updateProperties(json("{\"limits\":{\"a\":1}}"));
        limits.limits.put("b", 7);
        limits.saveOperatorMapEntry("limits", "b");
        assertThat(Files.readString(file)).isEqualTo("limits:\n  a: 1\n  b: 7\nnote: old\n");
    }

    @Test
    void aChangeThatIsWrittenBeforeItAppliesFollowsTheSameProtection() throws IOException {
        String text = "volume: 300\nchannels: [a, b, c, d]\n";
        ChannelSettings settings = load(text);

        assertRefused(() -> settings.changeAndSave("channels", List.of("global")), "channels");
        assertRefused(() -> settings.changeAndSave(Map.of("interest", 0.3, "volume", 0.7)), "volume");
        assertThat(Files.readString(file)).startsWith(text);
        assertThat(settings.channels).containsExactly("global", "staff");
        assertThat(settings.interest).isEqualTo(0.1);

        Files.writeString(file, "limits:\n  a: 1\n  b: 2\n  c: 3\n");
        var limits = new Limits();
        limits.init(plugin);
        byte[] before = Files.readAllBytes(file);
        assertRefused(() -> limits.putOperatorEntry("limits", "y", 3), "limits");
        assertRefused(() -> limits.removeOperatorEntry("limits", "a"), "limits");
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
        assertThat(limits.limits).isEqualTo(Map.of("x", 1));
    }

    @Test
    void aChangeThatIsWrittenBeforeItAppliesRunsTheClassesOwnCheck() throws IOException {
        ChannelSettings settings = load("channels: [global, staff]\ndefault-channel: global\n");
        String original = Files.readString(file);
        assertThatThrownBy(() -> settings.changeAndSave("default-channel", "trade"))
                .isInstanceOf(ConfigurationException.class).hasMessageContaining("default-channel 'trade' is not one of channels");
        assertThat(settings.defaultChannel).isEqualTo("global");
        assertThat(Files.readString(file)).isEqualTo(original);

        String edited = original.replace("[global, staff]", "[global]");
        Files.writeString(file, edited);
        assertThatThrownBy(() -> settings.changeAndSave("default-channel", "staff"))
                .isInstanceOf(ConfigWriteRefusedException.class).hasMessageContaining("reload it first");
        assertThat(Files.readString(file)).isEqualTo(edited);
        assertThat(log.messages()).isEmpty();

        settings.reload();
        settings.changeAndSave("quiet-channel", "staff");
        assertThat(log.messages()).singleElement().asString().contains("quiet-channel 'staff' is not one of channels");

        var unchecked = new Limits();
        Files.writeString(file, "note: old\n");
        unchecked.init(plugin);
        Files.writeString(file, "note: edited\nlimits: {}\n");
        unchecked.changeAndSave("note", "command");
        assertThat(Files.readString(file)).as("without a check the change is written as before").contains("note: command");
    }

    static class Limits extends AbstractConfigEntity {
        @ConfigEntry @Size(max = 2, onViolation = OnViolation.USE_DEFAULT)
        Map<String, Integer> limits = new LinkedHashMap<>(Map.of("x", 1));
        @ConfigEntry String note = "";

        Limits() { super("channels.yml"); }
    }

    @Test
    void theReportSaysWhichValueRunsAfterTheMerge() throws IOException {
        ChannelSettings settings = load("volume: 300\n");
        settings.volume = 0.7;
        settings.reload();
        assertThat(settings.volume).isEqualTo(0.7);
        assertThat(settings.loadWarnings()).containsExactly("File 'channels.yml', key 'volume': value 300.0 is out of range"
                + " [0.0, 1.0]; the running value keeps the changes made in memory since the last load or save (the file is not changed)");

        Files.writeString(file, "volume: 0.2\n");
        settings.reload();
        settings.volume = 0.7;
        Files.writeString(file, "volume: 300\n");
        settings.reload();
        assertThat(settings.volume).as("the file changed too, so the file wins and its default runs").isEqualTo(0.5);
        assertThat(settings.loadWarnings()).singleElement().asString().contains("using the declared default 0.5");
    }

    @Test
    void aPanelEditOfAFileChangedSinceTheLoadNeedsAReloadWhenTheClassChecksItsSettings() throws IOException {
        ChannelSettings settings = load("channels: [global, staff]\ndefault-channel: global\n");
        String edited = "channels: [global]\ndefault-channel: global\n";
        Files.writeString(file, edited);
        assertThatThrownBy(() -> settings.updateProperties(json("{\"default-channel\":\"staff\"}")))
                .isInstanceOf(ConfigurationException.class).hasMessageContainingAll("ULTI-5012", "reload it first");
        assertThat(Files.readString(file)).isEqualTo(edited);
        settings.reload();
        settings.updateProperties(json("{\"channels\":[\"global\",\"staff\"],\"default-channel\":\"staff\"}"));
        assertThat(settings.defaultChannel).isEqualTo("staff");

        Files.writeString(file, "note: old\n");
        var unchecked = new Limits();
        unchecked.init(plugin);
        Files.writeString(file, "note: edited\nlimits: {}\n");
        unchecked.updateProperties(json("{\"note\":\"panel\"}"));
        assertThat(Files.readString(file)).as("without a check the edit is written as before").contains("note: panel");
    }

    @Test
    void theDefaultPolicyStillRefusesLoadAndReload() throws IOException {
        assertThatThrownBy(() -> load("interest: 3\nvolume: 300\n")).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("(1): field 'interest' value 3.0 is out of range [0.0, 1.0]");

        ChannelSettings settings = load("interest: 0.2\nvolume: 0.3\n");
        Files.writeString(file, "interest: 3\nvolume: 300\n");
        assertThatThrownBy(settings::reload).isInstanceOf(ConfigurationException.class);
        assertThat(settings.interest).isEqualTo(0.2);
        assertThat(settings.volume).as("a refused reload keeps every running value").isEqualTo(0.3);
    }

    @Test
    void reloadFallsBackAndTheNextValidReloadTakesTheFileValue() throws IOException {
        ChannelSettings settings = load("volume: 0.3\n");
        Files.writeString(file, "volume: .nan\n");
        settings.reload();
        assertThat(settings.volume).isEqualTo(0.5);
        assertThat(settings.loadWarnings()).hasSize(1);

        Files.writeString(file, "volume: 0.9\n");
        settings.reload();
        assertThat(settings.volume).isEqualTo(0.9);
        assertThat(settings.loadWarnings()).isEmpty();
    }

    @Test
    void aSecretShapedSettingShowsNeitherValueNorDefault() throws IOException {
        ChannelSettings settings = load("api-token: HUNTER2\n");

        assertThat(settings.apiToken).isEqualTo("unset");
        assertThat(settings.loadWarnings()).singleElement().asString().contains("value <redacted> does not match",
                "declared default <redacted>").doesNotContain("HUNTER2", "unset");
    }

    @Test
    void aPanelEditOfAnInvalidValueIsRefusedWhateverThePolicy() throws IOException {
        ChannelSettings settings = load("volume: 0.3\n");
        byte[] before = Files.readAllBytes(file);

        assertThatThrownBy(() -> settings.updateProperties(json("{\"volume\":300}")))
                .isInstanceOf(ConfigurationException.class).hasMessageContaining("out of range");
        assertThat(settings.volume).isEqualTo(0.3);
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
    }

    @Test
    void theCheckRefusesLoadReloadAndPanelEdit() throws IOException {
        String problem = "default-channel 'trade' is not one of channels";
        assertThatThrownBy(() -> load("default-channel: trade\n")).isInstanceOf(ConfigurationException.class)
                .hasMessageContainingAll("refused to load", "channels.yml", problem);

        ChannelSettings settings = load("default-channel: staff\n");
        Files.writeString(file, "default-channel: trade\n");
        assertThatThrownBy(settings::reload).isInstanceOf(ConfigurationException.class)
                .hasMessageContainingAll("did not reload", problem, "running values are kept");
        assertThat(settings.defaultChannel).isEqualTo("staff");

        Files.writeString(file, "default-channel: staff\n");
        settings.reload();
        byte[] before = Files.readAllBytes(file);
        assertThatThrownBy(() -> settings.updateProperties(json("{\"default-channel\":\"trade\"}")))
                .isInstanceOf(ConfigurationException.class).hasMessageContainingAll("edit was not applied", problem);
        assertThat(settings.defaultChannel).isEqualTo("staff");
        assertThat(Files.readAllBytes(file)).isEqualTo(before);
    }

    @Test
    void aCheckWarningIsLoggedOnceAndKeptForTheReport() throws IOException {
        ChannelSettings settings = load("quiet-channel: trade\n");
        String warning = "File 'channels.yml': quiet-channel 'trade' is not one of channels; no channel is quiet";
        assertThat(settings.loadWarnings()).containsExactly(warning);
        assertThat(log.messages()).singleElement().asString().contains(warning);
    }

    @Test
    void aPanelBatchLogsTheCheckWarningOnlyForTheAppliedEdit() throws IOException {
        Files.writeString(file, "quiet-channel: ''\n");
        var settings = new ChannelSettings();
        var configs = new ConfigManager();
        configs.register(plugin, settings);
        assertThat(log.messages()).isEmpty();

        settings.validateProposedProperties(json("{\"quiet-channel\":\"trade\"}"));
        assertThat(log.messages()).as("a discarded candidate warns nobody").isEmpty();
        configs.loadFromJson("{\"Channels\":{\"channels.yml\":{\"quiet-channel\":\"trade\"}}}");
        assertThat(settings.quietChannel).isEqualTo("trade");
        assertThat(log.messages()).singleElement().asString().contains("quiet-channel 'trade'");

        settings.updateProperties(json("{\"quiet-channel\":\"market\"}"));
        assertThat(log.messages()).hasSize(2);
    }

    @Test
    void aLongListOfProblemsIsCutInTheReportButNotInTheLog() throws IOException {
        Files.writeString(file, "numbers: [" + "x, ".repeat(12) + "1]\n");
        var numbers = new Numbers();
        numbers.init(plugin);

        assertThat(numbers.numbers).containsExactly(1);
        assertThat(numbers.loadWarnings()).hasSize(11).last()
                .isEqualTo("File 'channels.yml': 2 more problems, listed in the server log");
        assertThat(log.messages()).hasSize(12);
    }

    static class Numbers extends AbstractConfigEntity {
        @ConfigEntry List<Integer> numbers = List.of(7);

        Numbers() { super("channels.yml"); }
    }

    @Test
    void aDefaultThatCannotReplaceAnInvalidValueIsADeclarationError() throws IOException {
        Files.writeString(file, "low: 5\nabsent: abc\nshort: [a]\n");
        assertThatThrownBy(() -> new BadDefaults().init(plugin)).isInstanceOf(ConfigurationException.class)
                .hasMessageContainingAll("declares 3 constraints", "field 'low'", "value 0 is out of range [1.0, 9.0]",
                        "field 'absent'", "without a declared default", "field 'names'", "size 0 is out of bounds");
    }

    static class BadDefaults extends AbstractConfigEntity {
        @ConfigEntry @Range(min = 1, max = 9, onViolation = OnViolation.USE_DEFAULT) int low;
        @ConfigEntry @Pattern(regex = "[a-z]+", onViolation = OnViolation.USE_DEFAULT) String absent;
        @ConfigEntry(path = "short") @Size(min = 1, onViolation = OnViolation.USE_DEFAULT) List<String> names = List.of();

        BadDefaults() { super("channels.yml"); }
    }

    @Test
    void aRefusingConstraintOnTheSameFieldWins() throws IOException {
        Files.writeString(file, "code: ABCDEF\n");
        assertThatThrownBy(() -> new Mixed().init(plugin)).isInstanceOf(ConfigurationException.class);

        Files.writeString(file, "code: ABC\n");
        var mixed = new Mixed();
        mixed.init(plugin);
        assertThat(mixed.code).isEqualTo("abc");
    }

    static class Mixed extends AbstractConfigEntity {
        @ConfigEntry @Size(max = 4) @Pattern(regex = "[a-z]+", onViolation = OnViolation.USE_DEFAULT) String code = "abc";

        Mixed() { super("channels.yml"); }
    }

    @Test
    void blankReasonsAreStillRecorded() {
        var problems = new ConfigProblems();
        problems.refuse(null);
        problems.warn(" ");
        assertThat(problems.getRefusals()).containsExactly("(no reason given)");
        assertThat(problems.getWarnings()).containsExactly("(no reason given)");
    }
}
