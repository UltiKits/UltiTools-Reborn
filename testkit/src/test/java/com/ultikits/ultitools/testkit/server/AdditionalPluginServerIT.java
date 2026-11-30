package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;

@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN, alsoInstall = "target/additional-server-fixtures/plain.jar")
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class AdditionalPluginServerIT {
    @Test
    void plainPluginIsEnabledBeforeTheProjectPluginConnects(RealServer server) {
        server.assertExternalPluginConnected();
        assertThat(server.consoleLog()).content().containsSubsequence("also-install: plain plugin enabled",
                "also-install: dependency plugin enabled and connected");
        server.assertNoErrors();
    }
}
