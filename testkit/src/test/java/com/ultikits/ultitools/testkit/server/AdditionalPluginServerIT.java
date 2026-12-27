package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import java.util.regex.Pattern;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN, alsoInstall = "target/additional-server-fixtures/plain.jar",
        seed = "src/test/resources/additional-server-fixtures/seed")
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class AdditionalPluginServerIT {
    private static final String STDERR_MARKER = "also-install: redirected stderr fixture";
    private static final String PLUGIN_MARKER = "also-install: plugin-tagged stderr fixture";

    @Test
    void plainPluginIsEnabledBeforeTheProjectPluginConnects(RealServer server) {
        server.assertExternalPluginConnected();
        assertThat(server.consoleLog()).content().containsSubsequence("also-install: plain plugin enabled",
                "also-install: dependency plugin enabled and connected");
        server.assertNoErrors(STDERR_MARKER, PLUGIN_MARKER);
    }

    @Test
    void aPluginReadsTheVersionOfOneThatPaperHasNotEnabledYet(RealServer server) {
        assertThat(server.consoleLog()).content().contains("also-install: later plugin 1.0 enabled=false"
                + " depends=[UltiTools, AlsoInstallPlainFixture] folder=AlsoInstallDependentFixture");
    }

    @Test
    void pluginReadsSeededDataDuringStartup(RealServer server) {
        assertThat(server.consoleLog()).content().contains("also-install: found data saved by version 1");
    }

    @Test
    void detectsRedirectedStderrAndPluginTaggedStackTraces(RealServer server) {
        assertThatThrownBy(server::assertNoErrors).isInstanceOf(AssertionError.class)
                .hasMessageContaining("ULTI-TEST-SERVER-015")
                .satisfies(failure -> assertThat(failure.getMessage()).containsPattern(trace(STDERR_MARKER))
                        .containsPattern(trace("[AlsoInstallPlainFixture] java.lang.IllegalStateException: " + PLUGIN_MARKER)));
        server.assertNoErrors(STDERR_MARKER, PLUGIN_MARKER);
    }

    private static String trace(String opening) {
        return Pattern.quote(opening) + "\\R[^\\r\\n]*" + Pattern.quote("PlainFixturePlugin.onEnable(");
    }
}
