package com.ultikits.ultitools.abstracts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.ConfigOwnerStubs;
import com.ultikits.ultitools.config.document.ConfigDocument;
import com.ultikits.ultitools.interfaces.ConfigChangeListener;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigWarningOwnerTest {
    @TempDir Path directory;

    public static class Settings extends AbstractConfigEntity {
        @ConfigEntry int limit = 2;
        public Settings() { super("s.yml"); }
    }

    @Test
    void distinguishesHostsWithTheSameFileWithoutRepeatingTheNameInReloadReports() throws IOException {
        UltiToolsPlugin module = mock(UltiToolsPlugin.class);
        when(module.getPluginName()).thenReturn("Shop");
        when(module.getResourceFolderPath()).thenReturn(directory.toString());
        ConfigFileStubs.stubConfigFolder(module, directory.toFile());
        assertOwnerWarnings(UltiToolsPlugin.configOwner(module), "Module 'Shop'");
        assertOwnerWarnings(ConfigOwnerStubs.plugin(new Object(), "Homes", directory), "Plugin 'Homes'");
    }

    private void assertOwnerWarnings(ConfigOwner owner, String label) throws IOException {
        Path file = directory.resolve("s.yml");
        Files.writeString(file, "limit: lots\n");
        try (var log = ConfigWarningCapture.install()) {
            Settings settings = new Settings();
            settings.initForOwner(owner, false);
            assertThat(log.messagesContaining("ULTI-5024")).singleElement().asString()
                    .contains("What happened: " + label + ": File 's.yml', key 'limit'", "Expected a number");
            assertThat(settings.loadWarnings()).singleElement().asString().startsWith("File 's.yml'").doesNotContain(label);
            Files.writeString(file, "limit: 3\n");
            settings.reload();
            ConfigChangeListener listener = ignored -> { throw new NoClassDefFoundError("OptionalPlugin"); };
            settings.addChangeListener(listener);
            settings.reload();
            assertThat(log.messagesContaining("Config change listener")).singleElement().asString()
                    .startsWith(label + ", file 's.yml': Config change listener ")
                    .contains(listener.getClass().getName(), Settings.class.getName());
            settings.removeChangeListener(listener);
            settings.limit = 4;
            Files.writeString(file, "limit: 5\n");
            settings.reload();
            assertThat(log.messagesContaining("Configuration file 's.yml'")).singleElement().asString().contains(label);
            settings.limit = 5;
            Files.writeString(file, "{}\n");
            settings.reload();
            assertThat(log.messagesContaining("missing from the file")).singleElement().asString().startsWith(label);
            settings.configLoading().warnGateFailure("insert the missing keys into", new IllegalStateException());
            assertThat(log.messagesContaining("Cannot insert")).singleElement().asString()
                    .startsWith(label + ": Cannot insert the missing keys into s.yml");
            var comments = new ConfigEntityComments(settings, (host, path, owned, expected, edit, handler) -> {
                throw new IOException();
            }, (host, operation) -> true, Logger.getLogger(AbstractConfigEntity.class.getName()));
            comments.rewriteTokenComments(ConfigDocument.load(file), true);
            assertThat(log.messagesContaining("Cannot rewrite comments")).singleElement().asString()
                    .startsWith(label + ": Cannot rewrite comments in s.yml");
            Files.writeString(file, "limit: [\n");
            new Settings().initForOwner(owner, false);
            assertThat(log.messagesContaining("Cannot load")).singleElement().asString().startsWith(label + ": Cannot load s.yml");
        }
    }
}
