package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.assertj.core.api.Assertions.assertThat;

final class ServerFixtures {
    private ServerFixtures() {
    }

    static Path paperJar(Path jar) throws IOException {
        var manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.MAIN_CLASS, FakePaper.class.getName());
        String classEntry = FakePaper.class.getName().replace('.', '/') + ".class";
        try (var out = new JarOutputStream(Files.newOutputStream(jar), manifest);
             var clazz = FakePaper.class.getResourceAsStream("/" + classEntry)) {
            out.putNextEntry(new JarEntry(classEntry));
            clazz.transferTo(out);
            out.closeEntry();
        }
        return jar;
    }

    static Path jar(Path jar, String... entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (String entry : entries) {
                out.putNextEntry(new JarEntry(entry));
                out.write("fixture".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return jar;
    }

    static Path jar(Path jar, Map<String, String> entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return jar;
    }

    static ServerArtifacts artifacts(Path directory) throws IOException {
        return moduleArtifacts(jar(directory.resolve("resolved-framework.jar"), "paper-plugin.yml",
                "com/ultikits/ultitools/UltiTools.class"), jar(directory.resolve("example-module.jar"), "plugin.yml"));
    }

    static String kitVersion() throws IOException {
        var metadata = new Properties();
        try (var input = ServerFixtures.class.getResourceAsStream("/com/ultikits/ultitools/testkit/internal/testkit-version.properties")) {
            metadata.load(input);
        }
        return metadata.getProperty("version");
    }

    static Path frameworkJar(Path jar, String version) throws IOException {
        return jar(jar, Map.of("paper-plugin.yml", "name: UltiTools\nversion: " + version,
                "com/ultikits/ultitools/UltiTools.class", "fixture"));
    }

    static ServerArtifacts moduleArtifacts(Path framework, Path module) {
        return new ServerArtifacts(framework, module, UltiToolsServerTest.ProjectKind.MODULE, null, List.of());
    }

    static long awaitPid(Path directory, Duration timeout) throws IOException, InterruptedException {
        Path file = directory.resolve("paper.pid");
        long start = System.nanoTime();
        while (System.nanoTime() - start < timeout.toNanos()) {
            if (Files.isRegularFile(file)) {
                String pid = Files.readString(file).strip();
                if (!pid.isEmpty()) {
                    return Long.parseLong(pid);
                }
            }
            Thread.sleep(20);
        }
        throw new AssertionError("The fake Paper process did not publish its PID in " + directory);
    }

    static void assertStopped(long pid) {
        assertThat(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false)).as("Paper PID %s still alive", pid).isFalse();
    }
}
