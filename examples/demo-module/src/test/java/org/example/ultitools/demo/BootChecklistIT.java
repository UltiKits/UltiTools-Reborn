package org.example.ultitools.demo;

import com.ultikits.ultitools.testkit.server.RealServer;
import com.ultikits.ultitools.testkit.server.UltiToolsServerTest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(BootChecklistFixtures.class)
@UltiToolsServerTest(alsoInstall = {BootChecklistFixtures.DIRECTORY + BootChecklistFixtures.COPY, BootChecklistFixtures.PROBE,
        BootChecklistFixtures.DIRECTORY + "first.jar", BootChecklistFixtures.DIRECTORY + "second.jar"})
@SuppressWarnings("PMD.ClassNamingConventions") // Maven Failsafe selects integration tests by the IT suffix.
class BootChecklistIT {
    private static final String COPY = BootChecklistFixtures.COPY;
    private static final Pattern WARN = Pattern.compile("^\\[[^\\r\\n]*?(?:WARN|WARNING)]\\s*:\\s*");
    private static final Pattern SEVERE = Pattern.compile("^\\[[^\\r\\n]*?(?:ERROR|SEVERE)]\\s*:");
    private static final String DEMO = "UltiToolsDemo";

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The check helper asserts the server observations.
    void duplicateJarIsReportedOnceAndListedOnce(RealServer server) throws Exception {
        String original = Path.of(DemoModule.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .getFileName().toString();
        checkDuplicate(Files.readAllLines(server.consoleLog()), server.console("ul list"), original);
    }

    static void checkDuplicate(List<String> lines, String roster, String original) {
        String headline = "[ULTI-6021] What happened: These JAR files all declare the same module main class "
                + DemoModule.class.getName() + ": " + original + ", " + COPY + ". The module's classes load only from "
                + original + "; the other copies are not loaded.";
        assertWarning(lines, headline, "Stop the server, keep only the intended compatible module JAR, and restart.", "ULTI-6021");
        assertEquals(1L, lines.stream().filter(line -> line.contains(original) && line.contains(COPY)).count(),
                "a second line named both copies");
        assertFalse(lines.stream().anyMatch(line -> SEVERE.matcher(line).find() && line.contains(COPY)),
                "the duplicate JAR was reported as an error");
        assertEquals(1L, moduleCount(roster, DEMO), roster);
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The check helper asserts the server observations.
    void missingVaultRefusesProbeBeforeConstruction(RealServer server) throws Exception {
        checkMissingVault(Files.readAllLines(server.consoleLog()), server.console("ul list"));
    }

    static void checkMissingVault(List<String> lines, String roster) {
        String headline = "[ULTI-6003] What happened: Module 'RequiredPluginProbe' requires Vault, which is not installed or not enabled; the module is not loaded.";
        assertWarning(lines, headline, "Install and enable a compatible version of the named dependency, or correct the module's dependency declaration if its name or requirement is wrong.", "ULTI-6003");
        String log = String.join("\n", lines);
        assertFalse(log.contains("Q02_REQUIRED_PLUGIN_PROBE_CONSTRUCTED"), "the refused module was constructed");
        for (String record : log.split("(?m)(?=^\\[[^\\r\\n]*?(?:INFO|WARN|WARNING|ERROR|SEVERE)]\\s*:)")) {
            if (record.contains(BootChecklistFixtures.REQUIRED) || record.contains("net/milkbowl/vault/economy/Economy")) {
                assertFalse(record.contains("Cannot initialize plugin for") || record.contains("NoClassDefFoundError"), record);
            }
        }
        assertEquals(0L, moduleCount(roster, BootChecklistFixtures.REQUIRED), roster);
        assertTrue(moduleCount(roster, DEMO) > 0, roster);
        // The refused module is listed apart from the loaded ones: indented, with the reason from the log.
        assertTrue(roster.lines().anyMatch(line -> line.startsWith("  " + BootChecklistFixtures.REQUIRED + " 1.0.0 (")), roster);
        assertTrue(roster.lines().anyMatch(line -> line.startsWith("    Reason: [ULTI-6003] Module 'RequiredPluginProbe' requires Vault")), roster);
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The check helper asserts the server observations.
    void ambiguousDescriptorNameWarnsButBothModulesLoad(RealServer server) throws Exception {
        checkAlias(Files.readAllLines(server.consoleLog()), server.console("ul list"));
    }

    static void checkAlias(List<String> lines, String roster) {
        // Discovery order is not a contract, but the winner must be the first name in the record.
        boolean secondFirst = lines.stream().anyMatch(line -> line.contains("'SharedName': [AliasSecond, AliasFirst]"));
        String order = secondFirst ? "AliasSecond, AliasFirst" : "AliasFirst, AliasSecond";
        String first = secondFirst ? "AliasSecond" : "AliasFirst";
        assertWarning(lines, "[ULTI-6022] What happened: Multiple modules declare the same plugin.yml name 'SharedName': ["
                + order + "]. Dependency resolution will resolve this name to '" + first + "' (the module discovered first).",
                "Give modules distinct plugin.yml names and refer to the intended module by that name rather than by its ambiguous main class simple name.", "ULTI-6022");
        for (String version : List.of("1.0.0", "2.0.0")) {
            String loaded = "[UltiTools-API] SharedName loaded! Version: " + version + ".";
            assertTrue(lines.stream().anyMatch(line -> line.endsWith(loaded)), loaded);
            assertTrue(roster.lines().anyMatch(("SharedName " + version)::equals), roster);
        }
    }

    private static long moduleCount(String roster, String name) {
        return roster.lines().filter(line -> line.startsWith(name + " ")).count();
    }

    private static void assertWarning(List<String> lines, String headline, String fix, String code) {
        var starts = IntStream.range(0, lines.size()).filter(i -> {
            var prefix = WARN.matcher(lines.get(i));
            return prefix.find() && lines.get(i).substring(prefix.end()).startsWith("[" + code + "]");
        }).boxed().toList();
        assertEquals(1, starts.size(), headline);
        int start = starts.getFirst();
        assertTrue(WARN.matcher(lines.get(start)).replaceFirst("").startsWith(headline), headline);
        assertEquals(List.of("How to fix: " + fix, "Where to read: META-INF/ultitools-docs/errors/" + code
                + ".md in the UltiTools-API JAR"), lines.stream().skip(start + 1L).limit(2).toList(), headline);
    }
}
