package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;

/** Maven Failsafe runs this contract once per descriptor, with an isolated Paper instance each time. */
@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN)
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class ExternalPluginServerIT {
    @Test
    void externalPluginConnectsAndItsAnnotationCommandReplies(RealServer server) {
        server.assertExternalPluginConnected();
        assertThat(server.console("testkitexternalfixture hello")).isEqualTo("Hello from the external plugin fixture!");
        server.assertNoErrors();
    }
}
