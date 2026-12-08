package com.ultikits.ultitools.testkit.server;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

class RealServerAssertionsTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    @TempDir
    Path temp;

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
                .hasMessageContaining("ULTI-TEST-SERVER-016", "Invalid module reply"));
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void checksRootCommandLabelsIncludingNamespaces() throws Exception {
        withServer("normal", List.of(), server -> {
            server.assertCommandRegistered("fixture");
            server.assertCommandRegistered("fixture:alias");
            assertThatThrownBy(() -> server.assertCommandRegistered("missing"))
                    .isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-SERVER-014");
        });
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
                    .hasMessageContaining("ULTI-TEST-SERVER-017", "fixture command threw");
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
                    .hasMessageContaining("known startup noise", "fixture expected throwable",
                            "at example.Fixture.run", "fixture standalone throwable", "after readiness")
                    .hasMessageContaining("Could not reach update server\njava.net.UnknownHostException: fixture warning cause",
                            "Optional lookup failed\njava.io.IOException: fixture info cause");
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the withServer callback.
    void logAssertionCombinesLiteralAllowListsWithoutHidingOtherEvents() throws Exception {
        withServer("errors", List.of("known startup noise", "fixture standalone throwable", "Could not reach update server"), server -> {
            assertThatThrownBy(() -> server.assertNoErrors("after readiness.*", "fixture info cause"))
                    .isInstanceOf(AssertionError.class).hasMessageContaining("after readiness", "Optional lookup failed")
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
                assertThat(yaml.getString("api-version")).isEqualTo(PaperTarget.VERSION);
                assertThat(yaml.getString("dependencies.server.UltiTools.load")).isEqualTo("BEFORE");
                assertThat(yaml.getBoolean("dependencies.server.UltiTools.required")).isTrue();
                assertThat(yaml.getBoolean("dependencies.server.UltiTools.join-classpath")).isTrue();
                assertThat(jar.stream().map(entry -> entry.getName())).containsExactlyInAnyOrder(
                        "paper-plugin.yml", yaml.getString("main").replace('.', '/') + ".class",
                        ProbeProtocol.class.getName().replace('.', '/') + ".class");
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
                .isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-SERVER-019", "Disconnected", "console.log"));
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertion runs inside the withServer callback.
    void externalAssertionExplainsWhenAModuleWasConfigured() throws Exception {
        withServer("normal", List.of(), server -> assertThatThrownBy(server::assertExternalPluginConnected)
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ULTI-TEST-SERVER-002", "EXTERNAL_PLUGIN"));
    }

    private void withServer(String mode, List<String> allowedErrors, Scenario scenario) throws Exception {
        withServer(mode, allowedErrors, null, scenario);
    }

    private void withServer(String mode, List<String> allowedErrors, String externalName, Scenario scenario) throws Exception {
        Path fixtures = Files.createDirectory(temp.resolve("fixtures"));
        Path run = Files.createDirectory(temp.resolve("run"));
        Files.writeString(run.resolve("fixture-mode.txt"), mode);
        var module = ServerFixtures.artifacts(fixtures);
        var artifacts = externalName == null ? module : new ServerArtifacts(module.framework(), module.project(),
                UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN, externalName, List.of());
        RealServer server = RealServer.start(run, artifacts,
                ServerFixtures.paperJar(temp.resolve("fake-paper.jar")), TIMEOUT, allowedErrors);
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
