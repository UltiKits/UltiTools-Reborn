package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.regex.Pattern;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Drives an ordinary external plugin through test players on real Paper. */
@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN)
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class TestPlayerServerIT {
    private static final String OPEN = "/testkitplayerfixture open";
    private static final String SCREEN = "Player fixture";

    @Test
    void clickAndDisconnectAreHandledInTheSameTick(RealServer server) {
        // Repeated, because a race would pass now and then.
        for (int attempt = 0; attempt < 5; attempt++) {
            String name = "SameTick" + attempt;
            TestPlayer player = join(server, name);
            player.clickAndDisconnect(attempt);
            int clicked = tick(server, "click " + name + " slot " + attempt);
            assertThat(tick(server, "quit " + name)).as("tick in which %s left", name).isEqualTo(clicked);
            // What the click handler deferred with runTask must find the player gone.
            assertThat(tick(server, "deferred " + name + " online false")).isGreaterThan(clicked);
        }
        server.assertNoErrors();
    }

    @Test
    void separateClickAndDisconnectAreHandledInDifferentTicks(RealServer server) {
        TestPlayer player = join(server, "TwoTicks");
        player.click(8);
        int clicked = tick(server, "click TwoTicks slot 8");
        player.disconnect();
        assertThat(tick(server, "quit TwoTicks")).isGreaterThan(clicked);
        tick(server, "deferred TwoTicks online true");
        player.disconnect();
        assertThatThrownBy(() -> player.click(8)).hasMessageContainingAll("ULTI-TEST-SERVER-025", "disconnected");
        server.assertNoErrors();
    }

    @Test
    void disconnectReturnsAfterTheServerRemovedThePlayer(RealServer server) {
        server.join("SlowQuit").disconnect();
        assertThat(server.directory().resolve("plugins/TestKitPlayerFixture/saved-on-quit")).hasContent("SlowQuit");
        server.assertNoErrors();
    }

    @Test
    void aJoinListenerIsToldWhatDecidesAToggle(RealServer server) {
        server.join("Greeted").disconnect();
        assertThat(tick(server, "join Greeted greeting DEFAULT")).isPositive();
        server.assertNoErrors();
    }

    @Test
    void aKickedPlayerHasNoScreenAndNoCommands(RealServer server) {
        TestPlayer player = join(server, "Kicked");
        server.console("kick Kicked Removed by the test");
        assertThatThrownBy(() -> player.awaitScreen(SCREEN)).isInstanceOf(AssertionError.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-026", "disconnected: Removed by the test");
        assertThatThrownBy(() -> player.offersCommand("testkitplayerfixture")).isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-025", "disconnected: Removed by the test");
        server.assertNoErrors();
    }

    @Test
    void theCommandTreeFollowsThePlayersPermissions(RealServer server) throws InterruptedException {
        TestPlayer player = server.join("Steve");
        assertThat(player.offersCommand("/testkitplayerfixture")).isTrue();
        server.assertCommandRegistered("stop");
        assertThat(player.offersCommand("stop")).isFalse();
        server.console("op Steve");
        long start = System.nanoTime();
        while (!player.offersCommand("stop")) {
            assertThat(System.nanoTime() - start).as("waiting for the new command tree").isLessThan(10_000_000_000L);
            Thread.sleep(100);
        }
        player.disconnect();
        server.assertNoErrors();
    }

    @Test
    void thePlayerSettingsCommandIsStillThereAfterADataPackReload(RealServer server) throws Exception {
        TestPlayer before = server.join("Settings1");
        assertThat(before.offersCommand("settings")).isTrue();
        before.command("/settings");

        long built = timesCommandsWereBuilt(server);
        server.console("minecraft:reload");
        long start = System.nanoTime();
        while (timesCommandsWereBuilt(server) == built) {
            assertThat(System.nanoTime() - start).as("waiting for the commands after the reload").isLessThan(30_000_000_000L);
            Thread.sleep(100);
        }
        TestPlayer after = server.join("Settings2");
        assertThat(after.offersCommand("settings")).isTrue();
        after.command("/settings");
        after.disconnect();
        before.disconnect();
        assertThat(server.consoleLog()).content().doesNotContain("player-settings.command");
        server.assertNoErrors();
    }

    private static long timesCommandsWereBuilt(RealServer server) throws IOException {
        return Files.readAllLines(server.consoleLog()).stream().filter(line -> line.contains("player fixture: commands are built")).count();
    }

    @Test
    void playersAreIndependentAndARefusalNamesItsReason(RealServer server) {
        TestPlayer first = join(server, "First");
        TestPlayer second = server.join("Second");
        assertThatThrownBy(() -> second.click(0)).hasMessageContainingAll("ULTI-TEST-SERVER-025", "no open screen");
        assertThatThrownBy(() -> server.join("First")).hasMessageContainingAll("ULTI-TEST-SERVER-025", "already online");
        assertThatThrownBy(() -> server.join("Denied")).isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-025", "Denied did not join", "Refused by the fixture");
        second.disconnect();
        first.click(3);
        tick(server, "click First slot 3");
        first.disconnect();
        server.join("Second").disconnect();
        server.assertNoErrors();
    }

    private static TestPlayer join(RealServer server, String name) {
        TestPlayer player = server.join(name);
        player.command(OPEN);
        player.awaitScreen(SCREEN);
        return player;
    }

    private static int tick(RealServer server, String event) {
        String events = server.console("testkitplayerfixture events");
        var recorded = Pattern.compile("^" + Pattern.quote(event) + " tick (\\d+)$", Pattern.MULTILINE).matcher(events);
        assertThat(recorded.find()).as("'%s' in the recorded events:%n%s", event, events).isTrue();
        return Integer.parseInt(recorded.group(1));
    }
}
