package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerSeedTest {
    @TempDir
    Path project;
    private Path run;

    @BeforeEach
    void createRunDirectory() throws IOException {
        run = Files.createDirectories(project.resolve("target/ultitools-server/example/run-1"));
    }

    @Test
    void copiesDataNextToTheStagedJarsWithoutTouchingTheOriginals() throws Exception {
        Path moduleData = write("fixtures/v1/plugins/UltiTools/pluginConfig/Example/data.yml", "schema: 1\n");
        Path level = write("fixtures/v1/world/level.dat", "level");
        var artifacts = ServerFixtures.artifacts(project);
        RealServer.stage(run, artifacts, seed("fixtures/v1"));

        Path copied = run.resolve("plugins/UltiTools/pluginConfig/Example/data.yml");
        assertThat(copied).hasSameBinaryContentAs(moduleData);
        assertThat(run.resolve("world/level.dat")).hasSameBinaryContentAs(level);
        assertThat(run.resolve("plugins/UltiTools-API.jar")).hasSameBinaryContentAs(artifacts.framework());
        assertThat(run.resolve("plugins/UltiTools/plugins").resolve(artifacts.project().getFileName()))
                .hasSameBinaryContentAs(artifacts.project());
        Files.writeString(copied, "schema: 2\n");
        assertThat(moduleData).hasContent("schema: 1");
    }

    @Test
    void keepsSeededServerSettingsExceptTheAddress() throws Exception {
        write("v1/server.properties", "level-name=old-world\nserver-port=25565\nserver-ip=0.0.0.0");
        assertThat(stagedSettings()).containsOnly(java.util.Map.entry("level-name", "old-world"),
                java.util.Map.entry("server-ip", "127.0.0.1"), java.util.Map.entry("server-port", "0"),
                java.util.Map.entry("white-list", "false"));
    }

    @Test
    void aSeededWhitelistSettingReplacesTheDefault() throws Exception {
        write("v1/server.properties", "white-list=true");
        assertThat(stagedSettings()).containsEntry("white-list", "true");
    }

    private Properties stagedSettings() throws Exception {
        RealServer.stage(run, ServerFixtures.artifacts(project), seed("v1"));
        var settings = new Properties();
        try (var input = Files.newInputStream(run.resolve("server.properties"))) {
            settings.load(input);
        }
        return settings;
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void copiesWhatALinkPointsToInsteadOfTheLink() throws Exception {
        Path shared = write("shared/data.yml", "schema: 1\n");
        Files.createSymbolicLink(Files.createDirectories(project.resolve("v1/plugins")).resolve("Example"), shared.getParent());
        RealServer.stage(run, ServerFixtures.artifacts(project), seed("v1"));
        Path copied = run.resolve("plugins/Example/data.yml");
        assertThat(copied.toRealPath()).startsWith(run.toRealPath());
        assertThat(copied).hasSameBinaryContentAs(shared);
    }

    @Test
    void refusesJarsThatPaperOrUltiToolsWouldLoad() throws Exception {
        for (String jar : new String[]{"plugins/old.jar", "plugins/update/old.jar", "plugins/UltiTools/plugins/old.jar"}) {
            Path file = write("v1/" + jar, "jar");
            assertRefused("v1", Path.of(jar).toString());
            Files.delete(file);
        }
        write("v1/plugins/Example/library.jar", "a plugin's own data");
        assertThat(seed("v1").source()).isEqualTo(project.resolve("v1"));
    }

    @Test
    void refusesTheFrameworkStateWithQueuedModuleChanges() throws Exception {
        write("v1/plugins/UltiTools/pluginConfig/Example/data.yml", "schema: 1\n");
        write("v1/.ultikits/upm-transactions/install-1/staged/queued.jar", "jar");
        assertRefused("v1", ".ultikits");
    }

    @Test
    void theServerCanWriteToACopyOfAReadOnlyFile() throws Exception {
        Path original = write("v1/plugins/Example/data.yml", "schema: 1\n");
        assertThat(original.toFile().setReadOnly()).isTrue();
        RealServer.stage(run, ServerFixtures.artifacts(project), seed("v1"));
        assertThat(run.resolve("plugins/Example/data.yml")).isWritable().hasContent("schema: 1");
    }

    @Test
    void refusesTheKitsOwnRecordsMissingDirectoriesAndTheRunItself() throws Exception {
        write("old-run/console.log", "Done (");
        assertRefused("old-run", "console.log");
        assertRefused("missing", "No directory at seed path");
        assertRefused("old-run/console.log", "No directory at seed path");
        assertRefused(".", "contains the test run directory");
    }

    @Test
    void anEmptyValueAddsNothing() throws Exception {
        RealServer.stage(run, ServerFixtures.artifacts(project), seed(""));
        try (var files = Files.list(run)) {
            assertThat(files.map(file -> file.getFileName().toString())).containsExactlyInAnyOrder("plugins", "server.properties");
        }
    }

    private void assertRefused(String value, String detail) {
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> seed(value));
        assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.SEED);
        assertThat(failure).hasMessageContaining(detail);
    }

    private ServerSeed seed(String value) {
        return ServerSeed.resolve(project, run, value);
    }

    private Path write(String file, String content) throws IOException {
        Path path = project.resolve(file);
        Files.createDirectories(path.getParent());
        return Files.writeString(path, content);
    }
}
