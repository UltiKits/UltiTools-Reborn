package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.NotEmpty;
import com.ultikits.ultitools.annotations.config.Size;
import com.ultikits.ultitools.config.ConfigWriteRefusedException;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.ConfigText;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;

/** A {@link ConfigText} setting is ordinary text in the file, as a {@code String} setting is. */
class ConfigTextSettingTest {
    private static final String REST = "lines: []\nrooms: {}\nreply:\n  text: hi\nvolume: 5\n";
    @TempDir Path directory;
    private Path file;
    private UltiToolsPlugin plugin;
    private ConfigWarningCapture log;

    @BeforeEach void setUp() {
        log = ConfigWarningCapture.install();
        file = directory.resolve("texts.yml");
        plugin = Mockito.mock(UltiToolsPlugin.class);
        when(plugin.getPluginName()).thenReturn("Homes");
        when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
    }

    @AfterEach void tearDown() { log.close(); }

    @Test void theDefaultsAreWrittenAsTheirTextAndReadBack() throws IOException {
        Texts first = new Texts();
        first.lines = List.of(ConfigText.of("&aone"), ConfigText.of(""));
        first.rooms = new LinkedHashMap<>(Map.of("vip", ConfigText.of("<red>{name}")));
        first.init(plugin);

        assertThat(Files.readString(file)).isEqualTo("""
                join: '&aWelcome {player}!'
                lines:
                - '&aone'
                - ''
                rooms:
                  vip: <red>{name}
                reply:
                  text: hi
                volume: 5
                """);
        Texts again = new Texts();
        again.init(plugin);
        assertThat(again.join).isEqualTo(first.join);
        assertThat(again.lines).isEqualTo(first.lines);
        assertThat(again.rooms).isEqualTo(first.rooms);
        assertThat(again.reply).isEqualTo(first.reply);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '=', quoteCharacter = '\0', value = { // % is a line break
        "'&aHi {player}' = &aHi {player}",
        "123 = 123",
        "1.50 = 1.5",
        "true = true",
        "<red>a & b = <red>a & b",
        "\"a\\nb\" = a%b",
        "|%  one%  two = one%two%"})
    void theFilesTextIsReadAndKeptByteForByteWhenAnotherSettingIsSaved(String written, String expected) throws IOException {
        String text = "# mine\r\njoin: " + lines(written).replace("\n", "\r\n") + "\r\n" + REST.replace("\n", "\r\n");
        Texts settings = load(text);
        assertThat(settings.join.raw()).isEqualTo(lines(expected));

        settings.volume = 6;
        settings.save();
        assertThat(Files.readString(file)).isEqualTo(text.replace("volume: 5", "volume: 6"));
        settings.reload();
        settings.save();
        assertThat(Files.readString(file)).isEqualTo(text.replace("volume: 5", "volume: 6"));
        if ("1.50".equals(written)) {
            assertThat(log.messages()).singleElement().asString().contains("key 'join'", "1.50 is not in quotes", "reads it as 1.5");
        } else {
            assertThat(log.messages()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ~", " null"})
    void aKeyWithoutAValueIsAnEmptyTextAndCanBeChanged(String none) throws IOException {
        String text = "join:" + none + "\nlines:\n  -" + none + "\n  - b\nrooms:\n  vip:" + none + "\nreply:\n  text:" + none
                + "\n  other:" + none + "\nvolume: 5\n";
        Texts settings = load(text);
        ConfigText empty = ConfigText.of("");
        assertThat(settings.join).isEqualTo(empty);
        assertThat(settings.lines).containsExactly(empty, ConfigText.of("b"));
        assertThat(settings.rooms).isEqualTo(Map.of("vip", empty));
        assertThat(settings.reply).isEqualTo(new Reply(empty, empty));

        settings.volume = 6;
        settings.save();
        assertThat(Files.readString(file)).isEqualTo(text.replace("volume: 5", "volume: 6"));
        settings.join = ConfigText.of("now");
        settings.lines = List.of(empty, ConfigText.of("c"));
        settings.rooms.put("vip", ConfigText.of("in"));
        settings.reply = new Reply(ConfigText.of("yes"), empty);
        settings.save();
        assertThat(log.messages()).isEmpty();
        Texts again = new Texts();
        again.init(plugin);
        assertThat(again.join).isEqualTo(ConfigText.of("now"));
        assertThat(again.lines).isEqualTo(settings.lines);
        assertThat(again.rooms).isEqualTo(settings.rooms);
        assertThat(again.reply).isEqualTo(settings.reply);
    }

    @Test void aComponentThatMayBeNullIsNullOnlyWithoutItsKey() throws IOException {
        Texts settings = load("join: a\nlines: []\nrooms: {}\nreply:\n  text: hi\n  other:\nvolume: 5\n");
        assertThat(settings.reply.other).isEqualTo(ConfigText.of(""));

        settings.reply = new Reply(ConfigText.of("hi"), null);
        settings.save();
        assertThat(Files.readString(file)).isEqualTo("join: a\n" + REST);
        settings.reload();
        assertThat(settings.reply.other).isNull();

        load("join: a\n" + REST.replace("text: hi", "other: hi"));
        assertThat(log.messages()).singleElement().asString().contains("reply", "this key is required");
    }

    @Test void aSettingWithoutADefaultStartsEmpty() throws IOException {
        Bare settings = new Bare();
        settings.init(plugin);
        assertThat(settings.none).isEqualTo(ConfigText.of(""));
        assertThat(Files.readString(file)).isEqualTo("none: ''\ntext: null\n");

        Files.writeString(file, "text: null\n");
        Bare missing = new Bare();
        missing.init(plugin);
        assertThat(missing.none).isEqualTo(ConfigText.of(""));
        assertThat(missing.text).isNull();
        assertThat(log.messages()).isEmpty();
    }

    @Test void placeholdersWithoutQuotesRunOnTheDefaultAndTheWarningSaysHowToWriteThem() throws IOException {
        String text = "join: {player}\n" + REST.replace("lines: []", "lines:\n- a\n- {player}");
        Texts settings = load(text);

        assertThat(settings.join.raw()).isEqualTo("&aWelcome {player}!");
        assertThat(settings.lines).containsExactly(ConfigText.of("a"));
        assertThat(log.messages()).hasSize(2).allSatisfy(message -> assertThat(message)
                .contains("expected one text, such as 'Hello {player}' in quotes"));
        settings.lines = List.of(ConfigText.of("b"));
        assertThatThrownBy(() -> settings.saveOperatorChange("lines")).isInstanceOf(ConfigWriteRefusedException.class);
        assertThat(Files.readString(file)).isEqualTo(text);
    }

    /** Neither value can be changed in place, so the one the configuration already holds is accepted. */
    @ParameterizedTest
    @CsvSource({"text, 'text: b\npause: 5m\n'", "pause, 'text: a\npause: 1m\n'"})
    void aValueThatIsHeldButNotSavedYetCanBeSaved(String key, String written) throws IOException {
        Files.writeString(file, "text: a\npause: 5m\n");
        Held settings = new Held();
        settings.init(plugin);
        settings.text = ConfigText.of("b");
        settings.pause = Duration.ofMinutes(1);
        settings.changeAndSave(key, key.equals("text") ? settings.text : settings.pause);
        assertThat(Files.readString(file)).isEqualTo(written);
    }

    @Test void aTextWithValuesIsStoredWithoutThem() throws IOException {
        Texts settings = load("join: a\n" + REST);
        settings.changeAndSave("join", ConfigText.of("{n}").with(Arg.number("n", 1)));
        assertThat(Files.readString(file)).startsWith("join: '{n}'\n");
    }

    @Test void aSizeCountsTheItemsOfAListAndIsRefusedOnOneText() throws IOException {
        Files.writeString(file, "lines: []\n");
        Limited limited = new Limited();
        limited.init(plugin);
        assertThat(limited.lines).hasSize(1);
        assertThatThrownBy(() -> new LimitedText().init(plugin)).hasMessageContaining("@Size on ConfigText");
    }

    private static String lines(String text) { return text.replace('%', '\n'); }

    private Texts load(String text) throws IOException {
        Files.writeString(file, text);
        Texts settings = new Texts();
        settings.init(plugin);
        return settings;
    }

    record Reply(ConfigText text, @Nullable ConfigText other) { }

    static final class Texts extends AbstractConfigEntity {
        @ConfigEntry ConfigText join = ConfigText.of("&aWelcome {player}!");
        @ConfigEntry List<ConfigText> lines = new ArrayList<>();
        @ConfigEntry Map<String, ConfigText> rooms = new LinkedHashMap<>();
        @ConfigEntry Reply reply = new Reply(ConfigText.of("hi"), null);
        @ConfigEntry int volume = 5;
        Texts() { super("texts.yml"); }
    }

    static final class Held extends AbstractConfigEntity {
        @ConfigEntry ConfigText text = ConfigText.of("a");
        @ConfigEntry Duration pause = Duration.ofMinutes(5);
        Held() { super("texts.yml"); }
    }

    static final class Bare extends AbstractConfigEntity {
        @ConfigEntry ConfigText none;
        @ConfigEntry String text;
        Bare() { super("texts.yml"); }
    }

    static final class Limited extends AbstractConfigEntity {
        @NotEmpty @Size(max = 2) @ConfigEntry List<ConfigText> lines = List.of(ConfigText.of("a"));
        Limited() { super("texts.yml"); }
    }

    static final class LimitedText extends AbstractConfigEntity {
        @Size(max = 2) @ConfigEntry ConfigText text = ConfigText.of("a");
        LimitedText() { super("texts.yml"); }
    }
}
