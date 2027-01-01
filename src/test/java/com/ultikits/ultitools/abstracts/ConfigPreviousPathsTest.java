package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.OnViolation;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigPreviousPathsTest {
    @TempDir Path directory;
    private Path file;
    private final UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);

    @BeforeEach void setup() {
        file = directory.resolve("settings.yml");
        when(plugin.getPluginName()).thenReturn("Renamed");
        when(plugin.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(plugin, directory.toFile());
    }

    public static class Settings extends AbstractConfigEntity {
        @ConfigEntry(path = "chat.enabled", previousPaths = {"legacy.chat", "chatEnabled"}) boolean enabled;
        public Settings() { super("settings.yml"); }
    }

    private Settings start() throws Exception {
        Settings settings = new Settings();
        settings.init(plugin);
        return settings;
    }

    @ParameterizedTest
    @ValueSource(strings = {"legacy.chat: true\n", "chatEnabled: true\n"})
    void copyOnFirstStartCleanupOnlyOnNextStart(String previous) throws Exception {
        String keep = "unrelated: '001' # mine\n";
        Files.writeString(file, keep + "# my note\n" + previous);
        try (var capture = ConfigWarningCapture.install()) {
            var settings = start();
            assertThat(settings.enabled).isTrue();
            assertThat(settings.isPresentInFile("chat.enabled")).isTrue();
            assertThat(settings.isModifiedSinceSnapshot()).isFalse();
            assertThat(settings.toJsonObject().get("chat.enabled").getAsBoolean()).isTrue();
            assertThat(capture.messagesContaining("no @ConfigEntry declaration")).hasSize(1);
            String first = Files.readString(file);
            assertThat(first).startsWith(keep + "# my note\n" + previous).contains("  # my note\n  enabled: true");
            settings.reload();
            assertThat(Files.readString(file)).isEqualTo(first);
            assertThat(start().enabled).isTrue();
            assertThat(Files.readString(file)).isEqualTo(keep + "chat:\n  # my note\n  enabled: true\n");
        }
    }

    @Test void nestedSourceLeavesEmptyParent() throws Exception {
        Files.writeString(file, "legacy:\n  chat: true\n");
        assertThat(start().enabled).isTrue();
        assertThat(start().enabled).isTrue();
        assertThat(Files.readString(file)).contains("legacy: {}").contains("enabled: true");
    }

    @Test void newWinsAndOldDisagreementOrUncopiedNoteSurvives() throws Exception {
        String yaml = "chat.enabled: false\nchatEnabled: true\n";
        Files.writeString(file, yaml);
        try (var capture = ConfigWarningCapture.install()) {
            assertThat(start().enabled).isFalse();
            assertThat(Files.readString(file)).isEqualTo(yaml);
            assertThat(capture.messagesContaining("chatEnabled")).singleElement().asString().contains("chat.enabled");
        }
        for (String note : List.of("# keep\nchatEnabled: true\n", "chatEnabled: true # mine\n")) {
            String annotated = "chat.enabled: true\n" + note;
            Files.writeString(file, annotated);
            start();
            assertThat(Files.readString(file)).isEqualTo(annotated);
        }
    }

    @Test void firstPresentWinsEvenIfTheGateRefusesAndReloadNeverCopies() throws Exception {
        String yaml = "legacy.chat: &flag true\nchatEnabled: false\n";
        Files.writeString(file, yaml);
        var settings = start();
        assertThat(settings.enabled).isTrue();
        assertThat(Files.readString(file)).isEqualTo(yaml);
        assertThat(settings.toJsonObject().get("chat.enabled").getAsBoolean()).isTrue();
        Files.writeString(file, "chatEnabled: false\n");
        settings.reload();
        assertThat(settings.enabled).isFalse();
        assertThat(settings.isPresentInFile("chat.enabled")).isTrue();
        assertThat(Files.readString(file)).isEqualTo("chatEnabled: false\n");
    }

    @Test void editBeforeBatchFlushSurvivesAndTheNextStartRetries() throws Exception {
        Files.writeString(file, "chatEnabled: true\n");
        var settings = new Settings();
        settings.initForBatch(plugin);
        String edit = "chatEnabled: false\n# operator edit\n";
        Files.writeString(file, edit);
        settings.flushInitializationWrite();
        assertThat(settings.enabled).isTrue();
        assertThat(Files.readString(file)).isEqualTo(edit);
        assertThat(start().enabled).isFalse();
        assertThat(Files.readString(file)).contains("chatEnabled: false", "enabled: false", "# operator edit");
    }

    @Test void newNullWinsAndOldNullDoesNotPickALaterName() throws Exception {
        for (String yaml : List.of("chat.enabled: null\nchatEnabled: true\n", "legacy.chat: null\nchatEnabled: true\n")) {
            Files.writeString(file, yaml);
            assertThat(start().enabled).isFalse();
            assertThat(Files.readString(file)).isEqualTo(yaml);
        }
    }

    @Test void extraNamesNeverReplaceTheFirstOne() throws Exception {
        Files.writeString(file, "legacy.chat: true\nchatEnabled: false\n");
        try (var capture = ConfigWarningCapture.install()) {
            assertThat(start().enabled).isTrue();
            assertThat(capture.messagesContaining("Also unused")).singleElement().asString().contains("chatEnabled");
            assertThat(Files.readString(file)).contains("legacy.chat: true", "chatEnabled: false", "enabled: true");
        }
    }

    @Test void newAloneAndNeitherKeepExistingRules() throws Exception {
        Files.writeString(file, "chat.enabled: true\n");
        assertThat(start().enabled).isTrue();
        assertThat(Files.readString(file)).isEqualTo("chat.enabled: true\n");
        Files.writeString(file, "");
        assertThat(start().isPresentInFile("chat.enabled")).isFalse();
        assertThat(Files.readString(file)).contains("enabled: false").doesNotContain("chatEnabled");
    }

    @Test void rejectsTwoPhysicalFormsOfPreviousPath() throws Exception {
        String yaml = "legacy.chat: false\nlegacy:\n  chat: true\n";
        Files.writeString(file, yaml);
        assertThatThrownBy(this::start).isInstanceOf(ConfigurationException.class).hasMessageContainingAll("legacy.chat", "below");
        assertThat(Files.readString(file)).isEqualTo(yaml);
    }

    public static class Limits extends AbstractConfigEntity {
        @ConfigEntry(previousPaths = "password") @Range(min = 1, onViolation = OnViolation.USE_DEFAULT) int count = 5;
        public Limits() { super("settings.yml"); }
    }

    @ParameterizedTest
    @ValueSource(strings = {"invalid-text", "-789", "null"})
    void invalidSourceDoesNotReserveDestination(String raw) throws Exception {
        String yaml = "password: " + raw + "\n";
        Files.writeString(file, yaml);
        try (var capture = ConfigWarningCapture.install()) {
            var settings = new Limits();
            settings.init(plugin);
            assertThat(settings.count).isEqualTo(5);
            assertThat(Files.readString(file)).isEqualTo(yaml);
            assertThat(capture.messages().toString()).contains("password").doesNotContain("invalid-text", "-789");
        }
    }

    public static class Empty extends AbstractConfigEntity {
        @ConfigEntry(previousPaths = "a") String text = "default";
        @ConfigEntry(previousPaths = "b") List<String> names = List.of("default");
        @ConfigEntry(previousPaths = "c") Map<String, String> values = Map.of("key", "default");
        public Empty() { super("settings.yml"); }
    }

    @Test void emptyValuesAreCopied() throws Exception {
        Files.writeString(file, "a: ''\nb: []\nc: {}\n");
        var settings = new Empty();
        settings.init(plugin);
        assertThat(settings.text).isEmpty();
        assertThat(settings.names).isEmpty();
        assertThat(settings.values).isEmpty();
        assertThat(ConfigDocument.load(file).document().toPlain()).containsEntry("text", "")
                .containsEntry("names", List.of()).containsEntry("values", Map.of());
    }

    @Test void destinationCommentDoesNotPreventCleanupAndWarningsLocateTheBadEntry() throws Exception {
        Files.writeString(directory.resolve("renames.yml"), "costs:\n  plum: oops\nmax: 3\ndebug: true\n");
        try (var capture = ConfigWarningCapture.install()) {
            new com.ultikits.testfixtures.externalconfig.ProbeRenames().init(plugin);
            new com.ultikits.testfixtures.externalconfig.ProbeRenames().init(plugin);
            assertThat(capture.messages().toString()).contains("costs.plum").doesNotContain("oops");
            assertThat(Files.readString(directory.resolve("renames.yml"))).contains("# Maximum\nlimit: 3").doesNotContain("max:");
        }
    }

    public static class Debug extends AbstractConfigEntity {
        @ConfigEntry(path = "debug.particles.enabled", previousPaths = "debug.particles") boolean enabled;
        @ConfigEntry(path = "debug.particles.amount") int amount = 4;
        @ConfigEntry int other = 10;
        public Debug() { super("settings.yml"); }
    }

    @Test void scalarParentIsReadOnlyAtStartupWithoutBlockingUnrelatedDefaults() throws Exception {
        Files.writeString(file, "debug.particles: true\n");
        var debug = new Debug();
        debug.init(plugin);
        assertThat(debug.enabled).isTrue();
        assertThat(Files.readString(file)).isEqualTo("debug.particles: true\nother: 10\n");
        debug.enabled = false;
        debug.save();
        assertThat(Files.readString(file)).contains("debug.particles:\n  enabled: false");
    }

    record Link(@ConfigEntry(previousPaths = "uri") String url) { }
    public static class Links extends AbstractConfigEntity {
        @ConfigEntry Map<String, Link> links = Map.of();
        public Links() { super("settings.yml"); }
    }

    @Test void recordsReadAliasesAndSaveCurrentKeys() throws Exception {
        String yaml = "links:\n  a:\n    uri: one\n  b:\n    uri: two\n  c:\n    uri: three\n";
        Files.writeString(file, yaml);
        var links = new Links();
        links.init(plugin);
        assertThat(links.links).containsEntry("a", new Link("one")).containsEntry("b", new Link("two"))
                .containsEntry("c", new Link("three"));
        assertThat(links.loadWarnings()).isEmpty();
        assertThat(Files.readString(file)).isEqualTo(yaml);
        links.links.put("b", new Link("new"));
        links.save();
        assertThat(Files.readString(file)).contains("uri: two", "url: new");
        links.reload();
        assertThat(links.links.get("b")).isEqualTo(new Link("new"));
        assertThat(links.loadWarnings()).isEmpty();
    }

    @Test void recordConflictUsesCurrentAndReportsUnusedKeyOnce() throws Exception {
        String yaml = "links:\n  a:\n    url: one\n    uri: old\n  b:\n    url: two\n    uri: old\n";
        Files.writeString(file, yaml);
        try (var capture = ConfigWarningCapture.install()) {
            var links = new Links();
            links.init(plugin);
            assertThat(links.links).containsEntry("a", new Link("one")).containsEntry("b", new Link("two"));
            assertThat(links.loadWarnings()).isEmpty();
            assertThat(capture.messagesContaining("uri")).singleElement().asString().contains("url", "unused");
            assertThat(Files.readString(file)).isEqualTo(yaml);
        }
    }

    record Price(@ConfigEntry(previousPaths = "oldCost") @Range(min = 0) int cost) { }
    public static class Prices extends AbstractConfigEntity {
        @ConfigEntry List<Price> prices = List.of();
        public Prices() { super("settings.yml"); }
    }

    @Test void componentValidationNamesTheKeyInTheFile() throws Exception {
        String yaml = "prices:\n  - oldCost: -1432\n";
        Files.writeString(file, yaml);
        assertThatThrownBy(() -> new Prices().init(plugin)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("oldCost").hasMessageNotContaining("-1432");
        assertThat(Files.readString(file)).isEqualTo(yaml);
    }

    public static class Conflict extends AbstractConfigEntity {
        @ConfigEntry(previousPaths = "second") int first;
        @ConfigEntry int second;
        public Conflict() { super("settings.yml"); }
    }

    public static class Shared extends AbstractConfigEntity {
        @ConfigEntry(previousPaths = "old") int first;
        @ConfigEntry(previousPaths = "old") int second;
        public Shared() { super("settings.yml"); }
    }

    public static class Collapse extends AbstractConfigEntity {
        @ConfigEntry(previousPaths = "first.second") int first;
        public Collapse() { super("settings.yml"); }
    }

    record Bad(@ConfigEntry(previousPaths = "second") String first, String second) { }
    public static class Broken extends AbstractConfigEntity {
        @ConfigEntry Bad value;
        public Broken() { super("settings.yml"); }
    }

    @Test void conflictingPathsAreRejectedBeforeWriting() {
        for (var entity : List.of(new Conflict(), new Shared(), new Collapse(), new Broken())) {
            assertThatThrownBy(() -> entity.init(plugin)).isInstanceOf(ConfigurationException.class)
                    .hasMessageContainingAll("first", "second");
            assertThat(file).doesNotExist();
        }
    }
}
