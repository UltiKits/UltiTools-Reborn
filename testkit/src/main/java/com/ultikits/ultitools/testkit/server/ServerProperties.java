package com.ultikits.ultitools.testkit.server;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;

final class ServerProperties {
    static final String REQUIRE_SERVER_TESTS = "ultitools.test.requireServerTests";
    private static final String PROBE_TIMEOUT = "ultitools.test.probeTimeoutSeconds";
    private static final String PAPER_JVM_ARGS = "ultitools.test.paperJvmArgs";
    private static final String PAPER_CACHE_DIRECTORY = "ultitools.test.paperCacheDirectory";

    private ServerProperties() {
    }

    static List<String> paperJvmArgs() {
        String args = System.getProperty(PAPER_JVM_ARGS, "").strip();
        return args.isEmpty() ? List.of() : List.of(args.split("\\s+"));
    }

    static int probeTimeoutSeconds() {
        return positiveSeconds(PROBE_TIMEOUT, 10);
    }

    static Path paperCacheDirectory() {
        String path = System.getProperty(PAPER_CACHE_DIRECTORY);
        try {
            return path == null || path.isBlank()
                    ? Path.of(System.getProperty("user.home"), ".cache", "ultitools-testkit", "paper")
                    : Path.of(path);
        } catch (InvalidPathException invalid) {
            throw ServerDiagnostic.CONFIGURATION.failure(PAPER_CACHE_DIRECTORY + " must be a valid directory path.", invalid);
        }
    }

    static int positiveSeconds(String property, int fallback) {
        try {
            int value = Integer.parseInt(System.getProperty(property, Integer.toString(fallback)));
            if (value > 0) {
                return value;
            }
        } catch (NumberFormatException invalid) {
            throw invalidSeconds(property, invalid);
        }
        throw invalidSeconds(property, null);
    }

    private static ServerDiagnostic.Failure invalidSeconds(String property, NumberFormatException cause) {
        return ServerDiagnostic.CONFIGURATION.failure(property + " must be a positive integer number of seconds.", cause);
    }
}
