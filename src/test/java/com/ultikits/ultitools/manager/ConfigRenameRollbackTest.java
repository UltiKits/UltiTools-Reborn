package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.renamedconfig.after.RenamedModule;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A renamed setting across failed and successful starts of a real module. */
class ConfigRenameRollbackTest extends LiveReplacementTestBase {
    private Path settings;

    @BeforeEach
    void operatorSetting() throws Exception {
        when(framework.getConfigManager()).thenReturn(new ConfigManager());
        settings = Files.writeString(folder.resolve("settings.yml"), "active: false\n");
    }

    /** Stages configuration around the constructor, as the loader does. */
    private boolean startUpdate(boolean succeeds) throws Exception {
        try (var ignored = ConfigManager.beginModuleInitialization(RenamedModule.class)) {
            var update = new RenamedModule(folder.toString(), succeeds);
            boolean loaded = plugins.register(update);
            assertThat(update.seen).as("the operator's value under the new name").isFalse();
            return loaded;
        }
    }

    @Test
    void previousVersionReadsTheOperatorValueAfterTwoFailedStarts() throws Exception {
        for (int start = 0; start < 2; start++) {
            assertThat(startUpdate(false)).isFalse();
            restart();
        }
        var previous = new com.ultikits.testfixtures.renamedconfig.before.RenamedModule(folder.toString());
        assertThat(plugins.register(previous)).isTrue();
        assertThat(previous.seen).isFalse();
        assertThat(Files.readString(settings)).contains("active: false").doesNotContain("active: true");
    }

    @Test
    void successfulStartsKeepThePreviousNameAndStopChangingTheFile() throws Exception {
        String first = null;
        for (int start = 0; start < 3; start++) {
            assertThat(startUpdate(true)).isTrue();
            restart();
            String now = Files.readString(settings);
            assertThat(now).contains("active: false", "enabled: false");
            assertThat(now).isEqualTo(first == null ? now : first);
            first = now;
        }
    }
}
