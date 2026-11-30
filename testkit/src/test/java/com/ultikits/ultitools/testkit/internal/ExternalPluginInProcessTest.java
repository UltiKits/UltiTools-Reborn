package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalFixturePlugin;

@UltiToolsTest(externalPlugins = ExternalFixturePlugin.class)
class ExternalPluginInProcessTest {
    @Test
    void dispatchesAnnotatedCommandAndUsesOwnFolder(ServerMock server) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        assertExternalPluginConnected(plugin);
        assertThat(UltiTools.getInstance().getPluginManager().getPluginList()).isEmpty();

        var player = server.addPlayer();
        assertThat(server.dispatchCommand(player, "kitexternal greet")).isTrue();
        player.assertSaid("Hello from the external plugin");

        Path folder = plugin.getDataFolder().toPath();
        assertThat(folder.getParent().getFileName()).isEqualTo(Path.of("plugins"));
        assertThat(folder.getFileName()).isEqualTo(Path.of(plugin.getName()));
    }

    @Test
    void detectsDataMisplacedInAFrameworkModuleFolder(@TempDir Path frameworkFolder) throws Exception {
        Path misplaced = Files.createDirectories(frameworkFolder.resolve("plugins/developer/KitExternalFixture"));
        Files.createFile(misplaced.resolve("data.db"));
        assertThatThrownBy(() -> assertNoExternalData(frameworkFolder, "KitExternalFixture"))
                .isInstanceOf(AssertionError.class).hasMessageContaining("KitExternalFixture");
    }

    static void assertNoExternalData(Path folder, String pluginName) throws IOException {
        assertThat(folder).isDirectory();
        try (var paths = Files.walk(folder)) {
            assertThat(paths.map(path -> path.getFileName().toString()).toList()).doesNotContain(pluginName);
        }
    }
}
