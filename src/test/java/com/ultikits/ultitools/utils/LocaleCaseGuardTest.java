package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class LocaleCaseGuardTest {
    private static final Pattern IMPLICIT = Pattern.compile(
            "::\\s*to(?:Lower|Upper)Case\\b"
            + "|\\.\\s*to(?:Lower|Upper)Case\\s*\\(\\s*(?:(?:java\\.util\\.)?Locale\\.getDefault\\(\\)\\s*)?\\)");

    @Test
    void detectsDefaultLocaleAndMethodReferences() {
        assertThat("name.toLowerCase(Locale.getDefault())").containsPattern(IMPLICIT);
        assertThat("String::toUpperCase").containsPattern(IMPLICIT);
        assertThat("name.toLowerCase()").containsPattern(IMPLICIT);
        assertThat("name.toLowerCase(Locale.ROOT)").doesNotContainPattern(IMPLICIT);
    }

    @Test
    void productionCaseConversionsSpecifyLocale() throws IOException {
        var violations = new ArrayList<Path>();
        try (var paths = Files.walk(Path.of("src/main"))) {
            var sources = paths.filter(path -> path.toString().endsWith(".java")).toList();
            assertThat(sources).isNotEmpty();
            for (var source : sources) {
                if (IMPLICIT.matcher(Files.readString(source)).find()) violations.add(source);
            }
        }
        assertThat(violations).isEmpty();
    }
}
