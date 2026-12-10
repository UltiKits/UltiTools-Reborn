package com.ultikits.ultitools.buildtools.agentdocs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class GenerateDocsIndexTest {
    private static final Path GENERATOR = Path.of("src/main/buildtools/com/ultikits/ultitools/buildtools/agentdocs/GenerateDocsIndex.java")
            .toAbsolutePath();

    @TempDir
    Path bundle;

    @Test
    void refusesMissingBundleDirectory() throws Exception {
        assertRefused(bundle.resolve("missing"), "Missing bundle directory");
    }

    @Test
    @EnabledOnOs({OS.LINUX, OS.MAC})
    void refusesUnreadableFile() throws Exception {
        writeMigrationTable();
        Path file = Files.writeString(bundle.resolve("unreadable.md"), "not readable");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        try {
            assumeFalse(Files.isReadable(file), "test user can read files regardless of Unix permission bits");
            assertRefused(bundle, "Unreadable bundle file: unreadable.md");
        } finally {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void refusesFilenameWithInvalidUtf8Bytes() throws Exception {
        writeMigrationTable();
        Process touch = new ProcessBuilder("bash", "-c", "touch -- \"$1/\"$'invalid-\\xff.md'", "fixture", bundle.toString())
                .inheritIO().start();
        assertThat(touch.waitFor(10, TimeUnit.SECONDS)).isTrue();
        assertThat(touch.exitValue()).isZero();
        assertRefused(bundle, "Invalid bundle path: invalid-");
    }

    private void writeMigrationTable() throws IOException {
        Files.createDirectory(bundle.resolve("migration"));
        Files.writeString(bundle.resolve("migration/migrations.json"), "{}");
    }

    private static void assertRefused(Path input, String diagnostic) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        // The test JVM supplies the executable; fixture paths are separate arguments and no shell is used.
        // nosemgrep: java.lang.security.audit.command-injection-process-builder.command-injection-process-builder
        Process process = new ProcessBuilder(java, GENERATOR.toString(), input.toString(), "7.7.0")
                .redirectErrorStream(true).start();
        assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.exitValue()).as(output).isNotZero();
        assertThat(output).contains(diagnostic);
        assertThat(input.resolve("index.json")).doesNotExist();
    }
}
