package org.example.ultitools.demo;

import com.ultikits.ultitools.testkit.server.RealServer;
import com.ultikits.ultitools.testkit.server.UltiToolsServerTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

@UltiToolsServerTest
@SuppressWarnings("PMD.ClassNamingConventions") // Maven Failsafe selects integration tests by the IT suffix.
class DemoServerIT {
    @Test
    void loadsDemoModuleAndExposesCommands(RealServer server) {
        server.assertModuleLoaded("UltiToolsDemo");
        server.assertCommandRegistered("ultidemo");
        assertTrue(server.console("ul list").lines().anyMatch(line -> line.startsWith("UltiToolsDemo ")),
                "ul list should include the demo module");
        assertTrue(server.console("ul help").contains("/ul reload"),
                "ul help should document the reload command");
        server.assertNoErrors();
    }
}
