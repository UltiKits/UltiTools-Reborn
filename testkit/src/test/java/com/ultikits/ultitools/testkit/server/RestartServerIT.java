package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Stops, kills and starts real Paper with an ordinary external plugin. The tests share one server and transcript, so
 * each uses its own names and all of them expect the one error that one of them provokes.
 */
@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN)
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class RestartServerIT {
    private static final String LIST = "testkitrestartfixture list";
    private static final String DISABLE_ERROR = "Error occurred while disabling TestKitRestartFixture";

    @Test
    void storedDataSurvivesAStopAndUnsavedDataDoesNot(RealServer server) {
        server.console("testkitrestartfixture store Stopped");
        server.console("testkitrestartfixture remember Forgotten");
        assertThat(server.console(LIST)).contains("stored Stopped", "unsaved Forgotten");

        server.restart();

        server.assertExternalPluginConnected();
        assertThat(server.console(LIST)).contains("stored Stopped").doesNotContain("unsaved Forgotten");
        server.assertNoErrors(DISABLE_ERROR);
    }

    @Test
    void onlyCommittedDataSurvivesACrash(RealServer server) {
        server.console("testkitrestartfixture store Committed");
        server.console("testkitrestartfixture remember Volatile");
        server.kill();
        server.start();
        assertThat(server.console(LIST)).contains("stored Committed").doesNotContain("unsaved Volatile");

        assertThatThrownBy(() -> server.console("testkitrestartfixture crash-before-commit Uncommitted"))
                .hasMessageContaining("ULTI-TEST-SERVER-016");
        server.start();
        assertThat(server.console(LIST)).contains("stored Committed").doesNotContain("Uncommitted");
        server.assertNoErrors(DISABLE_ERROR);
    }

    @Test
    void anExceptionWhileDisablingIsFoundAfterTheStop(RealServer server) {
        server.console("testkitrestartfixture fail-on-disable");
        server.stop();
        assertThatThrownBy(server::assertNoErrors).isInstanceOf(AssertionError.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-015", DISABLE_ERROR, "Fixture onDisable failed");
        server.start();
        server.assertExternalPluginConnected();
        server.assertNoErrors(DISABLE_ERROR);
    }

    @Test
    void aStopSavesThePlayersWhoAreOnlineAndACrashDoesNot(RealServer server) {
        server.join("Alex");
        server.console("give Alex minecraft:diamond 3");
        server.stop();
        server.start();
        server.join("Alex");
        assertThat(server.console("clear Alex minecraft:diamond 0")).contains("3");

        server.join("Steve");
        server.console("give Steve minecraft:diamond 3");
        assertThat(server.console("clear Steve minecraft:diamond 0")).contains("3");
        server.kill();
        server.start();
        server.join("Steve").command("testkitrestartfixture list");
        assertThat(server.console("clear Steve minecraft:diamond 0")).doesNotContain("3");
        server.assertNoErrors(DISABLE_ERROR);
    }

    @Test
    void aPlayerWhoLeftDeadCanJoinAfterARestart(RealServer server) {
        TestPlayer player = server.join("Ghost");
        server.console("minecraft:kill Ghost");
        player.disconnect();
        server.restart();
        server.join("Ghost");
        assertThat(server.console("data get entity Ghost Health")).contains("0.0f");
        server.assertNoErrors(DISABLE_ERROR);
    }

    @Test
    void disconnectAfterDeathDeliversPendingPackets(RealServer server) {
        for (int i = 0; i < 10; i++) {
            String name = "Depart" + i;
            TestPlayer player = server.join(name);
            String result = server.console("minecraft:kill " + name);
            player.disconnect();
            assertThat(result).contains(name);
        }
        server.assertNoErrors(DISABLE_ERROR);
    }
}
