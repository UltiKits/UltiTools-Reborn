package com.ultikits.ultitools.testkit.server;

import org.jetbrains.annotations.ApiStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * A handle to the headless Paper instance owned by {@link UltiToolsServerTest}.
 * The Paperclip bundle is shared across runs, but the server directory and framework runtime libraries
 * are not. Even with a warm bundle, the server must reach Paper's configured Maven Central mirror.
 *
 * <p>As of 7.14.0, a test can stop or kill the server and start it again. All tests of a class share it, so start it
 * again before the test ends, and do not run the tests of such a class in parallel.
 */
@ApiStatus.Experimental
public final class RealServer {
    private static final String NOT_STARTED = "did not start";
    private final Path directory;
    private final Path consoleLog;
    private final Supplier<ServerProcess> launcher;
    private final List<String> allowedErrors;
    private final ServerArtifacts artifacts;
    private Duration shutdownTimeout = Duration.ofSeconds(30);
    private volatile ServerProcess process;
    /** Counts up with every start, so that a test player can tell whether its server is gone. */
    private volatile int launch = 1;
    /** How the server ended, for the transcript; null while it is meant to run. */
    private volatile String ended;
    /** Why the last start or stop failed, or null. */
    private volatile RuntimeException failure;

    private RealServer(Path directory, Path consoleLog, Supplier<ServerProcess> launcher, List<String> allowedErrors,
                       ServerArtifacts artifacts) {
        this.directory = directory;
        this.consoleLog = consoleLog;
        this.launcher = launcher;
        this.allowedErrors = allowedErrors;
        this.artifacts = artifacts;
        this.process = launcher.get();
    }

    // The extension calls this only after an explicit EULA opt-in.
    static RealServer start(Path directory, ServerArtifacts artifacts, Path paper, Duration timeout) {
        return start(directory, artifacts, paper, timeout, List.of(), ServerProperties.probeTimeoutSeconds(), ServerSeed.NONE);
    }

    static RealServer start(Path directory, ServerArtifacts artifacts, Path paper, Duration timeout,
                            List<String> allowedErrors, int probeTimeoutSeconds, ServerSeed seed) {
        List<String> rules = List.copyOf(allowedErrors);
        rules.forEach(RealServer::requireAllowedError);
        stage(directory, artifacts, seed);
        Path log = directory.resolve("console.log");
        List<String> command = javaCommand("-Dcom.mojang.eula.agree=true", "-Dterminal.jline=false",
                "-Dterminal.ansi=false", "-DbundlerRepoDir=" + PaperDownload.bundleDirectory(paper),
                "-jar", paper.toAbsolutePath().toString(), "--nogui");
        command.addAll(1, ServerProperties.paperJvmArgs());
        // nosemgrep: java.lang.security.audit.command-injection-process-builder.command-injection-process-builder -- The test runner supplies JVM arguments; no shell interprets them.
        var builder = new ProcessBuilder(command);
        builder.directory(directory.toFile());
        return new RealServer(directory, log, () -> ServerProcess.start(builder, log, timeout, probeTimeoutSeconds),
                rules, artifacts);
    }

