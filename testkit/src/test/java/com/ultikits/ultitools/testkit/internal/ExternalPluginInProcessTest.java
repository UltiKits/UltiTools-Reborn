package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;

@UltiToolsTest(externalPlugins = ExternalFixturePlugin.class)
class ExternalPluginInProcessTest {
    @Test
    void dispatchesAnnotatedCommandAndPersistsDataInOwnFolder(ServerMock server) throws Exception {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        assertExternalPluginConnected(plugin);
        assertThat(UltiTools.getInstance().getPluginManager().getPluginList()).isEmpty();

        var player = server.addPlayer();
        assertThat(server.dispatchCommand(player, "kitexternal greet")).isTrue();
        player.assertSaid("Hello from the external plugin");

        Path folder = plugin.getDataFolder().toPath();
        assertThat(folder.getParent().getFileName()).isEqualTo(Path.of("plugins"));
        assertThat(folder.getFileName()).isEqualTo(Path.of(plugin.getName()));
        var entry = new ExternalEntry();
        entry.setId("entry-1");
        entry.setLabel("external data");
        var operator = UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class);
        operator.insert(entry);
        assertThat(operator.getById(entry.getId()).getLabel()).isEqualTo("external data");
        assertThat(folder.resolve("data.db")).isRegularFile();
        assertNoExternalData(UltiTools.getInstance().getDataFolder().toPath(), plugin.getName());
    }

    @Test
    void detectsDataMisplacedInAFrameworkModuleFolder(@TempDir Path frameworkFolder) throws Exception {
        Path misplaced = Files.createDirectories(frameworkFolder.resolve("plugins/developer/KitExternalFixture"));
        Files.createFile(misplaced.resolve("data.db"));
        assertThatThrownBy(() -> assertNoExternalData(frameworkFolder, "KitExternalFixture"))
                .isInstanceOf(AssertionError.class).hasMessageContaining("KitExternalFixture");
    }

    private static void assertNoExternalData(Path folder, String pluginName) throws Exception {
        assertThat(folder).isDirectory();
        try (var paths = Files.walk(folder)) {
            assertThat(paths.map(path -> path.getFileName().toString()).toList()).doesNotContain(pluginName);
        }
    }
}
