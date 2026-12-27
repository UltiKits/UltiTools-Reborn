package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ends real Paper while a module and an external plugin hold what players own. Only a real server shows what its
 * player files contain at that moment. The tests share one server, so each uses its own player names.
 */
@UltiToolsServerTest(alsoInstall = "target/external-plugin-fixtures/holds.jar")
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class PlayerHoldsServerIT {
    private static final String MODULE = "testkitholdsmodule";
    private static final String PLUGIN = "testkitholdsplugin";

    @Test
    void whatPlayersOwnIsStillThereAfterACrash(RealServer server) {
        joinWithThings(server, "Alex", "Steve", "Casey");
        take(server, MODULE, "Alex");
        take(server, PLUGIN, "Steve");
        server.console("save-all flush");
        take(server, MODULE, "Casey"); // The file still has the inventory of before.

        server.kill();
        server.start();

        for (String name : new String[] {"Alex", "Steve", "Casey"}) {
            server.join(name);
            assertHasTheirThings(server, name);
        }
        assertThat(server.consoleLog()).content()
                .containsOnlyOnce("Gave Alex back what module:TestKitHoldsModule had taken")
                .containsOnlyOnce("Gave Steve back what plugin:TestKitHoldsPlugin had taken")
                .doesNotContain("Gave Casey back");
        server.assertNoErrors();
    }

    @Test
    void whatPlayersOwnIsStillThereAfterAStopWhoseTeardownClearsTheInventory(RealServer server) {
        joinWithThings(server, "Dana", "Evan");
        take(server, MODULE, "Dana");
        take(server, PLUGIN, "Evan");

        server.restart();

        for (String name : new String[] {"Dana", "Evan"}) {
            server.join(name);
            assertHasTheirThings(server, name);
        }
        assertThat(server.consoleLog()).content()
                .contains("holds fixture: cleared Dana", "holds fixture: cleared Evan")
                .doesNotContain("Gave Dana back", "Gave Evan back");
        server.assertNoErrors();
    }

    private static void joinWithThings(RealServer server, String... names) {
        for (String name : names) {
            server.join(name);
            server.console("give " + name + " minecraft:diamond 3");
            server.console("xp set " + name + " 7 levels");
            assertHasTheirThings(server, name);
        }
    }

    private static void take(RealServer server, String command, String name) {
        assertThat(server.console(command + " take " + name)).contains("taken");
        assertThat(count(server, name, "stick")).as("in the game").contains("1");
        assertThat(count(server, name, "diamond")).as("taken").doesNotContain("3");
        assertThat(level(server, name)).endsWith(": 0");
    }

    private static void assertHasTheirThings(RealServer server, String name) {
        assertThat(count(server, name, "diamond")).as("diamonds of %s", name).contains("3");
        assertThat(count(server, name, "stick")).as("sticks of %s", name).doesNotContain("1");
        assertThat(level(server, name)).as("level of %s", name).endsWith(": 7");
    }

    private static String count(RealServer server, String name, String item) {
        return server.console("clear " + name + " minecraft:" + item + " 0");
    }

    private static String level(RealServer server, String name) {
        return server.console("data get entity " + name + " XpLevel");
    }
}
