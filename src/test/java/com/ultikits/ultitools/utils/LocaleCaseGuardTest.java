package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class LocaleCaseGuardTest {
    @Test
    void productionCaseConversionsSpecifyLocale() throws IOException {
        var implicit = Pattern.compile("\\.\\s*to(?:Lower|Upper)Case\\s*\\(\\s*\\)");
        var violations = new ArrayList<Path>();
        try (var paths = Files.walk(Path.of("src/main"))) {
            var sources = paths.filter(path -> path.toString().endsWith(".java")).toList();
            assertThat(sources).isNotEmpty();
            for (var source : sources) {
                if (implicit.matcher(Files.readString(source)).find()) violations.add(source);
            }
        }
        assertThat(violations).isEmpty();
    }
}
