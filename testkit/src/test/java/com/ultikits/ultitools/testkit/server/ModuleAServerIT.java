package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@UltiToolsServerTest(alsoInstall = "example.fixture:testkit-module-b")
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class ModuleAServerIT {
    @Test
    void dependencyLoadsBeforeTheProjectModule(RealServer server) {
        server.assertModuleLoaded("AlsoInstallModuleB");
        server.assertModuleLoaded("AlsoInstallModuleA");
        assertThat(server.consoleLog()).content().containsSubsequence("also-install: module B registered",
                "also-install: module A registered");
        server.assertNoErrors();
    }
}
