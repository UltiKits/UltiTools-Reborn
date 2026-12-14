package com.ultikits.ultitools.manager;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigBindingJavadocTest {
    @ParameterizedTest
    @ValueSource(strings = {"annotations/Scheduled.java", "annotations/command/CmdCD.java", "manager/ConfigBindings.java"})
    void bindingDocsShowTheSevenXModuleFloor(String source) throws IOException {
        String text = Files.readString(Path.of("src/main/java/com/ultikits/ultitools", source));
        String javadoc = text.substring(text.indexOf("/**"), text.indexOf("*/"));
        assertFalse(javadoc.contains("api-version: 630"), "7.x refuses api-version: 630");
        assertTrue(javadoc.contains("api-version: 700"), "Missing 7.x minimum api-version: 700");
    }
}
