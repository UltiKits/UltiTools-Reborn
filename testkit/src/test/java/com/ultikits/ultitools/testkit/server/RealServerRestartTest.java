package com.ultikits.ultitools.testkit.server;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stops, kills and starts a fake Paper child again; the real one is covered by the restart server tests. */
@Timeout(60)
class RealServerRestartTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final String LAUNCHED = "Not Done (still starting)";

    @TempDir
    Path temporary;

    private RealServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(TIMEOUT);
            ServerFixtures.assertStopped(server.pid());
        }
    }

    @Test
    void restartKeepsTheDirectoryAndContinuesTheTranscript() throws IOException {
        launch("normal");
        long firstPid = server.pid();
        Path properties = server.directory().resolve("server.properties");
        Files.writeString(properties, "motd=changed by the test\n");

        server.restart();

        assertThat(server.pid()).isNotEqualTo(firstPid);
        ServerFixtures.assertStopped(firstPid);
        assertThat(properties).hasContent("motd=changed by the test");
        assertThat(server.console("echo again")).isEqualTo("again\nsecond line");
        assertThat(server.consoleLog()).content().containsSubsequence(LAUNCHED, "Fixture stopped",
                "Fixture shutdown hook ran", "server was stopped; starting it again", LAUNCHED, "Done (");
        server.assertNoErrors();
    }

    @Test
    void errorsOfAStopAreFoundWhileStoppedAndAfterTheNextStart() throws IOException {
        launch("error-on-stop");
        server.assertNoErrors();

        server.stop();
        assertLogError("Fixture failed while disabling");
        server.assertNoErrors("Fixture failed while disabling");

        mode("normal");
        server.start();
        assertLogError("Fixture failed while disabling");
    }

    @Test
    void errorsOfALaterStartAreFoundAfterALongCleanTranscript() throws IOException {
        launch("chatty");
        server.assertNoErrors();
        mode("late-error");

        server.restart();

        // The error is printed right after the readiness line; a reply arrives behind it.
        server.console("silent");
        assertLogError("Fixture failed right after readiness");
    }

    @Test
    void killGivesTheProcessNoChanceToCleanUpAndKeepsWhatItPrinted() throws IOException {
        launch("normal");
        long firstPid = server.pid();
        server.console("partial");

        server.kill();

        ServerFixtures.assertStopped(firstPid);
        assertThat(server.directory().resolve("stop-received.txt")).doesNotExist();
        assertThat(server.consoleLog()).content().doesNotContain("Fixture stopped", "Fixture shutdown hook ran");
        assertThat(Files.readAllLines(server.consoleLog())).last().isEqualTo("half a line");
        server.assertNoErrors();

        server.start();
        assertThat(Files.readAllLines(server.consoleLog())).containsSubsequence("half a line",
                "----- UltiTools test kit: server was killed; starting it again -----");
        assertThat(server.console("silent")).isEmpty();
        server.assertNoErrors();
    }

    @Test
    void readinessOfAnEarlierLaunchDoesNotCount() throws IOException {
        launch("normal", Duration.ofSeconds(5));
        mode("timeout");
        assertThatThrownBy(server::restart).hasMessageContaining("ULTI-TEST-SERVER-007");
        ServerFixtures.assertStopped(server.pid());
    }

    @Test
    void aFailedStartIsNamedAtOnceUntilAnotherSucceeds() throws IOException {
        launch("normal");
        server.stop();
        mode("exit");
        assertThatThrownBy(server::start).hasMessageContainingAll("ULTI-TEST-SERVER-008", "exit code 23");

        long before = System.nanoTime();
        assertThatThrownBy(() -> server.console("silent")).isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-029", "the last start() failed")
                .cause().hasMessageContaining("exit code 23");
        assertThat(Duration.ofNanos(System.nanoTime() - before)).isLessThan(Duration.ofSeconds(1));

        mode("normal");
        server.start();
        assertThat(server.console("silent")).isEmpty();
        server.stop();
        assertNotRunning(() -> server.console("silent"), "the test stopped it");
    }

    @Test
    void callsThatDoNotFitTheStateFailAtOnce() throws IOException {
        launch("normal");
        assertNotRunning(server::start, "start() was called while the test server is running");
        assertThat(server.console("silent")).isEmpty();

        server.stop();

        for (ThrowingCallable call : List.<ThrowingCallable>of(() -> server.console("silent"), () -> server.join("Alex"),
                () -> server.assertModuleLoaded("Fixture Module"), server::stop, server::kill, server::restart)) {
            assertNotRunning(call, "the test stopped it");
        }
        server.assertNoErrors();
    }

    @Test
    void aServerThatCrashedItselfCanBeStartedAgain() throws IOException {
        launch("normal");
        TestPlayer player = server.join("Alex");
        assertThatThrownBy(() -> server.console("halt")).hasMessageContaining("ULTI-TEST-SERVER-016");
        player.disconnect();
        server.start();
        assertThat(server.consoleLog()).content().contains("server exited on its own (exit code 1); starting it again");

        assertThatThrownBy(() -> server.console("halt")).hasMessageContaining("ULTI-TEST-SERVER-016");
        assertThatThrownBy(server::kill).hasMessageContainingAll("ULTI-TEST-SERVER-008", "before kill was requested",
                "exit code 1");
        server.start();

        assertThatThrownBy(() -> server.console("halt")).hasMessageContaining("ULTI-TEST-SERVER-016");
        assertThatThrownBy(server::restart).hasMessageContainingAll("ULTI-TEST-SERVER-008", "before stop was requested",
                "How to fix: If a test command ended the server on purpose, call start() next.");
        assertStoppingFailed("before stop was requested");
        server.start();
        server.assertNoErrors();
    }

    @Test
    void aFailedStopLeavesAServerThatCanBeStartedAgain() throws IOException {
        launch("exit-on-stop");
        assertThatThrownBy(server::stop).hasMessageContainingAll("ULTI-TEST-SERVER-008", "exit code 70");
        mode("ignore-stop");
        server.start();
        server.shutdownTimeout(Duration.ofMillis(500));
        assertThatThrownBy(server::stop).hasMessageContainingAll("ULTI-TEST-SERVER-009", "PT0.5S");
        assertStoppingFailed("PT0.5S");
        ServerFixtures.assertStopped(server.pid());
        mode("normal");
        server.start();
        assertThat(server.console("silent")).isEmpty();
    }

    @Test
    void theClassTimeoutAppliesToStopsRequestedByATest() {
        var run = ServerRun.create(temporary, RealServerRestartTest.class);
        run.start(temporary, RealServerRestartTest.class, (project, directory, type, startup, probe, cache) -> {
            assertThatCode(() -> launch("ignore-stop")).doesNotThrowAnyException();
            return server;
        }, TIMEOUT, Duration.ofSeconds(1), 10, temporary);
        assertThatThrownBy(server::stop).hasMessageContainingAll("ULTI-TEST-SERVER-009", "PT1S");
        run.close();
    }

    @Test
    void aPlayerDoesNotOutliveTheServerItJoined() throws IOException {
        launch("normal");
        TestPlayer before = server.join("Alex");
        server.stop();
        assertStale(() -> before.command("shop"));
        before.disconnect();

        server.start();
        TestPlayer after = server.join("Alex");

        assertStale(() -> before.command("shop"));
        assertStale(() -> before.offersCommand("fixture"));
        assertStale(() -> before.click(1));
        assertStale(() -> before.clickAndDisconnect(1));
        assertStale(() -> before.awaitScreen("Shop: page 1"));
        before.disconnect();
        assertThat(server.consoleLog()).content().doesNotContain("player-leave Alex", "player-command");
        after.command("shop");
        after.disconnect();
        assertThat(server.consoleLog()).content().containsSubsequence("player-command Alex shop", "player-leave Alex");
    }

    private static void assertStale(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(IllegalStateException.class).hasMessageContainingAll(
                "ULTI-TEST-SERVER-025", "Alex joined before the server stopped. Join again after start().");
    }

    private void assertStoppingFailed(String reason) {
        assertThatThrownBy(() -> server.console("silent")).isInstanceOf(IllegalStateException.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-029", "stopping it failed").cause().hasMessageContaining(reason);
    }

    private static void assertNotRunning(ThrowingCallable call, String reason) {
        assertThatThrownBy(call).isInstanceOf(IllegalStateException.class).hasNoCause()
                .hasMessageContainingAll("ULTI-TEST-SERVER-029", reason);
    }

    private void assertLogError(String message) {
        assertThatThrownBy(server::assertNoErrors).isInstanceOf(AssertionError.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-015", message);
    }

    private void launch(String mode) throws IOException {
        launch(mode, TIMEOUT);
    }

    private void launch(String mode, Duration startup) throws IOException {
        Files.createDirectories(temporary.resolve("run"));
        mode(mode);
        server = RealServer.start(temporary.resolve("run"), ServerFixtures.artifacts(temporary.resolve("fixtures")),
                ServerFixtures.paperJar(temporary.resolve("fake-paper.jar")), startup);
        server.shutdownTimeout(TIMEOUT);
    }

    private void mode(String mode) throws IOException {
        Files.writeString(temporary.resolve("run/fixture-mode.txt"), mode);
    }
}
