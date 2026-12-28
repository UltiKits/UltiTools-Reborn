package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.RemovedKey;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigScalarBecameSectionTest {
    @TempDir Path directory;

    public static class Split extends AbstractConfigEntity {
        @ConfigEntry(path = "debug.particles.enabled") boolean enabled;
        @ConfigEntry(path = "debug.particles.limit") int limit = 5;
        @ConfigEntry int unrelated = 7;
        public Split() { super("s.yml"); }
    }

    @RemovedKey(path = "debug.particles", now = "debug.particles.enabled")
    public static class Renamed extends Split { }

    private String load(Split settings, String yaml) throws IOException {
        Path file = directory.resolve("s.yml");
        Files.writeString(file, yaml);
        settings.initForOwner(ConfigOwnerStubs.plugin(new Object(), "Shop", directory), false);
        settings.reload();
        assertThat(settings.limit).isEqualTo(5);
        assertThat(settings.loadWarnings()).isEmpty();
        return Files.readString(file);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "[1]"})
    void skipsOnlyTheBlockedSectionAndReportsItsReplacementOnce(String value) throws IOException {
        String old = "# keep\ndebug:\n  particles: " + value + "\n";
        try (var log = ConfigWarningCapture.install()) {
            assertThat(load(new Renamed(), old)).isEqualTo(old + "unrelated: 7\n");
            assertThat(log.messagesContaining("removed, now: debug.particles.enabled")).hasSize(1);
            assertThat(log.messagesContaining("not inserted")).singleElement().asString().contains(
                    "'debug.particles.enabled'", "'debug.particles.limit'", "the key 'debug.particles' holds a value where a section is needed");
        }
    }

    @Test
    void noRemovalWithoutAnnotationOrForAnEmptySection() throws IOException {
        try (var log = ConfigWarningCapture.install()) {
            assertThat(load(new Split(), "debug:\n  particles: true\n")).contains("unrelated: 7");
            assertThat(load(new Renamed(), "debug:\n  particles:\n")).contains("limit: 5");
            assertThat(log.messagesContaining("removed")).isEmpty();
            assertThat(log.messagesContaining("not inserted")).hasSize(1);
        }
    }

    @Test
    void flatOldKeyDoesNotBlockTheNestedForm() throws IOException {
        try (var log = ConfigWarningCapture.install()) {
            assertThat(load(new Renamed(), "debug.particles: true\n")).contains("debug.particles: true", "limit: 5", "unrelated: 7");
            assertThat(log.messagesContaining("removed, now: debug.particles.enabled")).hasSize(1);
            assertThat(log.messagesContaining("not inserted")).isEmpty();
        }
    }
}
