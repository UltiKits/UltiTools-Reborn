package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Installs one module JAR in {@code plugins/}, in the modules folder and in both. The tests share one server, so each
 * ends with the JAR running from {@code plugins/} again.
 */
@UltiToolsServerTest(projectKind = EXTERNAL_PLUGIN)
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe selects integration tests by the IT suffix
class InPluginsServerIT {
    private static final String MODULE = "TestKitInPlugins";
    private static final String LIST = "testkitinplugins list";
    private static final String TICK = "in-plugins fixture tick";
    private static final String JAR = "in-plugins.jar";

    @Test
    void oneJarKeepsItsConfigurationAndDataInEitherFolder(RealServer server) throws IOException {
        Path inPlugins = server.directory().resolve("plugins").resolve(JAR);
        Path inModules = Files.createDirectories(server.directory().resolve("plugins/UltiTools/plugins")).resolve(JAR);
        assertRunsFromPlugins(server);
        server.console("testkitinplugins store FromPlugins");
        assertThat(server.console(LIST)).contains("config default-label", "stored FromPlugins");

        server.stop();
        assertThat(server.consoleLog()).content().doesNotContain("is installed twice");
        Path config = server.directory().resolve("plugins/UltiTools/pluginConfig/" + MODULE + "/config/settings.yml");
        Files.writeString(config, Files.readString(config).replace("default-label", "edited-label"));
        Files.copy(inPlugins, inModules);
        server.start();
        assertRunsFromModulesFolder(server);
        assertThat(server.consoleLog()).content().containsOnlyOnce("Module '" + MODULE + "' is installed twice. Version 1.0 is running from "
                + inModules + ", so version 1.0 from " + inPlugins + " is not loaded.");
        assertThat(server.console(LIST)).contains("config edited-label").containsOnlyOnce("stored FromPlugins");
        server.console("testkitinplugins store FromModules");

        server.stop();
        Files.delete(inPlugins);
        server.start();
        assertRunsFromModulesFolder(server);
        assertThat(server.console(LIST)).contains("config edited-label", "stored FromPlugins", "stored FromModules");

        server.stop();
        Files.move(inModules, inPlugins);
        server.start();
        assertRunsFromPlugins(server);
        assertThat(server.console(LIST)).contains("config edited-label", "stored FromPlugins", "stored FromModules");
        server.assertNoErrors();
    }

    @Test
    void disablingThePluginStopsTheWholeModule(RealServer server) throws Exception {
        assertRunsFromPlugins(server);
        await(server, TICK, count(server, TICK) + 1);

        server.console("testkitinplugins disable");
        try {
            assertThat(server.console("ul list")).doesNotContain(MODULE);
            // Paper keeps the label until it builds its commands again; it no longer reaches the module.
            assertThatThrownBy(() -> server.console(LIST)).hasMessageContaining("No registered command accepted: " + LIST);
            long ticks = count(server, TICK);
            Thread.sleep(1500);
            assertThat(count(server, TICK)).as("task runs after the plugin was disabled").isEqualTo(ticks);
        } finally {
            server.restart();
        }
        assertRunsFromPlugins(server);
        server.assertNoErrors();
    }

    @Test
    void upmLeavesTheFileAlone(RealServer server) throws Exception {
        String refusal = "/upm does not change files in the plugins folder";
        long before = count(server, refusal);
        server.console("testkitinplugins upm-uninstall");
        await(server, refusal, before + 1);
        server.restart();
        assertThat(server.directory().resolve("plugins").resolve(JAR)).isRegularFile();
        assertRunsFromPlugins(server);
        server.assertNoErrors();
    }

    private static void assertRunsFromPlugins(RealServer server) {
        server.assertModuleLoaded(MODULE);
        server.assertCommandRegistered("testkitinplugins");
        assertThat(server.console("ul list")).containsOnlyOnce(MODULE + " 1.0 (plugins folder: " + JAR + ")");
    }

    private static void assertRunsFromModulesFolder(RealServer server) {
        server.assertModuleLoaded(MODULE);
        server.assertCommandRegistered("testkitinplugins");
        assertThat(server.console("ul list")).contains(MODULE + " 1.0").doesNotContain("plugins folder: ");
    }

    private static long count(RealServer server, String text) throws IOException {
        try (var lines = Files.lines(server.consoleLog())) {
            return lines.filter(line -> line.contains(text)).count();
        }
    }

    private static void await(RealServer server, String text, long times) throws Exception {
        long start = System.nanoTime();
        while (count(server, text) < times) {
            assertThat(System.nanoTime() - start).as("waiting for '%s' in the console log", text).isLessThan(30_000_000_000L);
            Thread.sleep(100);
        }
    }
}
