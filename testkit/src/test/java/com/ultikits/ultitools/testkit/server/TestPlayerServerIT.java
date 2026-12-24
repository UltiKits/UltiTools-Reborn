package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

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
            assertThat(tick(server, "quit " + name)).as("tick in which %s left", name)
                    .isEqualTo(tick(server, "click " + name + " slot " + attempt));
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
        player.disconnect();
        assertThatThrownBy(() -> player.click(8)).hasMessageContaining("ULTI-TEST-SERVER-025", "disconnected");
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
    void playersAreIndependentAndARefusalNamesItsReason(RealServer server) {
        TestPlayer first = join(server, "First");
        TestPlayer second = server.join("Second");
        assertThatThrownBy(() -> second.click(0)).hasMessageContaining("ULTI-TEST-SERVER-025", "no open screen");
        assertThatThrownBy(() -> server.join("First")).hasMessageContaining("ULTI-TEST-SERVER-025", "already online");
        assertThatThrownBy(() -> server.join("Denied")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("ULTI-TEST-SERVER-025", "Denied did not join", "Refused by the fixture");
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
