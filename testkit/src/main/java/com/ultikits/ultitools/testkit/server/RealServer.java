package com.ultikits.ultitools.testkit.server;

import org.jetbrains.annotations.ApiStatus;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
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

    private RealServer(Path directory, Path consoleLog, ServerProcess process) {
        this.directory = directory;
        this.consoleLog = consoleLog;
        this.process = process;
    }

    // The extension calls this only after an explicit EULA opt-in.
    static RealServer start(Path directory, ServerArtifacts artifacts, Path paper, Duration timeout) {
        try {
            Path plugins = Files.createDirectories(directory.resolve("plugins/UltiTools/plugins"));
            Files.copy(artifacts.framework(), directory.resolve("plugins/UltiTools-API.jar"));
            Files.copy(artifacts.module(), plugins.resolve(artifacts.module().getFileName()));
            // Only write a new file in the isolated test directory. Never change an existing configuration.
            Files.writeString(directory.resolve("server.properties"), "server-ip=127.0.0.1\nserver-port=0\n", CREATE_NEW, WRITE);
        } catch (IOException failure) {
            throw ServerDiagnostic.SERVER_IO.failure("Could not stage a new test server in " + directory, failure);
        }
        Path log = directory.resolve("console.log");
        List<String> command = javaCommand("-Dcom.mojang.eula.agree=true", "-Dterminal.jline=false",
                "-Dterminal.ansi=false", "-DbundlerRepoDir=" + PaperDownload.bundleDirectory(paper),
                "-jar", paper.toAbsolutePath().toString(), "--nogui");
        // nosemgrep: java.lang.security.audit.command-injection-process-builder.command-injection-process-builder -- The bundle path is one JVM argument, not shell input.
        var builder = new ProcessBuilder(command);
        builder.directory(directory.toFile());
        return new RealServer(directory, log, ServerProcess.start(builder, log, timeout));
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

    long pid() {
        return process.pid();
    }

    void stop(Duration timeout) {
        process.stop(timeout);
    }
}
