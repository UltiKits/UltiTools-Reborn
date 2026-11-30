package com.ultikits.ultitools.testkit.server;

import example.alsoinstall.moduleb.AlsoInstallModuleB;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.MODULE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AdditionalServerJarsTest {
    private static final String COORDINATE = "example.fixture:addon";
    private static final String MARKER = "META-INF/maven/example.fixture/addon/pom.properties";
    private static final String IDENTITY = "name: Addon\nmain: example.Addon\nversion: '1.0'\n";

    @TempDir
    Path project;

    @Test
    void resolvesCoordinateAndRelativePathsAndStagesEachDescriptorInItsOwnDirectory() throws Exception {
        Path module = jar("repository/renamed.jar", Map.of("plugin.yml", IDENTITY + "api-version: 700\n", MARKER, "version=1.0"));
        Path bukkit = jar("plain.jar", Map.of("plugin.yml", IDENTITY + "api-version: '26.3'\n"));
        Path paper = jar("lib/plain.jar", Map.of("paper-plugin.yml", IDENTITY));
        try (var loader = classpath(module.toUri().toURL())) {
            var artifacts = resolve(loader, COORDINATE, "plain.jar", "lib/plain.jar");
            Path plugins = Files.createDirectory(project.resolve("plugins"));
            artifacts.stageProject(plugins);
            artifacts.stageAdditional(plugins);
            assertThat(plugins.resolve("UltiTools/plugins/renamed.jar")).hasSameBinaryContentAs(module);
            assertThat(plugins.resolve("plain.jar")).hasSameBinaryContentAs(bukkit);
            assertThat(plugins.resolve("also-install-1-plain.jar")).hasSameBinaryContentAs(paper);
        }
    }

    @Test
    void stagesLegacyModulesAndPlainPluginsInDifferentServerDirectories() throws Exception {
        Path olderModule = jar("old-module.jar", Map.of("plugin.yml", IDENTITY + "api-version: 620\n"));
        Path futureModule = jar("future-module.jar", Map.of("plugin.yml", IDENTITY + "api-version: '2147483648'\n"));
        Path undeclaredModule = jar("undeclared-module.jar", Map.of("plugin.yml",
                IDENTITY.replace("example.Addon", AlsoInstallModuleB.class.getName())), AlsoInstallModuleB.class);
        Path plain = jar("legacy-plugin.jar", Map.of("plugin.yml", IDENTITY));
        try (var loader = classpath()) {
            var artifacts = resolve(loader, "old-module.jar", "future-module.jar", "undeclared-module.jar", "legacy-plugin.jar");
            Path server = Files.createDirectory(project.resolve("isolated-run"));
            RealServer.stage(server, artifacts);
            Path plugins = server.resolve("plugins");
            for (Path module : List.of(olderModule, futureModule, undeclaredModule)) {
                assertThat(plugins.resolve("UltiTools/plugins").resolve(module.getFileName())).hasSameBinaryContentAs(module);
                assertThat(plugins.resolve(module.getFileName())).doesNotExist();
            }
            assertThat(plugins.resolve(plain.getFileName())).hasSameBinaryContentAs(plain);
            assertThat(plugins.resolve("UltiTools/plugins").resolve(plain.getFileName())).doesNotExist();
        }
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    void rejectsBackslashesInPathsOnNonWindows() throws Exception {
        try (var loader = classpath()) {
            var failure = assertThrows(ServerDiagnostic.Failure.class, () -> resolve(loader, "lib\\addon.jar"));
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.ADDITIONAL_NOT_FOUND);
            assertThat(failure).hasMessageContaining("Use '/' as the path separator");
        }
    }

    @Test
    void reportsFrameworkCoordinateAsAlreadyInstalledWithoutMavenMetadata() throws Exception {
        try (var loader = classpath()) {
            var failure = assertThrows(ServerDiagnostic.Failure.class, () -> resolve(loader, "com.ultikits:UltiTools-API"));
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.ADDITIONAL_ALREADY_STAGED);
            assertThat(failure).hasMessageContaining("the framework JAR, which is already installed");
        }
    }

    @Test
    void rejectsMissingPathsAndCoordinatesAndIgnoresExplodedClasspathResources() throws Exception {
        Path classes = project.resolve("classes");
        Files.createDirectories(classes.resolve(MARKER).getParent());
        Files.writeString(classes.resolve(MARKER), "version=1.0");
        try (var loader = classpath(classes.toUri().toURL())) {
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_NOT_FOUND, "lib/missing");
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_NOT_FOUND, "missing.jar");
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_NOT_FOUND, COORDINATE);
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_NOT_FOUND, COORDINATE + ":1.0");
        }
    }

    @Test
    void rejectsCoordinatesWithMultipleMatchingJars() throws Exception {
        Path older = jar("repository/first.jar", Map.of(MARKER, "version=1.0"));
        Path newer = jar("repository/second.jar", Map.of(MARKER, "version=2.0"));
        try (var loader = classpath(older.toUri().toURL(), newer.toUri().toURL())) {
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_AMBIGUOUS, COORDINATE);
        }
    }

    @Test
    void rejectsJarsWithoutRecognisableRootDescriptors() throws Exception {
        jar("no-descriptor.jar", Map.of("nested/plugin.yml", IDENTITY));
        jar("invalid-descriptor.jar", Map.of("plugin.yml", "main: ["));
        jar("missing-identity.jar", Map.of("paper-plugin.yml", "name: NotAPlugin"));
        try (var loader = classpath()) {
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_DESCRIPTOR, "no-descriptor.jar");
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_DESCRIPTOR, "invalid-descriptor.jar");
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_DESCRIPTOR, "missing-identity.jar");
        }
    }

    @Test
    void rejectsProjectAndFrameworkJars() throws Exception {
        try (var loader = classpath()) {
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_ALREADY_STAGED, "./output/module.jar");
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_ALREADY_STAGED, "repository/framework.jar");
        }
    }

    @Test
    void rejectsRepeatedValuesAndCoordinatePathAliases() throws Exception {
        Path module = jar("repository/addon.jar", Map.of("plugin.yml", IDENTITY + "api-version: 700\n", MARKER, "version=1.0"));
        try (var loader = classpath(module.toUri().toURL())) {
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_DUPLICATE, COORDINATE, COORDINATE);
            assertDiagnostic(loader, ServerDiagnostic.ADDITIONAL_DUPLICATE, COORDINATE, "repository/./addon.jar");
        }
    }

    private void assertDiagnostic(URLClassLoader loader, ServerDiagnostic diagnostic, String... values) {
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> resolve(loader, values));
        assertThat(failure.diagnostic()).isEqualTo(diagnostic);
        assertThat(failure).hasMessageContaining("What happened:").hasMessageContaining("How to fix:")
                .hasMessageContaining(diagnostic.page());
    }

    private ServerArtifacts resolve(URLClassLoader dependencies, String... values) throws Exception {
        Path framework = ServerFixtures.jar(project.resolve("repository/framework.jar"), "paper-plugin.yml",
                "com/ultikits/ultitools/UltiTools.class");
        ServerFixtures.jar(project.resolve("output/module.jar"), "plugin.yml");
        try (var loader = new URLClassLoader(new URL[]{framework.toUri().toURL()}, dependencies)) {
            return ServerArtifacts.resolve(loader, project, "output/module.jar", MODULE, List.of(values));
        }
    }

    private static URLClassLoader classpath(URL... files) {
        return new URLClassLoader(files, null);
    }

    private Path jar(String filename, Map<String, String> entries, Class<?>... classes) throws IOException {
        Path path = project.resolve(filename);
        Files.createDirectories(path.getParent());
        try (var out = new JarOutputStream(Files.newOutputStream(path))) {
            for (var entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
            for (Class<?> type : classes) {
                String entry = type.getName().replace('.', '/') + ".class";
                out.putNextEntry(new JarEntry(entry));
                try (var content = type.getResourceAsStream("/" + entry)) {
                    content.transferTo(out);
                }
                out.closeEntry();
            }
        }
        return path;
    }
}
