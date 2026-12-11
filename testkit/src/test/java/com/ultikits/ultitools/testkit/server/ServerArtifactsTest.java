package com.ultikits.ultitools.testkit.server;

import com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ServerArtifactsTest {
    @TempDir
    Path project;

    @Test
    void acceptsTheSameMajorMinorEvenWhenThePatchDiffers() throws Exception {
        Path framework = frameworkJar(ServerFixtures.kitVersion().replaceFirst("\\.\\d+(?:[-+].*)?$", ".99999"));
        Path module = ServerFixtures.jar(project.resolve("target/module.jar"), "plugin.yml");
        try (var loader = classpath(framework, module)) {
            assertThat(ServerArtifacts.resolve(loader, project, null, ProjectKind.MODULE).framework())
                    .isEqualTo(framework);
        }
    }

    @Test
    void rejectsAFrameworkFromAnotherMinorAndNamesBothVersions() throws Exception {
        String version = "9999.0.9";
        Path framework = frameworkJar(version);
        Path module = ServerFixtures.jar(project.resolve("target/module.jar"), "plugin.yml");
        try (var loader = classpath(framework, module)) {
            var failure = assertThrows(ServerDiagnostic.Failure.class,
                    () -> ServerArtifacts.resolve(loader, project, null, ProjectKind.MODULE));
            assertThat(failure).hasMessageContainingAll("[ULTI-TEST-SERVER-003]", "UltiTools-API " + version,
                    "ultitools-testkit " + ServerFixtures.kitVersion(), "9999.0.x");
        }
    }

    @Test
    void descriptorWithDuplicateKeysUsesTheLastValue() throws Exception {
        String yaml = "name: FirstName\nname: LastName\nmain: example.Plugin\nversion: '1.0.0'\n";
        Path artifact = ServerFixtures.jar(project.resolve("duplicate.jar"),
                Map.of("plugin.yml", yaml, "paper-plugin.yml", yaml));
        try (var jar = new ZipFile(artifact.toFile())) {
            for (String descriptor : new String[]{"plugin.yml", "paper-plugin.yml"}) {
                assertThat(ServerArtifacts.readDescriptor(jar, descriptor)).isInstanceOfSatisfying(Map.class,
                        metadata -> assertThat(metadata.get("name")).isEqualTo("LastName"));
            }
        }
    }

    @Test
    void usesTheResolvedFrameworkAndThePackagedModuleNotOtherJarsInTarget() throws Exception {
        Path framework = frameworkJar();
        Path module = ServerFixtures.jar(project.resolve("target/a custom final name.jar"), "plugin.yml");
        ServerFixtures.jar(project.resolve("target/stale-module.jar"), "plugin.yml");
        ServerFixtures.jar(project.resolve("target/a custom final name-sources.jar"), "plugin.yml");
        Path other = ServerFixtures.jar(project.resolve("repository/dependency.jar"), "plugin.yml");
        try (var classpath = classpath(framework, module, other)) {
            assertThat(ServerArtifacts.resolve(classpath, project, null, ProjectKind.MODULE))
                    .isEqualTo(ServerFixtures.moduleArtifacts(framework, module));
        }
    }

    @Test
    void missingPackagedModuleFailsUntilTheExactJarIsProvided() throws Exception {
        Path framework = frameworkJar();
        Path classes = Files.createDirectories(project.resolve("target/classes"));
        Files.writeString(classes.resolve("plugin.yml"), "fixture");
        Path module = ServerFixtures.jar(project.resolve("output/module.jar"), "plugin.yml");
        try (var classpath = classpath(framework, classes)) {
            var failure = assertThrows(ServerDiagnostic.Failure.class, () -> ServerArtifacts.resolve(classpath, project, null, ProjectKind.MODULE));
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.ARTIFACT);
            assertThat(failure).hasMessageContaining("mvn verify").hasMessageContaining("ultitools.test.moduleJar");
            assertThat(ServerArtifacts.resolve(classpath, project, "output/module.jar", ProjectKind.MODULE))
                    .isEqualTo(ServerFixtures.moduleArtifacts(framework, module));
        }
    }

    private Path frameworkJar() throws Exception {
        return frameworkJar(ServerFixtures.kitVersion());
    }

    private Path frameworkJar(String version) throws Exception {
        return ServerFixtures.frameworkJar(project.resolve("repository/UltiTools-API-resolved.jar"), version);
    }

    private static URLClassLoader classpath(Path... files) throws Exception {
        var urls = new URL[files.length];
        for (int i = 0; i < files.length; i++) {
            urls[i] = files[i].toUri().toURL();
        }
        return new URLClassLoader(urls, null);
    }
}
