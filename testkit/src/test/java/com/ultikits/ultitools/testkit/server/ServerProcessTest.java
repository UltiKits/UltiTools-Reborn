package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Timeout(30)
class ServerProcessTest {
    private static final Duration NORMAL = Duration.ofSeconds(8);

    @TempDir
    Path temporary;

    @Test
    void readinessStagesBothArtifactsAndStopReapsTheChild() throws Exception {
        var fixture = Fixture.create(temporary, "normal");
        RealServer server = fixture.start(NORMAL);
        try {
            assertThat(server.directory()).isEqualTo(fixture.work());
            assertThat(server.consoleLog()).content().contains("[10:00:01 INFO]: Done (");
            assertThat(server.directory().resolve("plugins/UltiTools-API.jar")).hasSameBinaryContentAs(fixture.artifacts().framework());
            assertThat(server.directory().resolve("plugins/UltiTools/plugins/example-module.jar"))
                    .hasSameBinaryContentAs(fixture.artifacts().project());
            assertThat(server.directory().resolve("server.properties")).hasContent("white-list=false\nserver-ip=127.0.0.1\nserver-port=0");
            assertThat(server.directory().resolve("eula.txt")).doesNotExist();
        } finally {
            server.stop(NORMAL);
        }
        assertThat(server.directory().resolve("stop-received.txt")).hasContent("stop");
        assertThat(server.consoleLog()).content().contains("Fixture stopped");
        ServerFixtures.assertStopped(server.pid());
    }

