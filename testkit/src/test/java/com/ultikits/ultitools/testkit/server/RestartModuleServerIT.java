package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stops, kills and starts real Paper with a module. See {@link RestartServerIT} for the shared transcript. */
@UltiToolsServerTest
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class RestartModuleServerIT {
    private static final String MODULE = "TestKitRestartModule";
    private static final String LIST = "testkitrestartmodule list";
    private static final String UNREGISTER_ERROR = "Failed to unregister plugin TestKitRestartModule";

    @Test
    void storedDataSurvivesAStopAndACrashAndUnsavedDataNeither(RealServer server) {
        server.console("testkitrestartmodule store Stopped");
        server.console("testkitrestartmodule remember Forgotten");
        assertThat(server.console(LIST)).contains("stored Stopped", "unsaved Forgotten");
        server.restart();
        server.assertModuleLoaded(MODULE);
        assertThat(server.console(LIST)).contains("stored Stopped").doesNotContain("unsaved Forgotten");

        server.console("testkitrestartmodule store Killed");
        server.console("testkitrestartmodule remember Volatile");
        server.kill();
        server.start();
        server.assertModuleLoaded(MODULE);
        assertThat(server.console(LIST)).contains("stored Stopped", "stored Killed").doesNotContain("unsaved Volatile");
        server.assertNoErrors(UNREGISTER_ERROR);
    }

    @Test
    void anExceptionWhileUnregisteringIsFoundAfterTheStop(RealServer server) {
        server.console("testkitrestartmodule fail-on-unregister");
        server.stop();
        assertThatThrownBy(server::assertNoErrors).isInstanceOf(AssertionError.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-015", UNREGISTER_ERROR, "Fixture onUnregister failed");
        server.start();
        server.assertModuleLoaded(MODULE);
        server.assertNoErrors(UNREGISTER_ERROR);
    }
}
