package com.ultikits.ultitools.testkit.server;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.jar.JarFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class RealServerAssertionsTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @TempDir
    Path temp;

    @Test
    void paperNoticeAboutTheAcceptedEulaIsNoError() throws java.io.IOException {
        String notice = """
                [07:11:00 ERROR]: You have used the Spigot command line EULA agreement flag.
                [07:11:00 ERROR]: By using this setting you are indicating your agreement to Mojang's EULA (https://aka.ms/MinecraftEULA).
                [07:11:00 ERROR]: If you do not agree to the above EULA please stop your server and remove this flag immediately.
                """;
        Path log = temp.resolve("eula.log");
        Files.writeString(log, notice);
        assertThat(ServerLogErrors.findToEnd(log, List.of())).isEmpty();
        Files.writeString(log, notice.replace("ERROR]: You", "ERROR]: [Plugin] You") + "[07:11:01 ERROR]: broken\n");
        assertThat(ServerLogErrors.findToEnd(log, List.of())).hasSize(2);
    }

    @Test
    void onlyPaperPoiTracesDuringShutdownAreIgnored() throws java.io.IOException {
        String stop = "[06:30:23 INFO]: Stopping server\n";
        String restart = "----- UltiTools test kit: server was stopped; starting it again -----\n";
        String poi = "Thread failed main thread check: Accessing poi chunk off-main, context=thread=Paper Common Worker #0";
        String guava = "    at com.google.common.collect.ImmutableList.forEach(ImmutableList.java:421) ~[guava-33.6.0-jre.jar:?]\n";
        String frames = """
                    at ca.spottedleaf.moonrise.common.util.TickThread.ensureTickThread(TickThread.java:64) ~[paper-26.3.jar:26.3-258]
                    at net.minecraft.world.entity.ai.village.poi.PoiManager.exists(PoiManager.java:410) ~[paper-26.3.jar:26.3-258]
                    at org.bukkit.craftbukkit.util.TransformerLevelAccessor.setBlock(TransformerLevelAccessor.java:1) ~[paper-26.3.jar:26.3-258]
                    at ca.spottedleaf.concurrentutil.executor.thread.Worker.run(Worker.java:5) ~[concurrentutil-0.0.10.jar:?]
                    at java.base/java.lang.Thread.run(Thread.java:1) [?:?]
                """;
        Path log = temp.resolve("shutdown.log");
        for (String header : List.of("[06:30:24 ERROR]: [ca.spottedleaf.moonrise.common.util.TickThread] " + poi
                        + "\njava.lang.Throwable\n",
                "[06:30:24 ERROR]: Error executing task on Server\njava.lang.IllegalStateException: " + poi + "\n")) {
            Files.writeString(log, stop + header + frames);
            assertThat(ServerLogErrors.findToEnd(log, List.of())).isEmpty();
            // ChunkGenerator calls Guava beyond the twelve lines shown in failure reports.
            String decorations = stop + header + frames.repeat(3) + guava;
            Files.writeString(log, decorations);
            assertThat(ServerLogErrors.findToEnd(log, List.of())).isEmpty();
            for (String transcript : List.of(header + frames, stop + restart + header + frames, stop + header,
                    decorations.replace("guava-33.6.0-jre.jar", "plugin.jar"),
                    decorations.replace("guava-33.6.0-jre.jar", "guava-33.6.0-jre-shaded.jar"),
                    decorations.replace("ImmutableList.forEach", "ImmutableList.get"),
                    decorations + "    at example.Plugin.run(Plugin.java:1) ~[plugin.jar:?]\n",
                    "[06:30:23 INFO]: [Plugin] Stopping server\n" + header + frames,
                    stop + header.replace("ERROR]: ", "ERROR]: [Plugin] ") + frames,
                    stop + header.replace("poi chunk", "other chunk") + frames,
                    stop + header + frames.replace("TransformerLevelAccessor.java:1) ~[paper-", "TransformerLevelAccessor.java:1) ~[plugin-"),
                    stop + header + frames.repeat(5) + "    at example.Plugin.run(Plugin.java:1)\n",
                    stop + header + frames + "    at net.minecraft.Plugin.run(Plugin.java:1) ~[plugin.jar:?]\n")) {
                Files.writeString(log, transcript);
                assertThat(ServerLogErrors.findToEnd(log, List.of())).as(transcript).hasSize(1);
            }
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void checksLiveModuleStateRatherThanStartupText() throws Exception {
        withServer("normal", List.of(), server -> {
            server.assertModuleLoaded("Fixture Module");
            assertThatThrownBy(() -> server.assertModuleLoaded("Decoy"))
                    .isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-SERVER-013")
                    .hasMessageContaining("Decoy").hasMessageContaining("How to fix:")
                    .hasMessageContaining("Where to read:");
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void rejectsMalformedStateReplyRatherThanTreatingItAsAbsence() throws Exception {
        withServer("normal", List.of(), server -> assertThatThrownBy(() -> server.assertModuleLoaded("Invalid Reply"))
                .hasMessageContainingAll("ULTI-TEST-SERVER-016", "Invalid module reply"));
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void checksRootCommandLabelsIncludingNamespaces() throws Exception {
        withServer("normal", List.of(), server -> {
            server.assertCommandRegistered("fixture");
            server.assertCommandRegistered("fixture:alias");
            server.assertCommandRegistered("/fixture:alias");
            assertThatThrownBy(() -> server.assertCommandRegistered("missing"))
                    .isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-SERVER-014");
            assertThatThrownBy(() -> server.assertCommandRegistered("/Fixture"))
                    .isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-SERVER-014");
            assertThatThrownBy(() -> server.assertCommandRegistered("//fixture"))
                    .isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-SERVER-014");
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
    void passesOptionalHeapAndSystemPropertiesToTheChildJvm() throws Exception {
        String property = "ultitools.test.paperJvmArgs";
        String previous = System.clearProperty(property);
        try {
            withServer("jvm-options", List.of(), server -> {
                server.assertNoErrors();
                assertThat(server.consoleLog()).content().contains("Heap option: false", "Fixture property: null");
            });
            System.setProperty(property, "-Xmx96m  -Dfixture.option=custom");
            withServer("jvm-options", List.of(), server -> {
                server.assertNoErrors();
                assertThat(server.consoleLog()).content().contains("Heap option: true", "Fixture property: custom");
            });
        } finally {
            restore(property, previous);
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
    void missingProbeUsesTheConfiguredTimeoutInsteadOfTheDefault() throws Exception {
        String property = "ultitools.test.probeTimeoutSeconds";
        String previous = System.setProperty(property, "1");
        try {
            withServer("no-probe", List.of(), server -> assertThatThrownBy(() -> server.assertCommandRegistered("fixture"))
                    .isInstanceOf(ServerDiagnostic.Failure.class).hasMessageContainingAll("ULTI-TEST-SERVER-016",
                            "(no reply within 1 second)."));
        } finally {
            restore(property, previous);
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
    void missingLogBarrierStillIncludesUnallowedErrorsFromTheTranscript() throws Exception {
        String property = "ultitools.test.probeTimeoutSeconds";
        String previous = System.setProperty(property, "1");
        try {
            withServer("no-probe", List.of(), server -> assertThatThrownBy(() -> server.assertNoErrors("expected fixture noise"))
                    .isInstanceOf(ServerDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-016", "console.log", "probe did not load")
                    .hasMessageNotContaining("expected fixture noise")
                    .satisfies(failure -> assertThat(failure.getMessage().lines().toList())
                            .containsSubsequence("First unallowed entries already in console.log:",
                                    "How to fix: Check console.log for probe loading or protocol errors, and ensure Paper is still running and responsive.")
                            .last().asString().startsWith("Where to read: "))
                    .hasCauseInstanceOf(java.util.concurrent.TimeoutException.class));
        } finally {
            restore(property, previous);
        }
    }

    @Test
    void taggedErrorTextDoesNotBecomeAThrowableHeader() throws java.io.IOException {
        Path log = Files.writeString(temp.resolve("tagged.log"), """
                [Server thread/WARN]: [Fixture] Error: status text
                    at example.Fixture.run(Fixture.java:42)
                [Server thread/WARN]: [Fixture] java.lang.AssertionError: actual throwable
                    at example.Fixture.run(Fixture.java:43)
                """);

        assertThat(ServerLogErrors.findToEnd(log, List.of())).containsExactly(
                "    at example.Fixture.run(Fixture.java:42)",
                "[Server thread/WARN]: [Fixture] java.lang.AssertionError: actual throwable\n"
                        + "    at example.Fixture.run(Fixture.java:43)");
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
    void taggedStackTracesIncludeTheThrowableAndFramesAndAllowTheWholeEntry() throws Exception {
        withServer("tagged-traces", List.of(), server -> {
            assertThatThrownBy(server::assertNoErrors).isInstanceOf(AssertionError.class)
                    .hasMessageContainingAll("[STDERR]: java.lang.IllegalStateException: stderr fixture throwable",
                            "Fixture.java:53", "[Fixture] java.lang.IllegalArgumentException: plugin fixture throwable", "Fixture.java:54");
            server.assertNoErrors("stderr fixture throwable", "plugin fixture throwable");
        });
    }

    private static String entry(String className) {
        return "com/ultikits/ultitools/testkit/server/" + className + ".class";
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void testPlayerWaitsForReadinessAndSendsItsActionsToTheProbe() throws Exception {
        withServer("normal", List.of(), server -> {
            TestPlayer player = server.join("Alex");
            player.awaitScreen("Shop: page 1");
            assertThat(player.offersCommand("/fixture")).isTrue();
            assertThat(player.offersCommand("other")).isFalse();
            player.command("/shop open now");
            player.click(4);
            player.clickAndDisconnect(5);
            player.disconnect();
            assertThat(server.consoleLog()).content().containsSubsequence("player-command Alex shop open now",
                    "player-click Alex 4", "player-click-leave Alex 5", "player-leave Alex");
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void testPlayerFailuresNameTheReason() throws Exception {
        withServer("normal", List.of(), server -> {
            assertThatThrownBy(() -> server.join("Denied")).isInstanceOf(IllegalStateException.class)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-025", "Denied did not join", "Refused by a fixture");
            assertThatThrownBy(() -> server.join("Drifted")).isInstanceOf(IllegalStateException.class)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-025", "do not support Paper 99.1 yet");
            for (String name : new String[]{null, "", "has space", "seventeen_letters", "two\nlines"}) {
                assertThatThrownBy(() -> server.join(name)).hasMessageContaining("ULTI-TEST-SERVER-002");
            }
            TestPlayer player = server.join("Alex");
            assertThatThrownBy(() -> player.click(-1)).hasMessageContaining("ULTI-TEST-SERVER-002");
            assertThatThrownBy(() -> player.command("/")).hasMessageContaining("ULTI-TEST-SERVER-002");
            assertThatThrownBy(() -> player.awaitScreen(null)).hasMessageContaining("ULTI-TEST-SERVER-002");
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void aScreenThatWasOpenWhenThePlayerLeftDoesNotCount() throws Exception {
        withServer("normal", List.of(), server -> {
            TestPlayer player = server.join("Kicked");
            assertThatThrownBy(() -> player.awaitScreen("Shop: page 1")).isInstanceOf(AssertionError.class)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-026", "state: disconnected: Kicked by a fixture");
        });
    }

    private static void restore(String property, String previous) {
        if (previous == null) {
            System.clearProperty(property);
        } else {
            System.setProperty(property, previous);
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void consoleReturnsOnlyTheMatchingCommandFeedback() throws Exception {
        withServer("normal", List.of(), server -> {
            try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                var first = executor.submit(() -> server.console("/echo 中文 [ERROR]"));
                var second = executor.submit(() -> server.console("echo second"));
                assertThat(first.get()).isEqualTo("中文 [ERROR]\nsecond line");
                assertThat(second.get()).isEqualTo("second\nsecond line");
            }
            assertThat(server.console("silent")).isEmpty();
            assertThatThrownBy(() -> server.console("unknown")).hasMessageContaining("ULTI-TEST-SERVER-017");
            assertThatThrownBy(() -> server.console("throw"))
                    .hasMessageContainingAll("ULTI-TEST-SERVER-017", "fixture command threw");
            assertThat(Files.readString(server.consoleLog())).contains("unrelated concurrent log");
            server.assertNoErrors();
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void logAssertionFindsErrorsAndStackTracesSinceLaunch() throws Exception {
        withServer("errors", List.of(), server -> {
            assertThatThrownBy(server::assertNoErrors).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("ULTI-TEST-SERVER-015")
                    .hasMessageContainingAll("known startup noise", "fixture expected throwable",
                            "at example.Fixture.run", "fixture standalone throwable", "after readiness")
                    .hasMessageContainingAll("Could not reach update server\njava.net.UnknownHostException: fixture warning cause",
                            "Optional lookup failed\njava.io.IOException: fixture info cause");
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void logAssertionCombinesLiteralAllowListsWithoutHidingOtherEvents() throws Exception {
        withServer("errors", List.of("known startup noise", "fixture standalone throwable", "Could not reach update server"), server -> {
            assertThatThrownBy(() -> server.assertNoErrors("after readiness.*", "fixture info cause"))
                    .isInstanceOf(AssertionError.class).hasMessageContainingAll("after readiness", "Optional lookup failed")
                    .hasMessageNotContaining("known startup noise")
                    .hasMessageNotContaining("fixture expected throwable")
                    .hasMessageNotContaining("fixture standalone throwable")
                    .hasMessageNotContaining("at example.Fixture.run")
                    .hasMessageNotContaining("fixture warning cause");
            server.assertNoErrors("after readiness", "Optional lookup failed");
            assertThatThrownBy(server::assertNoErrors).isInstanceOf(AssertionError.class)
                    .hasMessageContaining("after readiness");
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void stagesASeparateProbeJarWithPaperRuntimeDependency() throws Exception {
        withServer("normal", List.of(), server -> {
            try (var jar = new JarFile(server.directory().resolve("plugins/UltiTools-TestProbe.jar").toFile());
                 var reader = new InputStreamReader(jar.getInputStream(jar.getJarEntry("paper-plugin.yml")),
                         StandardCharsets.UTF_8)) {
                var yaml = YamlConfiguration.loadConfiguration(reader);
                assertThat(yaml.getString("name")).isEqualTo("UltiToolsTestProbe");
                assertThat(yaml.getString("api-version")).isEqualTo(PaperTarget.BUILDS.firstEntry().getKey());
                assertThat(yaml.getString("dependencies.server.UltiTools.load")).isEqualTo("BEFORE");
                assertThat(yaml.getBoolean("dependencies.server.UltiTools.required")).isTrue();
                assertThat(yaml.getBoolean("dependencies.server.UltiTools.join-classpath")).isTrue();
                assertThat(jar.stream().map(entry -> entry.getName())).containsExactlyInAnyOrder(
                        "paper-plugin.yml", yaml.getString("main").replace('.', '/') + ".class",
                        entry("ProbeProtocol"), entry("ProbeClient"), entry("PaperInternals"), entry("PaperReflection"),
                        entry("PaperReflection$Call"), entry("PaperReflection$Invocation"), entry("AddressedChannel"));
            }
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void assertsExternalPluginByDescriptorNameAndReusesGeneralAssertions() throws Exception {
        withServer("normal", List.of(), "FixtureExternal", server -> {
            server.assertExternalPluginConnected();
            server.assertNoErrors();
            server.assertCommandRegistered("fixture");
            assertThat(server.console("echo external")).isEqualTo("external\nsecond line");
            assertThat(server.directory().resolve("plugins/example-module.jar")).exists();
            assertThat(server.directory().resolve("plugins/UltiTools/plugins/example-module.jar")).doesNotExist();
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertion runs inside the withServer callback.
    void reportsWhenExternalPluginIsNotEnabledAndConnected() throws Exception {
        withServer("normal", List.of(), "Disconnected", server -> assertThatThrownBy(server::assertExternalPluginConnected)
                .isInstanceOf(AssertionError.class).hasMessageContainingAll("ULTI-TEST-SERVER-019", "Disconnected", "console.log"));
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertion runs inside the withServer callback.
    void externalAssertionExplainsWhenAModuleWasConfigured() throws Exception {
        withServer("normal", List.of(), server -> assertThatThrownBy(server::assertExternalPluginConnected)
                .isInstanceOf(IllegalStateException.class).hasMessageContainingAll("ULTI-TEST-SERVER-002", "EXTERNAL_PLUGIN"));
    }

    private void withServer(String mode, List<String> allowedErrors, Scenario scenario) throws Exception {
        withServer(mode, allowedErrors, null, scenario);
    }

    private void withServer(String mode, List<String> allowedErrors, String externalName, Scenario scenario) throws Exception {
        Path scenarioDirectory = Files.createTempDirectory(temp, "scenario-");
        Path fixtures = Files.createDirectory(scenarioDirectory.resolve("fixtures"));
        Path run = Files.createDirectory(scenarioDirectory.resolve("run"));
        Files.writeString(run.resolve("fixture-mode.txt"), mode);
        var module = ServerFixtures.artifacts(fixtures);
        var artifacts = externalName == null ? module : new ServerArtifacts(module.framework(), module.project(),
                UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN, externalName, List.of());
        RealServer server = RealServer.start(run, artifacts,
                ServerFixtures.paperJar(scenarioDirectory.resolve("fake-paper.jar")), TIMEOUT, allowedErrors,
                ServerProperties.probeTimeoutSeconds(), ServerSeed.NONE);
        try {
            scenario.run(server);
        } finally {
            server.stop(TIMEOUT);
        }
        ServerFixtures.assertStopped(server.pid());
    }

    private interface Scenario {
        void run(RealServer server) throws Exception;
    }
}
