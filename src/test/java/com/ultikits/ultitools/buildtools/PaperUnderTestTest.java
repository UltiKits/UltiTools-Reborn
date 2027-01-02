package com.ultikits.ultitools.buildtools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.lang.module.ModuleDescriptor.Version;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Maven replaces the server of the test class path ({@code classpathDependencyExcludes} in {@code pom.xml}). A library
 * that is forgotten there stays in its old version beside the new one and hides it.
 */
@DisplayName("The tests run against one whole server version")
class PaperUnderTestTest {

    private static final Pattern JAR = Pattern.compile("(.+?)-(\\d.*)\\.jar");

    @Test
    @DisplayName("Paper, MockBukkit and Adventure belong together")
    void theServerMatchesItsMock() {
        TreeMap<String, List<String>> libraries = libraries();
        String paper = libraries.get("paper-api").getFirst();
        boolean oldest = paper.startsWith("1.21.8-");
        assertThat(paper).startsWith(oldest ? "1.21.8-" : newestSupported() + ".build.");
        assertThat(libraries.headMap("mockbukkit-w").tailMap("mockbukkit-v").keySet())
                .containsExactly(oldest ? "mockbukkit-v1.21" : "mockbukkit-v" + newestSupported());
        for (String module : List.of("api", "key", "text-minimessage", "text-serializer-gson", "text-serializer-plain")) {
            assertThat(libraries.get("adventure-" + module)).as(module).containsExactly(oldest ? "4.24.0" : "5.2.0");
        }
    }

    @Test
    @DisplayName("No library hides a newer version of itself")
    void noLibraryIsLeftBehind() {
        assertThat(libraries().entrySet()).filteredOn(library -> library.getValue().stream().map(Version::parse)
                .anyMatch(version -> version.compareTo(Version.parse(library.getValue().getFirst())) > 0)).isEmpty();
    }

    private static String newestSupported() {
        try (var file = PaperUnderTestTest.class.getResourceAsStream("/tested-paper.properties")) {
            return new String(file.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .filter(line -> line.matches("[0-9.]+=\\d+")).reduce((first, last) -> last).orElseThrow().split("=")[0];
        } catch (IOException unreadable) {
            throw new AssertionError(unreadable);
        }
    }

    /** The versions of each library in the order of the class path. */
    private static TreeMap<String, List<String>> libraries() {
        var found = new TreeMap<String, List<String>>();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            var name = JAR.matcher(Path.of(entry).getFileName().toString());
            if (name.matches()) {
                found.computeIfAbsent(name.group(1), library -> new ArrayList<>()).add(name.group(2));
            }
        }
        return found;
    }
}