    @Test
    void readinessTimeoutIgnoresAnUnanchoredMarkerAndKillsTheChild() throws Exception {
        var fixture = Fixture.create(temporary, "timeout");
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> fixture.start(Duration.ofSeconds(2)));
        assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.START_TIMEOUT);
        assertThat(fixture.work().resolve("console.log")).content().contains("Not Done (");
        ServerFixtures.assertStopped(ServerFixtures.awaitPid(fixture.work(), NORMAL));
    }

    @Test
    void abnormalExitReportsTheCodeAndPreservesConsoleOutput() throws Exception {
        var fixture = Fixture.create(temporary, "exit");
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> fixture.start(NORMAL));
        assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.EXIT);
        assertThat(failure).hasMessageContaining("exit code 23").hasMessageContaining("console.log");
        assertThat(fixture.work().resolve("console.log")).content().contains("Fixture startup failure");
        ServerFixtures.assertStopped(ServerFixtures.awaitPid(fixture.work(), NORMAL));
    }

    @Test
    void aLauncherThatOnlyWritesItsConfigurationIsStartedAgain() throws Exception {
        var fixture = Fixture.create(temporary, "configure-first");
        fixture.start(NORMAL).stop(NORMAL);
        assertThat(fixture.work().resolve("console.log")).content()
                .containsSubsequence("start the server again", "starting it again", "Done (", "Fixture stopped");
    }

    @Test
    void aServerThatEndsWhileLoadingIsNotStartedAgain() throws Exception {
        var fixture = Fixture.create(temporary, "exit-while-loading");
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> fixture.start(NORMAL));
        assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.EXIT);
        assertThat(fixture.work().resolve("console.log")).content().containsOnlyOnce("Fixture plugin ended the server");
    }

    @Test
    void stopTimeoutKillsTheChildEvenAfterItReceivesStop() throws Exception {
        var fixture = Fixture.create(temporary, "ignore-stop");
        RealServer server = fixture.start(NORMAL);
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> server.stop(Duration.ofMillis(500)));
        assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.STOP_TIMEOUT);
        assertThat(fixture.work().resolve("stop-received.txt")).hasContent("stop");
        ServerFixtures.assertStopped(server.pid());
    }

    @Test
    void interruptDuringStartupReapsTheProcessAndPreservesInterruptStatus() throws Exception {
        var fixture = Fixture.create(temporary, "timeout");
        var outcome = new CompletableFuture<InterruptedStart>();
        Thread starter = Thread.ofVirtual().start(() -> {
            try {
                fixture.start(NORMAL).stop(NORMAL);
                outcome.completeExceptionally(new AssertionError("Startup unexpectedly succeeded"));
            } catch (ServerDiagnostic.Failure failure) {
                outcome.complete(new InterruptedStart(failure.diagnostic(), Thread.currentThread().isInterrupted()));
            }
        });
        try {
            long pid = ServerFixtures.awaitPid(fixture.work(), NORMAL);
            starter.interrupt();
            assertThat(outcome.get(NORMAL.toSeconds(), TimeUnit.SECONDS))
                    .isEqualTo(new InterruptedStart(ServerDiagnostic.INTERRUPTED, true));
            ServerFixtures.assertStopped(pid);
        } finally {
            starter.interrupt();
            starter.join(NORMAL);
        }
    }

    @Test
    void interruptedShutdownReapsTheChildBeforeReturning() throws Exception {
        var fixture = Fixture.create(temporary, "ignore-stop");
        RealServer server = fixture.start(NORMAL);
        Thread.currentThread().interrupt();
        try {
            var failure = assertThrows(ServerDiagnostic.Failure.class, () -> server.stop(NORMAL));
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.INTERRUPTED);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            ServerFixtures.assertStopped(server.pid());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void stagingDoesNotOverwriteAnExistingConfiguration() throws Exception {
        var fixture = Fixture.create(temporary, "normal");
        Path existing = fixture.work().resolve("server.properties");
        Files.writeString(existing, "original contents\n");
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> fixture.start(NORMAL));
        assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.SERVER_IO);
        assertThat(existing).hasContent("original contents");
        assertThat(fixture.work().resolve("paper.pid")).doesNotExist();
    }

    @Test
    void jvmShutdownHookReapsPaperWhenJUnitNeverCallsTeardown() throws Exception {
        assertThat(reapedByTheShutdownHook("start").resolve("stop-received.txt")).doesNotExist();
    }

    @Test
    void jvmShutdownHookAlsoReapsARestartedPaper() throws Exception {
        assertThat(reapedByTheShutdownHook("restart").resolve("console.log")).content()
                .containsSubsequence("Done (", "Fixture stopped", "Done (");
    }

    private Path reapedByTheShutdownHook(String action) throws Exception {
        var fixture = Fixture.create(temporary, "normal");
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        var command = RealServer.javaCommand("-cp", classpath, AbandonedTestJvm.class.getName(),
                fixture.work().toString(), fixture.artifacts().framework().toString(), fixture.artifacts().project().toString(),
                fixture.paper().toString(), action);
        // nosemgrep: java.lang.security.audit.command-injection-process-builder.command-injection-process-builder -- The arguments are the test JVM executable, its class path and fixture paths, not shell input.
        Process owner = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(temporary.resolve("owner.log").toFile()).start();
        long paperPid = -1;
        try {
            paperPid = ServerFixtures.awaitPid(fixture.work(), NORMAL);
            assertThat(owner.waitFor(18, TimeUnit.SECONDS)).isTrue();
            assertThat(owner.exitValue()).as("owner log: %s", Files.readString(temporary.resolve("owner.log"))).isZero();
            assertThat(fixture.work().resolve("console.log")).content().contains("Done (");
            ServerFixtures.assertStopped(paperPid);
            // A restarted Paper wrote its own process ID.
            paperPid = ServerFixtures.awaitPid(fixture.work(), NORMAL);
            ServerFixtures.assertStopped(paperPid);
            return fixture.work();
        } finally {
            if (owner.isAlive()) {
                owner.descendants().forEach(ProcessHandle::destroyForcibly);
                owner.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            }
            if (paperPid > 0) {
                ProcessHandle.of(paperPid).ifPresent(ProcessHandle::destroyForcibly);
            }
        }
    }

    /** Exercises the JVM hook in a different test process that intentionally bypasses the JUnit lifecycle. */
    public static final class AbandonedTestJvm {
        public static void main(String[] args) {
            RealServer server = RealServer.start(Path.of(args[0]),
                    ServerFixtures.moduleArtifacts(Path.of(args[1]), Path.of(args[2])), Path.of(args[3]), NORMAL);
            if (args[4].equals("restart")) {
                server.restart();
            }
            System.exit(0);
        }
    }

    private record InterruptedStart(ServerDiagnostic diagnostic, boolean interrupted) {
    }

    private record Fixture(Path work, ServerArtifacts artifacts, Path paper) {
        static Fixture create(Path temporary, String mode) throws IOException {
            Path work = Files.createDirectory(temporary.resolve("isolated-run"));
            Files.writeString(work.resolve("fixture-mode.txt"), mode);
            return new Fixture(work, ServerFixtures.artifacts(temporary), ServerFixtures.paperJar(temporary.resolve("fake-paper.jar")));
        }

        RealServer start(Duration timeout) {
            return RealServer.start(work, artifacts, paper, timeout);
        }
    }
}