    static void stage(Path directory, ServerArtifacts artifacts, ServerSeed seed) {
        try {
            seed.copyTo(directory);
            Path plugins = Files.createDirectories(directory.resolve("plugins"));
            Files.copy(artifacts.framework(), plugins.resolve(ServerArtifacts.FRAMEWORK_JAR_NAME));
            artifacts.stageProject(plugins);
            ProbeJar.write(plugins);
            artifacts.stageAdditional(plugins);
            // Only write a new file in the isolated test directory. Never change an existing configuration.
            // Later lines win: the seed can change the default, but not the address and port.
            try (var properties = Files.newOutputStream(directory.resolve("server.properties"), CREATE_NEW, WRITE)) {
                // Paper 26.3 turns the whitelist on by default, which would refuse every test player.
                properties.write("white-list=false\n".getBytes(StandardCharsets.UTF_8));
                seed.writeServerProperties(properties);
                properties.write("server-ip=127.0.0.1\nserver-port=0\n".getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException failure) {
            throw ServerDiagnostic.SERVER_IO.failure("Could not stage a new test server in " + directory, failure);
        }
    }

    static List<String> javaCommand(String... arguments) {
        Path bin = Path.of(System.getProperty("java.home"), "bin");
        Path executable = bin.resolve("java");
        if (!Files.isExecutable(executable)) {
            executable = bin.resolve("java.exe");
        }
        var command = new java.util.ArrayList<String>(arguments.length + 1);
        command.add(executable.toString());
        command.addAll(List.of(arguments));
        return command;
    }

    /** The working directory of this class's isolated server run. */
    public Path directory() {
        return directory;
    }

    /** Combined Paper stdout and stderr of every launch, saved in the run directory. */
    public Path consoleLog() {
        return consoleLog;
    }

    /** Asserts that UltiTools currently lists a loaded module with this exact descriptor name. */
    public void assertModuleLoaded(String name) {
        assertState("module", requireText(name, "Module name"), ServerDiagnostic.MODULE_NOT_LOADED,
                "UltiTools does not list a loaded module named '" + name + "'.");
    }

    /**
     * Asserts that Paper currently has the staged external plugin enabled and that UltiTools reports it connected.
     * Uses the name in the packaged descriptor, not the JAR filename or a startup log line.
     *
     * @throws IllegalStateException if the test was not configured for an external plugin
     * @throws AssertionError if the plugin is missing, disabled, or not connected
     * @see UltiToolsServerTest#projectKind()
     */
    public void assertExternalPluginConnected() {
        if (artifacts.kind() != UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN) {
            throw ServerDiagnostic.CONFIGURATION.failure("assertExternalPluginConnected requires projectKind = EXTERNAL_PLUGIN.");
        }
        String externalPluginName = artifacts.externalPluginName();
        assertState("external-plugin", externalPluginName, ServerDiagnostic.EXTERNAL_NOT_CONNECTED,
                "Paper does not have '" + externalPluginName + "' enabled or UltiTools does not report it connected.");
    }

    /**
     * Asserts that Paper's current command tree contains this case-sensitive root label (aliases and
     * namespaces work). One optional leading slash is accepted.
     */
    public void assertCommandRegistered(String label) {
        String root = stripLeadingSlash(requireText(label, "Command label"), "Command label");
        assertState("command", root, ServerDiagnostic.COMMAND_NOT_REGISTERED,
                "Paper has no registered root command label '" + root + "'.");
    }

    /**
     * Stops the server like an operator and returns once it exited. Paper disables the plugins before it removes the
     * players, so plugins receive no quit event for players who are still online. Exceptions from {@code onDisable}
     * or {@code onUnregister} are only logged; call {@link #assertNoErrors()} afterwards to find them.
     *
     * @throws IllegalStateException if the server is not running, does not exit within
     *         {@link UltiToolsServerTest#shutdownTimeoutSeconds()} or exits with a failure code
     * @since 7.14.0
     */
    public synchronized void stop() {
        requireRunning();
        stop(shutdownTimeout);
    }

    /**
     * Ends the server process at once, as a crash does: no plugin is disabled and nothing is saved. This is not a
     * power failure: files the process had already written stay written. Paper's last log lines can be missing, so
     * call {@link #assertNoErrors()} first to find errors logged before the kill.
     * {@link #console} does not wait for asynchronous commands, so their work may not be stored yet.
     *
     * @throws IllegalStateException if the server is not running or had already exited
     * @since 7.14.0
     */
    public synchronized void kill() {
        requireRunning();
        end("was killed", process::kill);
    }

    /**
     * Starts the server again in the same directory and returns once it is ready. No file is installed or reset, so
     * changes made while it was stopped take effect. Players have to {@link #join} again. A server that exited on
     * its own can be started too, for example after a test command called {@code Runtime.getRuntime().halt(1)}.
     * After a failed start, calls that need the server fail at once with that failure as their cause, until another
     * {@code start()} succeeds.
     *
     * @throws IllegalStateException if the server is still running or does not become ready within
     *         {@link UltiToolsServerTest#startupTimeoutSeconds()}
     * @since 7.14.0
     */
    public synchronized void start() {
        if (ended == null) {
            if (!process.hasExited()) {
                throw ServerDiagnostic.NOT_RUNNING.failureWithFix("start() was called while the test server is running.",
                        "Call stop() or kill() first, or use restart().");
            }
            ended = "exited on its own (exit code " + process.exitCode() + ")";
        }
        launch++;
        RuntimeException failed;
        try {
            process.release();
            Files.writeString(consoleLog, "----- UltiTools test kit: server " + ended + "; starting it again -----"
                    + System.lineSeparator(), CREATE, APPEND);
            process = launcher.get();
            failure = null;
            ended = null;
            return;
        } catch (IOException unwritable) {
            failed = ServerDiagnostic.SERVER_IO.failure("Could not write to " + consoleLog, unwritable);
        } catch (RuntimeException startFailure) {
            failed = startFailure;
        }
        failure = failed;
        ended = NOT_STARTED;
        throw failed;
    }

    /**
     * Calls {@link #stop()} and then {@link #start()}. The server stays stopped if {@code stop()} fails.
     *
     * @throws IllegalStateException if either fails
     * @since 7.14.0
     */
    public synchronized void restart() {
        stop();
        start();
    }

    private void requireRunning() {
        if (ended != null) {
            Throwable cause = failure;
            String reason = cause == null ? "the test stopped it."
                    : NOT_STARTED.equals(ended) ? "the last start() failed." : "stopping it failed.";
            throw ServerDiagnostic.NOT_RUNNING.failure("The test server is not running: " + reason, cause);
        }
    }

    /**
     * Asserts that no unallowed error has appeared since the first launch, shutdowns included; uses the annotation's
     * allow-list. As of 7.14.0 it also works while the server is stopped.
     * See {@link #assertNoErrors(String...)} for the Paper shutdown exception added in 7.15.0.
     */
    public void assertNoErrors() {
        assertNoErrors(new String[0]);
    }

    /**
     * Checks console output observed since the first launch for ERROR/SEVERE entries and Java exception stack traces.
     * Since 7.15.0 both overloads ignore Paper's off-thread POI chunk check and its task failure during
     * shutdown only when all frames are recognized server or JDK frames. Plugin frames still count.
     * Additional entries apply only to this call. Both lists match non-blank, case-sensitive literal substrings
     * of an entry's opening line. An unprefixed throwable and its stack frames immediately following a
     * prefixed message (including WARN or INFO) belong to that message's entry. A match permits the whole
     * entry; a substring found only in the attached throwable or frames does not match. The transcript is not modified.
     * If the probe cannot provide a log barrier, the assertion fails with the probe diagnostic and includes
     * any unallowed errors already visible in the transcript.
     */
    public void assertNoErrors(String... additionalAllowedErrors) {
        var rules = new ArrayList<>(allowedErrors);
        for (String rule : additionalAllowedErrors) {
            rules.add(requireAllowedError(rule));
        }
        try {
            // A stopped server has written its last line and cannot answer the probe.
            List<String> findings = ended == null ? ServerLogErrors.find(consoleLog, logBarrier(rules), rules)
                    : ServerLogErrors.findToEnd(consoleLog, rules);
            if (!findings.isEmpty()) {
                throw new AssertionError(ServerDiagnostic.LOG_ERRORS.message("Paper logged errors; log: " + consoleLog
                        + "\nFirst unallowed entries:\n" + String.join("\n", findings)));
            }
        } catch (IOException failure) {
            throw ServerDiagnostic.SERVER_IO.failure("Could not read Paper's console log: " + consoleLog, failure);
        }
    }

    private long logBarrier(List<String> rules) {
        try {
            var barrier = query("barrier", "", ServerDiagnostic.PROBE);
            if (!decode(barrier).isEmpty()) {
                throw ServerDiagnostic.PROBE.failure("Invalid log barrier reply; log: " + consoleLog);
            }
            return barrier.lineNumber();
        } catch (ServerDiagnostic.Failure probeFailure) {
            List<String> findings;
            try {
                findings = ServerLogErrors.findToEnd(consoleLog, rules);
            } catch (IOException logFailure) {
                probeFailure.addSuppressed(logFailure);
                throw probeFailure;
            }
            if (!findings.isEmpty()) {
                throw probeFailure.withDetails("First unallowed entries already in console.log:\n" + String.join("\n", findings));
            }
            throw probeFailure;
        }
    }

    /**
     * Runs a command with Paper's privileged console-feedback sender and returns its synchronous plain-text
     * replies joined by newlines (empty if none). An optional leading slash is accepted. Unrelated logs,
     * broadcasts, and asynchronous replies are not captured. This sender is not the physical stdin console
     * instance; commands that explicitly require that instance are outside this method's scope.
     * If dispatch throws a runtime exception, the probe reports a command diagnostic instead of returning feedback.
     * Console feedback does not establish what a player would see for invalid command syntax.
     * A probe timeout stops waiting for feedback but does not cancel the command.
     */
    public String console(String command) {
        String line = stripLeadingSlash(requireText(command, "Console command").strip(), "Console command");
        return decode(query("console", line, ServerDiagnostic.CONSOLE_COMMAND));
    }

    /**
     * Joins a test player and returns once it is in the world and has received its command tree.
     *
     * <p>The player uses the server's in-memory connection: login events, commands, clicks and disconnects take the
     * same path as a network client's, but encryption, compression, account verification and rendering are not
     * covered. The server treats it as an offline-mode player, so its UUID is derived from the name, and its address
     * is the loopback address. It does not move, acknowledge teleports or answer resource pack requests.
     *
     * <p>Test players use Paper's internal classes. After a framework release moves to another Paper version,
     * {@code join} may return one release later than the rest of the real-server test kit; until then it fails with a
     * list of the missing server members. Tests that do not call it are unaffected.
     *
     * @param name 1 to 16 letters, digits or underscores; must not be online yet
     * @throws IllegalStateException if the player cannot join, for example because a login listener refuses it
     * @since 7.10.0
     */
    public TestPlayer join(String name) {
        return TestPlayer.join(this, name);
    }

    String playerOperation(String operation, String value) {
        return decode(query("player-" + operation, value, ServerDiagnostic.PLAYER));
    }

    static String stripLeadingSlash(String text, String label) {
        return text.startsWith("/") ? requireText(text.substring(1), label) : text;
    }

    private void assertState(String operation, String value, ServerDiagnostic diagnostic, String absent) {
        String result = decode(query(operation, value, ServerDiagnostic.PROBE));
        if (result.equals("false")) {
            throw new AssertionError(diagnostic.message(absent + " Log: " + consoleLog));
        }
        if (!result.equals("true")) {
            throw ServerDiagnostic.PROBE.failure("Invalid " + operation + " reply; log: " + consoleLog);
        }
    }

    private ServerProcess.ProbeReply query(String operation, String value, ServerDiagnostic rejected) {
        requireRunning();
        var reply = process.query(operation, value);
        if (!reply.ok()) {
            throw rejected.failure("Paper probe rejected " + operation + ": " + decode(reply) + "; log: " + consoleLog);
        }
        return reply;
    }

    private String decode(ServerProcess.ProbeReply reply) {
        try {
            return reply.decoded();
        } catch (IllegalArgumentException failure) {
            throw ServerDiagnostic.PROBE.failure("Invalid probe payload; log: " + consoleLog, failure);
        }
    }

    private static String requireAllowedError(String text) {
        return requireText(text, "Allowed error substring");
    }

    static String requireText(String text, String label) {
        if (text == null || text.isBlank() || text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) {
            throw ServerDiagnostic.CONFIGURATION.failure(label + " must not be blank or contain a line break.");
        }
        return text;
    }

    long pid() {
        return process.pid();
    }

    /** The number of the running launch, or 0 while the server is stopped. */
    int launch() {
        return ended == null ? launch : 0;
    }

    void shutdownTimeout(Duration timeout) {
        shutdownTimeout = timeout;
    }

    /** Does nothing if the test already stopped the server. */
    synchronized void stop(Duration timeout) {
        if (ended == null) {
            end("was stopped", () -> process.stop(timeout));
        }
    }

    private void end(String how, Runnable action) {
        ended = how;
        try {
            action.run();
        } catch (RuntimeException stopFailure) {
            failure = stopFailure;
            throw stopFailure;
        }
    }

    boolean hasExited() {
        return process.hasExited();
    }
}
