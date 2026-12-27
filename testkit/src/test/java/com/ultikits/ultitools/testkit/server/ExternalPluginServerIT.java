package com.ultikits.ultitools.testkit.server;

import example.externalplugin.FixtureRow;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Locale;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;

/** Maven Failsafe runs this contract once per descriptor, with an isolated Paper instance each time. */
@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN)
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class ExternalPluginServerIT {
    private static final String PLUGIN_NAME = "TestKitExternalFixture";

    @Test
    void externalPluginConnectsRepliesAndKeepsItsFilesInItsOwnFolder(RealServer server)
            throws IOException, SQLException {
        server.assertExternalPluginConnected();
        assertThat(server.console("testkitexternalfixture hello")).isEqualTo("Hello from the external plugin fixture!");

        Path plugins = server.directory().resolve("plugins");
        assertNoExternalPluginFiles(plugins.resolve("UltiTools"));
        Path pluginFolder = plugins.resolve(PLUGIN_NAME);
        assertPersistedFixtureRow(pluginFolder.resolve("data.db"));
        assertThat(pluginFolder.resolve("messages/reference/en.yml"))
                .isRegularFile().content().contains("Hello from the external plugin catalogue!");
        server.assertNoErrors();
    }

    @Test
    void aDataReloadKeepsOnlyTheRecipeRegisteredWithTheFramework(RealServer server) {
        assertThat(server.console("testkitexternalrecipes register")).isEqualTo("owned=true direct=true");
        server.console("minecraft:reload");
        assertThat(server.console("testkitexternalrecipes list")).isEqualTo("owned=true direct=false");
        assertThat(server.console("testkitexternalrecipes unregister")).isEqualTo("owned=false direct=false");
        server.assertNoErrors();
    }

    /** Paper 26.3 rereads every online player's advancements from disk when a recipe is added or removed. */
    @Test
    void recipeChangesKeepAdvancementsThatWereNotStoredYet(RealServer server) {
        TestPlayer keeper = server.join("Keeper");
        assertThat(server.console("testkitexternalrecipes list")).isEqualTo("owned=false direct=false");

        server.console("advancement grant Keeper only minecraft:story/mine_stone");
        assertThat(server.console("testkitexternalrecipes register-owned")).isEqualTo("owned=true direct=false");
        assertKeeperHas(server, "story/mine_stone");

        server.console("advancement grant Keeper only minecraft:story/upgrade_tools");
        assertThat(server.console("testkitexternalrecipes unregister")).isEqualTo("owned=false direct=false");
        assertKeeperHas(server, "story/mine_stone");
        assertKeeperHas(server, "story/upgrade_tools");
        keeper.disconnect();
        server.assertNoErrors();
    }

    private static void assertKeeperHas(RealServer server, String advancement) {
        assertThat(server.console("execute if entity @a[name=Keeper,advancements={minecraft:" + advancement + "=true}]"))
                .as(advancement).contains("Test passed");
    }

    @Test
    void optionalParametersAndWorldNamesWorkOnPaper(RealServer server) {
        assertThat(server.console("testkitexternalfixture deposit 5")).isEqualTo("deposit 5 null");
        assertThat(server.console("testkitexternalfixture deposit 5 gold")).isEqualTo("deposit 5 gold");
        assertThat(server.console("testkitexternalfixture visit WORLD")).isEqualTo("visit world");
        assertThat(server.console("testkitexternalfixture visit minecraft:overworld")).isEqualTo("visit world");
        assertThat(server.console("testkitexternalfixture visit WORLD_nether")).isEqualTo("visit world_nether");
        assertThat(server.console("testkitexternalfixture visit missing")).isEqualTo("World not found: missing");
        server.assertNoErrors();
    }

    /** Only a real server shows which commands Paper refuses, fails or merely accepts. */
    @Test
    void configuredCommandsReportWhatPaperDidNotRun(RealServer server) throws IOException {
        // Nobody is online, yet the vanilla command that finds no player still counts as accepted.
        assertThat(server.console("testkitconfiguredcommands run Steve")).isEqualTo("pending");
        assertThat(server.console("testkitconfiguredcommands report"))
                .startsWith("accepted=3 notRun=NOT_ACCEPTED:testkitmissingcommand {player} - ")
                .containsPattern("; FAILED:minecraft:give \\{player} minecraft:not_an_item - it failed with .*not_an_item")
                .endsWith("; FAILED:testkitbrokencommand {player} - "
                        + "it failed with java.lang.IllegalStateException: no storage");
        assertThat(server.console("testkitconfiguredcommands run @a")).isEqualTo("pending");
        assertThat(server.console("testkitconfiguredcommands report")).startsWith("accepted=0 ")
                .doesNotContain("NOT_ACCEPTED", "FAILED").contains("UNSAFE_PLACEHOLDER:/say reward for {player} - ");
    }

    private static void assertNoExternalPluginFiles(Path frameworkFolder) throws IOException {
        String pluginName = PLUGIN_NAME.toLowerCase(Locale.ROOT);
        try (var paths = Files.walk(frameworkFolder)) {
            var matches = paths.filter(path -> {
                String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                return name.equals(pluginName) || name.startsWith(pluginName + ".");
            }).toList();
            assertThat(matches).as("external plugin files in %s", frameworkFolder).isEmpty();
        }
    }

    private static void assertPersistedFixtureRow(Path database) throws SQLException {
        assertThat(database).isRegularFile();
        // Read the actual file without allowing JDBC to create one if the path is wrong.
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database.toUri() + "?mode=ro");
             var statement = connection.prepareStatement("SELECT id FROM external_fixture_rows");
             var rows = statement.executeQuery()) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getString("id")).isEqualTo(FixtureRow.EXAMPLE_ID);
            assertThat(rows.next()).isFalse();
        }
    }
}
