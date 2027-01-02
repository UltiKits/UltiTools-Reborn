package com.ultikits.ultitools.compat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("a path below a file does not exist, on every Java version")
class FileChecksTest {

    @TempDir
    Path folder;

    @ParameterizedTest
    @ValueSource(strings = {"missing", "missing/below", "file/below", "file/far/below"})
    void missing(String name) throws IOException {
        Files.createFile(folder.resolve("file"));
        Path path = folder.resolve(name);
        assertThat(FileChecks.notExists(path)).isTrue();
        assertThatThrownBy(() -> FileChecks.attributes(path)).isInstanceOf(NoSuchFileException.class);
    }

    @Test
    void present() throws IOException {
        Path file = Files.createFile(folder.resolve("file"));
        assertThat(FileChecks.notExists(file)).isFalse();
        assertThat(FileChecks.attributes(file).isRegularFile()).isTrue();
        assertThat(FileChecks.attributes(folder).isDirectory()).isTrue();
    }

    /** The system refuses the name, so nobody knows. */
    @Test
    void aFailureOfAnotherKindStays() {
        Path path = folder.resolve("x".repeat(1_000));
        assertThat(FileChecks.notExists(path)).isFalse();
        assertThatThrownBy(() -> FileChecks.attributes(path)).isInstanceOf(IOException.class)
                .isNotInstanceOf(NoSuchFileException.class);
    }
}
