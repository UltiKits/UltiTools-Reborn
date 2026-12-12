package com.ultikits.ultitools.annotations;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

class ScheduledFallbackJavadocTest {
    @Test
    void olderFrameworksCanStillRepeatTasksWithABoundDelay() throws IOException {
        String source = Files.readString(Path.of("src/main/java/com/ultikits/ultitools/annotations/Scheduled.java"));
        String docs = source.substring(source.indexOf("/**"), source.indexOf("*/"))
                .replaceAll("\\s+\\*\\s+", " ");
        assertTrue(docs.contains("UltiTools 6.2.x"), "Limit the fallback to releases that support @Scheduled");
        assertTrue(docs.contains("delayKey") && docs.contains("period = 1200")
                && docs.contains("repeats every 1,200 ticks"), "Missing repeating fallback for a bound delay");
        assertTrue(docs.contains("period = -1") && docs.contains("runs once"),
                "Missing one-shot fallback for the default period");
    }
}
