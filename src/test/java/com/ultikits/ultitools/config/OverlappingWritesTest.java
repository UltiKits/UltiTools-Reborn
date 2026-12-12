package com.ultikits.ultitools.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OverlappingWritesTest {
    @TempDir Path directory;

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true", "false,false"})
    void rejectsConflictsBeforePublication(boolean crashSafe, boolean childFirst) throws IOException {
        String original = "a:\n  x: 1\n";
        Path file = Files.writeString(directory.resolve("settings.yml"), original);
        OperatorFiles.Snapshot snapshot = OperatorFiles.read(file.toFile());
        Map<List<String>, Object> values = new LinkedHashMap<>();
        if (childFirst) {
            values.put(Arrays.asList("a", "x"), 2);
        }
        values.put(Arrays.asList("a"), Map.of("x", 1));
        values.put(Arrays.asList("a", "x"), 2);
        assertThatThrownBy(() -> {
            if (crashSafe) {
                CrashSafeYamlFiles.write(snapshot, values);
            } else {
                OperatorFiles.write(snapshot, values);
            }
        }).isInstanceOf(IllegalArgumentException.class);
        assertThat(Files.readString(file)).isEqualTo(original);
    }

    @Test
    void distinguishesMissingFromNullWithinACompleteParent() throws IOException {
        Path file = Files.writeString(directory.resolve("settings.yml"), "a:\n  b.c:\n    x: null\n");
        OperatorFiles.Snapshot snapshot = OperatorFiles.read(file.toFile());
        Map<List<String>, Object> values = new LinkedHashMap<>();
        values.put(Arrays.asList("a"), Map.of("b.c", java.util.Collections.singletonMap("x", null)));
        values.put(Arrays.asList("a", "b.c", "x"), null);
        assertThat(OperatorFiles.write(snapshot, values)).isEqualTo(OperatorFiles.WriteResult.UNCHANGED);
        assertThat(CrashSafeYamlFiles.write(snapshot, values)).isEqualTo(OperatorFiles.WriteResult.UNCHANGED);
        values.put(Arrays.asList("a", "b.c", "missing"), null);
        Files.delete(file);
        assertThatThrownBy(() -> OperatorFiles.write(snapshot, values)).isInstanceOf(IllegalArgumentException.class);
    }
}
