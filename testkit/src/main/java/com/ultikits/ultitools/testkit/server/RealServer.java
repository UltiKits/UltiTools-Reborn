package com.ultikits.ultitools.testkit.server;

import org.jetbrains.annotations.ApiStatus;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * A handle to the headless Paper instance owned by {@link UltiToolsServerTest}.
 * The Paperclip bundle is shared across runs, but the server directory and framework runtime libraries
 * are not. Even with a warm bundle, the server must reach Paper's configured Maven Central mirror.
 */
@ApiStatus.Experimental
public final class RealServer {
    private final Path directory;
    private final Path consoleLog;
    private final ServerProcess process;
    private final List<String> allowedErrors;
    private final ServerArtifacts artifacts;

    private RealServer(Path directory, Path consoleLog, ServerProcess process, List<String> allowedErrors,
                       ServerArtifacts artifacts) {
        this.directory = directory;
        this.consoleLog = consoleLog;
        this.process = process;
        this.allowedErrors = allowedErrors;
        this.artifacts = artifacts;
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
        return new RealServer(directory, log, ServerProcess.start(builder, log, timeout, probeTimeoutSeconds), rules, artifacts);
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

    /** Combined Paper stdout and stderr, saved in the run directory. */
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

    /** Asserts that no unallowed error has appeared since launch; uses the annotation's allow-list. */
    public void assertNoErrors() {
        assertNoErrors(new String[0]);
    }

    /**
     * Checks console output observed since launch for ERROR/SEVERE entries and Java exception stack traces.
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
        long barrierLine = logBarrier(rules);
        try {
            List<String> findings = ServerLogErrors.find(consoleLog, barrierLine, rules);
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

    void stop(Duration timeout) {
        process.stop(timeout);
    }
}
