package com.ultikits.ultitools.testkit.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class ServerChoiceTest {
    private static final String JAVA = "ultitools.test.paperJava";
    private static final String DIGEST = "aB".repeat(32);
    @TempDir
    Path project;
    private String previousServer;
    private String previousJava;

    @BeforeEach
    void clearProperties() {
        previousServer = System.clearProperty(ServerChoice.PROPERTY);
        previousJava = System.clearProperty(JAVA);
    }

    @AfterEach
    void restoreProperties() {
        restore(ServerChoice.PROPERTY, previousServer);
        restore(JAVA, previousJava);
    }

    private static void restore(String name, String previous) {
        if (previous == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, previous);
        }
    }

    @Test
    void withoutThePropertiesTheNewestSupportedPaperRunsOnTheJavaOfTheTests() {
        assertThat(ServerChoice.fromProperty(project)).isEqualTo(ServerChoice.DEFAULT);
        assertThat(ServerChoice.DEFAULT.version()).isEqualTo(PaperTarget.BUILDS.lastEntry().getKey());
        assertThat(ServerChoice.DEFAULT.build()).isEqualTo(PaperTarget.BUILDS.lastEntry().getValue());
        assertThat(ServerProperties.javaExecutable()).hasParent(Path.of(System.getProperty("java.home"), "bin"));
    }

    @Test
    void aVersionMeansItsSupportedBuildAndABuildCanBeNamed() {
        assertThat(PaperTarget.BUILDS).isNotEmpty().allSatisfy((version, build) ->
                assertThat(choose(version)).isEqualTo(new ServerChoice(version, build, null, null)));
        assertThat(choose(" 26.4.1-103 ")).isEqualTo(new ServerChoice("26.4.1", 103, null, null))
                .hasToString("Paper 26.4.1 build 103");
        assertThat(choose("26.4.1-103").entry()).isEqualTo(Path.of("26.4.1", "103"));
    }

    @Test
    void aJarIsNamedByItsDigest() throws IOException {
        var remote = choose("https://example.org/server.jar#sha256=" + DIGEST);
        assertThat(remote.uri()).isEqualTo(URI.create("https://example.org/server.jar"));
        assertThat(remote.entry()).isEqualTo(Path.of("jar", DIGEST.toLowerCase(Locale.ROOT)));

        Path jar = ServerFixtures.paperJar(project.resolve("my server.jar"));
        var local = choose("my server.jar");
        assertThat(local).isEqualTo(choose(jar.toString()));
        assertThat(local.entry()).isEqualTo(Path.of("jar", PaperDownload.sha256(jar)));
    }

    @Test
    void aLocalJarRunsFromTheCacheAndTheOriginalDirectoryStaysClean() throws IOException {
        Path jar = ServerFixtures.paperJar(Files.createDirectory(project.resolve("libs")).resolve("server.jar"));
        // No server answers here, so any request would fail.
        var downloader = new PaperDownload(URI.create("http://127.0.0.1:1"), project.resolve("cache"), PaperDownload.DEFAULT_CONTACT);
        Path launcher = downloader.resolve(choose("libs/server.jar"));
        assertThat(launcher).startsWith(project.resolve("cache/jar")).hasSameBinaryContentAs(jar);
        assertThat(launcher.resolveSibling("bundle/bundle-steps.txt")).hasContent("patch-only\n");
        assertThat(jar.getParent()).isDirectoryNotContaining(file -> !file.equals(jar));
        RealServer.start(Files.createDirectory(project.resolve("run")), ServerFixtures.artifacts(project), launcher,
                Duration.ofSeconds(5)).stop(Duration.ofSeconds(5));
    }

    @Test
    void anUnusableValueIsNamedWithoutItsCredentials() {
        for (String value : List.of("26", "26.3-0", "26.3-", "26.3.build.258-stable", "latest", "missing.jar",
            "https://example.org/server.jar", "https://example.org/server.jar#sha256=123",
            "https://user:secret@example.org/server.jar#sha256=0000000000000000000000000000000000000000000000000000000000000000")) {
            assertThatThrownBy(() -> choose(value)).as(value).isInstanceOf(ServerDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-002", ServerChoice.PROPERTY).hasMessageNotContaining("secret");
        }
    }

    @Test
    void aVersionWithoutASupportedBuildListsTheSupportedOnes() {
        assertThatThrownBy(() -> choose("1.8.8"))
                .hasMessageContainingAll("1.8.8", "Supported: " + String.join(", ", PaperTarget.BUILDS.keySet()), "1.8.8-");
    }

    @Test
    void theChosenJavaMustBeAnInstallationDirectory() {
        System.setProperty(JAVA, System.getProperty("java.home"));
        assertThat(RealServer.javaCommand("-version").getFirst())
                .isEqualTo(ServerProperties.javaExecutable().toString()).startsWith(System.getProperty("java.home"));
        for (String value : new String[]{project.toString(), ServerProperties.javaExecutable().toString(), "invalid\0path"}) {
            System.setProperty(JAVA, value);
            assertThatThrownBy(ServerProperties::javaExecutable).isInstanceOf(ServerDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-002", JAVA, "bin/java");
            System.setProperty(JAVA, System.getProperty("java.home"));
        }
    }

    private ServerChoice choose(String value) {
        System.setProperty(ServerChoice.PROPERTY, value);
        return ServerChoice.fromProperty(project);
    }
}
