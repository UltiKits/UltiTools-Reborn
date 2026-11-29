package com.ultikits.ultitools.testkit.server;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/** A standalone Java executable jar; no server, Bukkit, or network dependencies. */
public final class FakePaper {
    private FakePaper() {
    }

    public static void main(String[] args) throws Exception {
        boolean patchOnly = Boolean.getBoolean("paperclip.patchonly");
        prepareBundle(patchOnly);
        if (!patchOnly) {
            runServer(args);
        }
    }

    private static void prepareBundle(boolean patchOnly) throws Exception {
        Path bundle = Path.of(System.getProperty("bundlerRepoDir", ""));
        Files.createDirectories(bundle);
        Path bundledJar = bundle.resolve("fixture-bundled.jar");
        boolean needsBundle = Files.notExists(bundledJar);
        if (patchOnly || needsBundle) {
            Files.writeString(bundle.resolve("bundle-steps.txt"), patchOnly ? "patch-only\n" : "server\n", CREATE, APPEND);
        }
        if (needsBundle) {
            Files.createFile(bundledJar);
        }
    }

    private static void runServer(String[] args) throws Exception {
        Files.writeString(Path.of("paper.pid"), Long.toString(ProcessHandle.current().pid()));
        if (!Boolean.getBoolean("com.mojang.eula.agree") || !Arrays.equals(args, new String[]{"--nogui"})) {
            throw new IllegalStateException("Unexpected server launch arguments");
        }
        Path scenario = Path.of("fixture-mode.txt");
        String mode = Files.exists(scenario) ? Files.readString(scenario) : "normal";
        if (mode.equals("exit")) {
            System.err.println("Fixture startup failure");
            System.exit(23);
        }
        // A matching substring is not a readiness line.
        System.out.println("[10:00:00 INFO]: Not Done (still starting)");
        if (mode.equals("timeout")) {
            Thread.sleep(Long.MAX_VALUE);
        }
        System.err.println("[10:00:01 INFO]: Done (0.1s)! For help, type \"help\"");
        awaitStop(mode);
    }

    private static void awaitStop(String mode) throws Exception {
        try (var console = new BufferedReader(new InputStreamReader(System.in))) {
            if (!"stop".equals(console.readLine())) {
                throw new IllegalStateException("Paper did not receive a stop command");
            }
            Files.writeString(Path.of("stop-received.txt"), "stop");
            if (mode.equals("ignore-stop")) {
                Thread.sleep(Long.MAX_VALUE);
            }
            System.out.println("Fixture stopped");
        }
    }
}
