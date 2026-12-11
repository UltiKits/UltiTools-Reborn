package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.spy;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigEntityLoadingTest {
    @TempDir Path directory;

    @Test
    void initializationUsesTheInvokedEntityRatherThanTheOriginalOfASpy() throws IOException {
        HookedEntity original = new HookedEntity("config.yml");
        HookedEntity entity = spy(original);
        Files.writeString(directory.resolve("config.yml"), "example: from disk\n");

        entity.initForOwner(ConfigOwnerStubs.plugin(new Object(), "Loading fixture", directory), false);

        assertThat(entity.value).isEqualTo("from disk");
        assertThat(original.value).isEqualTo("before");
    }

    @Test
    void reloadDispatchesSubclassHooksInOrderOnTheOriginalMonitor() throws IOException {
        HookedEntity entity = new HookedEntity("config.yml");
        entity.initForOwner(ConfigOwnerStubs.plugin(new Object(), "Loading fixture", directory), false);
        entity.calls.clear();
        Files.writeString(directory.resolve("config.yml"), "example: after\n");

        entity.reload();

        assertThat(entity.value).isEqualTo("after");
        assertThat(entity.calls).containsExactly("validate: true", "notify: false");
    }

    // paper-api 1.21.11's own default for options().parseComments() is `true` unless the
    // operator explicitly sets -DPaper.parseYamlCommentsByDefault=false (that boolean is a
    // static final field, evaluated once per JVM at class-load - it cannot be flipped mid-test
    // without a fresh classloader). Under this repository's actual test JVM, reload()'s old
    // bare-factory call and the fixed explicit sequence are therefore behaviourally identical -
    // the destructive symptom is only observable under that named platform flag, exactly as
    // #357 itself records. The genuinely discriminating, environment-independent proof is this
    // source-shape assertion: it fails against the pre-fix source (the bare call, and the
    // pre-fix comment that names it) and passes once neither remains anywhere in the file.
    @Test
    @DisplayName("reload() 不应该再直接调用裸的 YamlConfiguration.loadConfiguration(File) 静态工厂 (#357)")
    void reloadNoLongerUsesTheBareStaticFactory() throws IOException {
        Path sources = Path.of("src", "main", "java", "com", "ultikits", "ultitools", "abstracts");
        List<Path> configSources = new ArrayList<>();
        configSources.add(sources.resolve("AbstractConfigEntity.java"));
        try (var helpers = Files.newDirectoryStream(sources, "ConfigEntity*.java")) {
            helpers.forEach(configSources::add);
        }
        for (Path source : configSources) {
            assertThat(Files.readString(source))
                    .as("%s: reload() must build its own parser and enable comment parsing before "
                            + "load() runs, the same way init() does - the bare static factory "
                            + "parses the file inside itself before returning, so parseComments"
                            + "(true) could never reach that read (#357)", source.getFileName())
                    .doesNotContain("YamlConfiguration.loadConfiguration(");
        }
    }

    static final class HookedEntity extends AbstractConfigEntity {
        @ConfigEntry(path = "example") private String value = "before";
        private final List<String> calls = new ArrayList<>();

        public HookedEntity(String path) {
            super(path);
        }

        @Override
        protected void validateFields() {
            calls.add("validate: " + Thread.holdsLock(this));
            super.validateFields();
        }

        @Override
        protected void notifyChangeListeners() {
            calls.add("notify: " + Thread.holdsLock(this));
            super.notifyChangeListeners();
        }
    }
}
