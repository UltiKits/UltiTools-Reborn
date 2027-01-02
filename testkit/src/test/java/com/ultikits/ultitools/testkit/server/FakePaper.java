package com.ultikits.ultitools.testkit.server;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Base64;
import java.util.Queue;

import static java.nio.charset.StandardCharsets.UTF_8;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/** A standalone Java executable jar; no server, Bukkit, or network dependencies. */
public final class FakePaper {
    private static int alexPolls;
    private static int kickedPolls;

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
        // A crash runs no shutdown hooks; a polite termination would.
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.out.println("Fixture shutdown hook ran")));
        if (!Boolean.getBoolean("com.mojang.eula.agree") || !Arrays.equals(args, new String[]{"--nogui"})) {
            throw new IllegalStateException("Unexpected server launch arguments");
        }
        Path scenario = Path.of("fixture-mode.txt");
        String mode = Files.exists(scenario) ? Files.readString(scenario) : "normal";
        if (mode.equals("exit")) {
            System.err.println("Fixture startup failure");
            System.exit(23);
        }
        Path loaderConfig = Path.of("config/loader.yml");
        if (mode.equals("configure-first") && Files.notExists(loaderConfig)) {
            Files.createDirectories(loaderConfig.getParent());
            Files.writeString(loaderConfig, "fixture: true\n");
            System.out.println("Check the new configuration, then start the server again.");
            System.exit(0);
        }
        if (mode.equals("exit-while-loading")) {
            Files.createDirectories(Path.of("logs"));
            System.out.println("Fixture plugin ended the server");
            System.exit(0);
        }
        // A matching substring is not a readiness line.
        System.out.println("[10:00:00 INFO]: Not Done (still starting)");
        if (mode.equals("timeout")) {
            Thread.sleep(Long.MAX_VALUE);
        }
        if (mode.equals("jvm-options")) {
            System.out.println("Heap option: " + ManagementFactory.getRuntimeMXBean().getInputArguments().contains("-Xmx96m"));
            System.out.println("Fixture property: " + System.getProperty("fixture.option"));
        }
        if (mode.equals("no-probe")) {
            System.err.println("[10:00:00 ERROR]: probe did not load");
            System.err.println("[10:00:00 ERROR]: expected fixture noise");
        }
        if (mode.equals("tagged-traces")) {
            System.err.println("[10:00:00 INFO]: [STDERR]: java.lang.IllegalStateException: stderr fixture throwable");
            System.err.println("[10:00:00 INFO]: [STDERR]: \tat example.Fixture.run(Fixture.java:53)");
            System.err.println("[10:00:00 WARN]: [Fixture] java.lang.IllegalArgumentException: plugin fixture throwable");
            System.err.println("[10:00:00 WARN]: [Fixture] \tat example.Fixture.run(Fixture.java:54)");
        }
        System.out.println("[10:00:00 INFO]: Decoy module loaded; missing command registered; no ERROR here");
        if (mode.equals("errors")) {
            System.err.println("[10:00:00 ERROR]: known startup noise");
            System.err.println("java.lang.IllegalArgumentException: fixture expected throwable");
            System.err.println("\tat example.Fixture.run(Fixture.java:17)");
            System.err.println("[10:00:00] [Server thread/WARN]: example.Failure: fixture standalone throwable");
            System.err.println("[10:00:00] [Server thread/WARN]: \tat example.Fixture.run(Fixture.java:24)");
            System.err.println("[10:00:00 WARN]: [Fixture] Could not reach update server");
            System.err.println("java.net.UnknownHostException: fixture warning cause");
            System.err.println("\tat example.Fixture.check(Fixture.java:31)");
            System.err.println("[10:00:00 INFO]: [Fixture] Optional lookup failed");
            System.err.println("java.io.IOException: fixture info cause");
            System.err.println("\tat example.Fixture.lookup(Fixture.java:40)");
        }
        if (mode.equals("chatty")) {
            for (int line = 0; line < 300; line++) {
                System.out.println("[10:00:00 INFO]: Harmless startup line " + line);
            }
        }
        System.err.println("[10:00:01 INFO]: Done (0.1s)! For help, type \"help\"");
        if (mode.contains("late-error")) {
            System.err.println("[10:00:01 ERROR]: Fixture failed right after readiness");
        }
        if (mode.equals("errors")) {
            System.err.println("SEVERE: after readiness");
        }
        awaitStop(mode);
    }

    private static void awaitStop(String mode) throws Exception {
        try (var console = new BufferedReader(new InputStreamReader(System.in))) {
            var nextTick = new ArrayDeque<Runnable>();
            String line;
            while ((line = console.readLine()) != null && !line.equals("stop")) {
                if (!mode.equals("no-probe")) {
                    respondToProbe(line, nextTick);
                }
                // The command body runs only after the probe handler has left the command context.
                while (!nextTick.isEmpty()) {
                    nextTick.remove().run();
                }
            }
            if (line == null) {
                throw new IllegalStateException("Paper did not receive a stop command");
            }
            Files.writeString(Path.of("stop-received.txt"), "stop");
            if (mode.equals("ignore-stop")) {
                Thread.sleep(Long.MAX_VALUE);
            }
            if (mode.contains("error-on-stop")) {
                System.err.println("[10:00:03 ERROR]: Fixture failed while disabling");
            }
            System.out.println("Fixture stopped");
            System.out.flush();
            if (mode.equals("exit-on-stop")) {
                System.exit(70);
            }
        }
    }

    private static void respondToProbe(String line, Queue<Runnable> nextTick) {
        String[] fields = line.split(" ", -1);
        if (fields.length != 4 || !fields[0].equals("ultitoolstestprobe:ultitools_test_probe")) {
            throw new IllegalStateException("Unexpected probe line: " + line);
        }
        String value = fields[3].equals("-") ? "" : new String(Base64.getUrlDecoder().decode(fields[3]), UTF_8);
        switch (fields[2]) {
            case "module" -> reply(fields[1], "OK", value.equals("Invalid Reply") ? "maybe"
                    : Boolean.toString(value.equals("Fixture Module")));
            case "external-plugin" -> reply(fields[1], "OK", Boolean.toString(value.equals("FixtureExternal")));
            case "command" -> reply(fields[1], "OK", Boolean.toString(value.equals("fixture") || value.equals("fixture:alias")));
            case "barrier" -> reply(fields[1], "OK", "");
            case "player-join" -> reply(fields[1], value.equals("Drifted") ? "FAIL" : "OK", value.equals("Drifted")
                    ? "java.lang.IllegalStateException: Test players do not support Paper 99.1 yet." : "");
            case "player-status" -> replyWithPlayerStatus(fields[1], value);
            case "player-offers" -> reply(fields[1], "OK", Boolean.toString(value.equals("Alex\nfixture")));
            case "player-command", "player-click", "player-click-leave", "player-leave" -> {
                System.out.println("[10:00:02 INFO]: " + fields[2] + " " + value.replace('\n', ' '));
                reply(fields[1], "OK", "");
            }
            case "console" -> {
                reply("00000000-0000-0000-0000-000000000000", "OK", "stale reply");
                System.err.println("[10:00:02 INFO]: ULTITOOLS_TEST_PROBE_V1 " + fields[1] + " OK -");
                nextTick.add(() -> replyToConsole(fields[1], value));
            }
            default -> throw new IllegalStateException("Unexpected probe operation: " + fields[2]);
        }
    }

    private static void replyWithPlayerStatus(String id, String name) {
        String state = switch (name) {
            case "Denied" -> "disconnected: Refused by a fixture";
            case "Kicked" -> kickedPolls++ == 0 ? "ready" : "disconnected: Kicked by a fixture";
            case "Alex" -> alexPolls++ == 0 ? "joining (login)" : "ready";
            default -> throw new IllegalStateException("Unexpected test player: " + name);
        };
        // The screen opens on the poll after the one that reports the player ready.
        reply(id, "OK", state + "\n" + (alexPolls > 3 || kickedPolls > 0 ? "+Shop: page 1" : "-"));
    }

    private static void replyToConsole(String id, String value) {
        System.err.println("[10:00:02 INFO]: unrelated concurrent log during " + value);
        if (value.equals("halt")) {
            Runtime.getRuntime().halt(1);
        }
        if (value.equals("partial")) {
            // One write, so the reply cannot be read before the unfinished line behind it is in the pipe.
            byte[] output = (replyLine(id, "OK", "") + System.lineSeparator() + "half a line").getBytes(UTF_8);
            System.out.write(output, 0, output.length);
            System.out.flush();
            return;
        }
        if (value.startsWith("echo ")) {
            reply(id, "OK", value.substring(5) + "\nsecond line");
        } else if (value.equals("silent")) {
            reply(id, "OK", "");
        } else {
            reply(id, "FAIL", value.equals("throw") ? "fixture command threw" : "Unknown command");
        }
        System.err.println("[10:00:02 INFO]: unrelated log after reply");
    }

    private static void reply(String id, String status, String payload) {
        System.out.println(replyLine(id, status, payload));
    }

    private static String replyLine(String id, String status, String payload) {
        String encoded = payload.isEmpty() ? "-" : Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(UTF_8));
        return "[10:00:02 INFO]: [UltiToolsTestProbe] ULTITOOLS_TEST_PROBE_V1 " + id + " " + status + " " + encoded;
    }
}
