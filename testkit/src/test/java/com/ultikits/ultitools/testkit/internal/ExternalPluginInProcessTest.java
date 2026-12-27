package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import fixture.externaldata.SiblingEntry;
import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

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
    void dispatchesOfflinePlayersThroughTheFrameworkCachePolicy(ServerMock server) {
        var player = server.addPlayer("Alex");
        assertThat(server.dispatchCommand(player, "kitexternal profile Alex")).isTrue();
        player.assertSaid("Matched Alex");
        assertThat(server.dispatchCommand(player, "kitexternal profile Missing")).isTrue();
        assertThat(player.nextComponentMessage()).isEqualTo(Component.text("Player not found: Missing", NamedTextColor.RED));
    }

    /** A call that MockBukkit does not implement would abort an author's test, which counts as skipped, not failed. */
    @Test
    void recipesChangeWithAPlayerOnline(ServerMock server) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        var recipes = plugin.probe.recipes;
        var kept = new NamespacedKey("kitexternal", "kept");
        var removed = new NamespacedKey("kitexternal", "removed");
        server.addPlayer();

        assertThatCode(() -> {
            recipes.register(new ShapelessRecipe(kept, ItemStack.of(Material.COMPASS)).addIngredient(Material.DIRT));
            recipes.register(new ShapelessRecipe(removed, ItemStack.of(Material.CLOCK)).addIngredient(Material.SAND));
            recipes.unregister(removed);
        }).doesNotThrowAnyException();
        assertThat(server.hasRecipe(kept)).isTrue();
        assertThat(server.hasRecipe(removed)).isFalse();

        assertThatCode(() -> UltiToolsAPI.disconnect(plugin)).doesNotThrowAnyException();
        assertThat(server.hasRecipe(kept)).isFalse();
        // The other tests of this class use the same server.
        UltiToolsAPI.connect(plugin);
    }

    @Test
    void detectsDataMisplacedInAFrameworkModuleFolder(@TempDir Path frameworkFolder) throws Exception {
        Path misplaced = Files.createDirectories(frameworkFolder.resolve("plugins/developer/KitExternalFixture"));
        Files.createFile(misplaced.resolve("data.db"));
        assertThatThrownBy(() -> assertNoExternalData(frameworkFolder, "KitExternalFixture"))
                .isInstanceOf(AssertionError.class).hasMessageContaining("KitExternalFixture");
    }

    @Test
    void rendersOwnCatalogueFromCompiledClasses(ServerMock server) throws Exception {
        var source = ExternalFixturePlugin.class.getProtectionDomain().getCodeSource().getLocation();
        assertThat(Path.of(source.toURI())).isDirectory();
        var player = server.addPlayer();
        assertThat(server.dispatchCommand(player, "kitexternal localized")).isTrue();
        assertThat(player.nextComponentMessage())
                .isEqualTo(Component.text("Hello from the bundled catalogue", NamedTextColor.GREEN));
    }

    @Test
    void discoversEntityWithoutExplicitList(ServerMock server) throws IOException {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        assertPersistsInOwnFolder(plugin);
    }

    @Test
    void reportsWhatEachWriteDid(ServerMock server) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        var entries = UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class);
        var row = new ExternalEntry();
        row.setId("outcome-1");
        row.setLabel("first");
        assertThat(entries.insertIfAbsent(row).created()).isTrue();
        assertThat(entries.updateCounted("label", "second", "outcome-1")).isOne();

        var late = new ExternalEntry();
        late.setId("outcome-1");
        late.setLabel("late");
        var result = entries.insertIfAbsent(late);
        assertThat(result.outcome()).isEqualTo(InsertResult.Outcome.EXISTED);
        assertThat(result.row().getLabel()).isEqualTo("second");
        assertThat(entries.deleteById("outcome-1")).isTrue();
        assertThat(entries.deleteById("outcome-1")).isFalse();
    }

    @Test
    void readsAndWritesUnderOneWriteLock(ServerMock server) throws Exception {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        var entries = UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class);
        var row = new ExternalEntry();
        row.setId("write-tx-1");
        row.setLabel("one");
        entries.insert(row);

        String before = entries.writeTransaction(() -> {
            var read = entries.getById("write-tx-1");
            String label = read.getLabel();
            read.setLabel(label + ", two");
            entries.update(read);
            return label;
        });

        assertThat(before).isEqualTo("one");
        assertThat(entries.getById("write-tx-1").getLabel()).isEqualTo("one, two");
        entries.transaction(() -> assertThatThrownBy(() -> entries.writeTransaction(() -> null))
                .isInstanceOf(IllegalStateException.class));
    }

    @Test
    void reportsSiblingOutsideDiscoveryAndAcceptsItWhenDeclared(ServerMock server) {
        var plugin = (ExternalFixturePlugin) server.getPluginManager().getPlugin("KitExternalFixture");
        assertThatThrownBy(() -> UltiToolsAPI.getDataOperator(plugin, SiblingEntry.class))
                .isInstanceOfSatisfying(DataAccessException.class, failure -> {
                    assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.ENTITY_NOT_OWNED);
                    assertThat(failure).hasMessage("Entity fixture.externaldata.SiblingEntry is not registered to "
                            + "'KitExternalFixture'. In a class directory, automatic discovery covers only "
                            + "fixture.external and its subpackages; this entity is outside that package. "
                            + "Use UltiToolsAPI.connect(plugin, SiblingEntry.class) or move the entity under fixture.external.");
                });

        UltiToolsAPI.disconnect(plugin);
        UltiToolsAPI.connect(plugin, SiblingEntry.class);
        var operator = UltiToolsAPI.getDataOperator(plugin, SiblingEntry.class);
        var row = new SiblingEntry();
        row.setId("explicit-1");
        row.setLabel("declared sibling");
        operator.insert(row);
        assertThat(operator.getById(row.getId()).getLabel()).isEqualTo("declared sibling");
    }

    static void assertPersistsInOwnFolder(ExternalFixturePlugin plugin) throws IOException {
        var row = new ExternalEntry();
        row.setId("entry-1");
        row.setLabel("external data");
        var operator = UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class);
        operator.insert(row);
        assertThat(operator.getById(row.getId()).getLabel()).isEqualTo("external data");
        assertThat(plugin.getDataFolder().toPath().resolve("data.db")).isRegularFile();
        assertNoExternalData(UltiTools.getInstance().getDataFolder().toPath(), plugin.getName());
    }

    static void assertNoExternalData(Path folder, String pluginName) throws IOException {
        assertThat(folder).isDirectory();
        try (var paths = Files.walk(folder)) {
            assertThat(paths.map(path -> path.getFileName().toString()).toList()).doesNotContain(pluginName);
        }
    }
}
