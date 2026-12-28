package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import com.ultikits.ultitools.config.convert.ConfigConverter;
import com.ultikits.ultitools.config.convert.ConfigConverterFor;
import com.ultikits.ultitools.config.convert.ConversionContext;
import com.ultikits.ultitools.config.convert.ConverterDiscoveryStubs;
import com.ultikits.ultitools.text.ConfigText;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigUnquotedTextTest {
    @TempDir Path directory;

    record Message(ConfigText line) { }

    public static class Texts extends AbstractConfigEntity {
        @ConfigEntry(path = "open-at") String openAt = "";
        @ConfigEntry ConfigText join = ConfigText.of("");
        @ConfigEntry List<List<String>> lines = new ArrayList<>();
        @ConfigEntry Map<String, Message> rooms = new LinkedHashMap<>();
        @ConfigEntry String[] names = {};
        @ConfigEntry int limit;
        @ConfigEntry boolean flag;
        public Texts() { super("s.yml"); }
    }

    private void write(String yaml) throws IOException {
        Files.writeString(directory.resolve("s.yml"), yaml);
    }

    private <T extends AbstractConfigEntity> T load(T settings, String yaml) throws IOException {
        write(yaml);
        settings.initForOwner(ConfigOwnerStubs.plugin(new Object(), "Shop", directory), false);
        return settings;
    }

    @ParameterizedTest
    @CsvSource({"12:00,720", "12:00:00,43200", "0123,83", "1.10,1.1", "1_000,1000", "yes,true",
            "on,true", "no,false", "off,false", "+5,5", "1e3,1000.0"})
    void namesChangedTextAtEachTypedPath(String raw, String read) throws IOException {
        String yaml = ("open-at: %s\njoin: %s\nlines: [[%s]]\nrooms: {vip: {line: %s}}\nnames: [%s]\n"
                + "limit: 1_000\nflag: yes\n").formatted(raw, raw, raw, raw, raw);
        try (var log = ConfigWarningCapture.install()) {
            Texts text = load(new Texts(), yaml);
            assertThat(text.openAt).isEqualTo(read);
            assertThat(text.join).isEqualTo(ConfigText.of(read));
            assertThat(text.lines).containsExactly(List.of(read));
            assertThat(text.rooms.get("vip").line()).isEqualTo(text.join);
            assertThat(text.names).containsExactly(read);
            assertThat(text.limit).isEqualTo(1000);
            assertThat(text.flag).isTrue();
            assertThat(text.loadWarnings()).isEmpty();
            assertThat(log.messages()).containsExactlyElementsOf(
                    List.of("open-at", "join", "lines.0.0", "rooms.vip.line", "names.0").stream()
                            .map(key -> "Plugin 'Shop', file 's.yml', key '" + key + "': " + raw
                                    + " is not in quotes, so YAML reads it as " + read + "; write '" + raw
                                    + "' to keep the text").toList());
            assertThat(Files.readString(directory.resolve("s.yml"))).isEqualTo(yaml);
        }
    }

    @Test
    void unchangedAndQuotedTextsAndRealAliasesAreQuiet() throws IOException {
        try (var log = ConfigWarningCapture.install()) {
            Texts text = load(new Texts(), "open-at: &a hi\njoin: *a\nlines: [[06:00, 08, 7, 1.1, true, y, 1.20.4, '0123', '&a']]\n"
                    + "rooms: {}\nnames: []\nlimit: 0123\nflag: off\n");
            assertThat(text.openAt).isEqualTo("hi");
            assertThat(text.join).isEqualTo(ConfigText.of("hi"));
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void anchorSpellingSurvivesUnicodeCommentsAndLineBreaks() throws IOException {
        String yaml = "\uFEFF# \uD83D\uDE03\r\nopen-at: &a12:00\r\njoin: &aHi # ignored\r\n"
                + "lines: [[12:00, &aFoo bar]]\r\nnames:\r\n- &aHello \"Steve\"\r\n- &aTwo  two  spaces\r\n"
                + "- &aNext\r\n  it's here\r\n- &b |\r\n  plain\r\n- &c >\r\n  plain\r\n";
        try (var log = ConfigWarningCapture.install()) {
            Texts text = load(new Texts(), yaml);
            assertThat(text.openAt).isEqualTo(":00");
            assertThat(text.join).isEqualTo(ConfigText.of(""));
            assertThat(text.lines).containsExactly(List.of("720", "bar"));
            assertThat(log.messagesContaining("not in quotes")).hasSize(7)
                    .allSatisfy(line -> assertThat(line).doesNotContain("\r", "\n", "# ignored"));
            assertThat(String.join("\n", log.messages())).contains("write '&a12:00'", "reads it as no value; write '&aHi'",
                    "write '&aFoo bar'", "write '&aHello \"Steve\"'", "write '&aTwo  two  spaces'", "write '&aNext it''s here'");
        }
    }

    public static class Values extends AbstractConfigEntity {
        @ConfigEntry Map<String, String> mysql = new LinkedHashMap<>();
        @ConfigEntry int count;
        public Values() { super("s.yml"); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"password", "pass", "passwd", "pwd", "PIN", "db.pass", "db.x.PIN"})
    void protectsSensitiveSettingsAndPreservesOrdinaryNames(String key) throws IOException {
        try (var log = ConfigWarningCapture.install()) {
            Values values = load(new Values(), "mysql: {" + key + ": 0777, bypass-text: 0123}\ncount: 2\n");
            assertThat(values.mysql).containsEntry(key, "511");
            assertThat(log.messages()).hasSize(2).allSatisfy(line -> assertThat(line).doesNotContain("0777", "511"));
            assertThat(log.messages().getFirst()).contains("mysql." + key, "put it in quotes");
            assertThat(log.messages().getLast()).contains("bypass-text", "0123", "83");
        }
    }

    @Test
    void listsTenAndCountsTheRest() throws IOException {
        try (var log = ConfigWarningCapture.install()) {
            load(new Texts(), "names: [" + "0123, ".repeat(11) + "0123]\n");
            assertThat(log.messagesContaining("not in quotes")).hasSize(11).last().asString()
                    .endsWith("2 more texts are not in quotes and are read differently (not listed)");
        }
    }

    @Test
    void comparesWithTheLastSuccessfulLoadEvenAcrossAnUnrelatedSave() throws IOException {
        String initial = "mysql: {a: 1.10, b: hello}\ncount: 1\n";
        try (var log = ConfigWarningCapture.install()) {
            Values values = load(new Values(), initial);
            assertThat(log.messagesContaining("not in quotes")).hasSize(1);
            values.reload();
            assertThat(log.messagesContaining("not in quotes")).hasSize(1);
            write(initial.replace("hello", "1.20"));
            values.changeAndSave("count", 2);
            assertThat(Files.readString(directory.resolve("s.yml"))).contains("count: 2");
            values.reload();
            assertThat(log.messagesContaining("not in quotes")).hasSize(2).last().asString().contains("mysql.b", "1.20");
            assertThat(values.loadWarnings()).isEmpty();
            write(initial.replace("1.10", "'1.10'"));
            values.reload();
            write(initial);
            values.reload();
            assertThat(log.messagesContaining("not in quotes")).hasSize(3);
        }
    }

    public static class Clock extends AbstractConfigEntity {
        @ConfigEntry(path = "home.time") @Pattern(regex = "[0-9]+:[0-9]+") String openAt = "06:00";
        public Clock() { super("s.yml"); }
    }

    @Test
    void warnsBeforeEachRefusalAndIncludesTheFileKey() throws IOException {
        Clock clock = load(new Clock(), "home.time: 06:00\n");
        write("home.time: 12:00\n");
        try (var log = ConfigWarningCapture.install()) {
            for (int attempt = 1; attempt <= 2; attempt++) {
                assertThatThrownBy(clock::reload).hasMessageContaining("field 'openAt' (key 'home.time')");
                assertThat(log.messagesContaining("not in quotes")).hasSize(attempt);
                assertThat(clock.openAt).isEqualTo("06:00");
            }
        }
    }

    @ConfigConverterFor(String.class)
    public static class Custom implements ConfigConverter<String> {
        @Override public Object toPlain(String value, ConversionContext ctx) { return value; }
        @Override public String fromPlain(Object plain, ConversionContext ctx) { return "06:00"; }
    }

    @Test
    void leavesCustomTextConvertersAlone() throws IOException {
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("Clock");
        when(module.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(module, directory.toFile());
        ConverterDiscoveryStubs.prepareConverters(module, "fixture.clock", Custom.class);
        write("home.time: 12:00\n");
        try (var log = ConfigWarningCapture.install()) {
            Clock clock = new Clock();
            clock.init(module);
            assertThat(clock.openAt).isEqualTo("06:00");
            assertThat(log.messages()).isEmpty();
        }
    }
}
