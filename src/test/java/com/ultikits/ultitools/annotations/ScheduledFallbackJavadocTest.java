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
        int start = docs.indexOf("<p>In UltiTools 6.2.x");
        assertTrue(start >= 0, "Limit the fallback to releases that support @Scheduled");
        String fallback = docs.substring(start, docs.indexOf("<h3>", start));
        assertTrue(fallback.contains("ignores the binding elements and uses the literal or default values"
                + " of {@link #delay()} and {@link #period()}"), "Missing binding fallback rule");
        assertTrue(fallback.contains("{@code delayKey = \"start.delay\"} and {@code period = 1200}"
                + " uses the default delay of zero and repeats every 1,200 ticks"),
                "Missing repeating fallback for a bound delay");
        assertTrue(fallback.contains("both timings are bound, so the task uses the defaults"
                + " ({@code delay = 0} and {@code period = -1}) and runs once"),
                "Missing one-shot fallback for the default period");
    }
}
