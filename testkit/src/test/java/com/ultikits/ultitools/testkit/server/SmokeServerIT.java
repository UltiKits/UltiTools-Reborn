package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import java.util.function.BooleanSupplier;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One of each main feature. CI runs this on every supported server, so keep it short and free of version differences. */
@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN)
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class SmokeServerIT {
    private static final String COMMAND = "testkitsmokefixture";

    @Test
    void commandsConfigurationStorageAndScheduledTasksWork(RealServer server) throws InterruptedException {
        server.assertExternalPluginConnected();
        server.assertCommandRegistered(COMMAND);
        assertThat(server.console(COMMAND + " greet Alex")).isEqualTo("Hello Alex");
        assertThat(server.directory().resolve("plugins/TestKitSmokeFixture/config/smoke.yml")).content().contains("greeting: Hello");
        assertThat(server.console(COMMAND + " store first")).isEqualTo("stored first");
        int runs = runs(server);
        await("another run of the scheduled task", () -> runs(server) > runs);
        server.assertNoErrors();
    }

    @Test
    void aPlayerClicksAChestScreenAndIsKicked(RealServer server) throws InterruptedException {
        TestPlayer player = server.join("Clicker");
        assertThat(player.offersCommand(COMMAND)).isTrue();
        player.command(COMMAND + " chest");
        player.awaitScreen("Smoke chest");
        player.click(4);
        await("the click", () -> events(server).contains("clicked Clicker"));
        server.console("kick Clicker Removed by the test");
        assertThatThrownBy(() -> player.click(4)).hasMessageContaining("disconnected: Removed by the test");
        server.assertNoErrors();
    }

    @Test
    void aPlayerIsOfferedCompletionsForAnArgument(RealServer server) throws InterruptedException {
        TestPlayer player = server.join("Typist");
        player.askSuggestions(COMMAND + " meet ");
        await("the suggestions", () -> player.suggestions().startsWith("+"));
        server.assertNoErrors();
        assertThat(player.suggestions().substring(1).lines()).contains("Typist");
        player.disconnect();
    }

    @Test
    void aPlayerIsSentADialog(RealServer server) throws InterruptedException {
        TestPlayer player = server.join("Reader");
        assertThat(player.dialogsReceived()).isZero();
        player.command(COMMAND + " dialog");
        await("the dialog", () -> player.dialogsReceived() == 1);
        player.disconnect();
        server.assertNoErrors();
    }

    @Test
    void anItemThatDoesNotFitIsDroppedForThePlayerAlone(RealServer server) throws InterruptedException {
        TestPlayer player = server.join("Owner");
        player.command(COMMAND + " overflow");
        await("the dropped item", () -> events(server).contains("dropped "));
        assertThat(events(server)).contains("dropped 1 for the player true");
        player.disconnect();
        server.assertNoErrors();
    }

    @Test
    void tasksRunAtAPlaceAndOnAPlayer(RealServer server) throws InterruptedException {
        TestPlayer player = server.join("Runner");
        player.command(COMMAND + " tasks");
        await("both tasks", () -> events(server).contains("region task") && events(server).contains("entity task"));
        assertThat(events(server)).contains("region task on its thread true", "entity task on its thread true");
        player.disconnect();
        server.assertNoErrors();
    }

    private static int runs(RealServer server) {
        return Integer.parseInt(server.console(COMMAND + " runs"));
    }

    private static String events(RealServer server) {
        return server.console(COMMAND + " events");
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        long start = System.nanoTime();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime() - start).as("waiting for %s", what).isLessThan(10_000_000_000L);
            Thread.sleep(50);
        }
    }
}
