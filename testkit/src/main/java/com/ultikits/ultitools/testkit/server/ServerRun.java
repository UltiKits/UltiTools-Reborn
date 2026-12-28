package com.ultikits.ultitools.testkit.server;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/** Class-scoped JUnit resource. The Store still closes it if the normal callback cannot. */
final class ServerRun implements AutoCloseable {
    private static final Gson JSON = new Gson();
    private final Path directory;
    private RealServer server;
    private Duration stopTimeout;
    private Long startupMillis;
    private Long shutdownMillis;
    private ServerDiagnostic.Failure reportFailure;

    private ServerRun(Path directory) {
        this.directory = directory;
    }

    static ServerRun create(Path projectDirectory, Class<?> testClass) {
        Path classDirectory = projectDirectory.resolve("target/ultitools-server").resolve(testClass.getName());
        try {
            Files.createDirectories(classDirectory);
            return new ServerRun(Files.createTempDirectory(classDirectory, "run-"));
        } catch (IOException failure) {
            throw ServerDiagnostic.REPORT.failure("Could not create the server test directory " + classDirectory, failure);
        }
    }

    void start(Path project, Class<?> testClass, UltiToolsServerExtension.Starter starter, Duration startup,
               Duration shutdown, int probeTimeoutSeconds, Path paperCacheDirectory) {
        stopTimeout = shutdown;
        long start = System.nanoTime();
        try {
            server = starter.start(project, directory, testClass, startup, probeTimeoutSeconds, paperCacheDirectory);
            server.shutdownTimeout(shutdown);
        } finally {
            startupMillis = elapsedMillis(start);
        }
    }

    @Override
    public void close() {
        RealServer running = server;
        if (running != null) {
            server = null;
            long stop = System.nanoTime();
            try {
                running.stop(stopTimeout);
            } finally {
                shutdownMillis = elapsedMillis(stop);
            }
        }
    }

    private static long elapsedMillis(long start) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    Path directory() {
        return directory;
    }

    RealServer server() {
        return server;
    }

    long startupMillis() {
        return startupMillis;
    }

    long shutdownMillis() {
        return shutdownMillis;
    }

    synchronized void recordTest(ExtensionContext context, String status, String message) {
        try {
            write(context, "test", status, message);
        } catch (ServerDiagnostic.Failure failure) {
            // JUnit does not propagate TestWatcher failures. Surface a report write error in AfterAll.
            if (reportFailure == null) {
                reportFailure = failure;
            }
        }
    }

    synchronized void requireTestResultsWritten() {
        if (reportFailure != null) {
            throw reportFailure;
        }
    }

    synchronized void lifecycle(ExtensionContext context, String status, String message) {
        write(context, "lifecycle", status, message);
    }

    void recordFailure(ExtensionContext context, Throwable failure) {
        try {
            lifecycle(context, "failed", failure.toString());
        } catch (ServerDiagnostic.Failure reportError) {
            failure.addSuppressed(reportError);
        }
    }

    private void write(ExtensionContext context, String type, String status, String message) {
        var result = new JsonObject();
        result.addProperty("type", type);
        result.addProperty("id", context.getUniqueId());
        result.addProperty("displayName", context.getDisplayName());
        result.addProperty("status", status);
        if (message != null) {
            result.addProperty("message", message);
        }
        if ("lifecycle".equals(type)) {
            if (startupMillis != null) {
                result.addProperty("startupMillis", startupMillis);
            }
            if (shutdownMillis != null) {
                result.addProperty("shutdownMillis", shutdownMillis);
            }
        }
        Path path = directory.resolve("results.jsonl");
        try {
            Files.writeString(path, JSON.toJson(result) + "\n", CREATE, APPEND);
        } catch (IOException failure) {
            throw ServerDiagnostic.REPORT.failure("Could not write the server test result to " + path, failure);
        }
    }
}
