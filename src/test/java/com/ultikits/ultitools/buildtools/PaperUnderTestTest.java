package com.ultikits.ultitools.buildtools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.lang.module.ModuleDescriptor.Version;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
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

    /** Maven picks an older version than Paper asks for when a nearer library declares one. */
    @Test
    @DisplayName("Every library is at least as new as the one Paper brings")
    void librariesMatchPaper() throws IOException {
        Path paper = classPath().filter(entry -> entry.getFileName().toString().startsWith("paper-api-")).findFirst().orElseThrow();
        String pom = Files.readString(Path.of(paper.toString().replaceFirst("\\.jar$", ".pom")));
        var wanted = new TreeMap<String, String>();
        var dependency = Pattern.compile("<artifactId>([^<]+)</artifactId>\\s*<version>([^<]+)</version>\\s*<scope>").matcher(pom);
        while (dependency.find()) {
            wanted.put(dependency.group(1), dependency.group(2));
        }
        // Only the library loader of a server uses it.
        wanted.remove("maven-resolver-provider");
        assertThat(wanted).containsKeys("slf4j-api", "gson", "guava", "brigadier");
        TreeMap<String, List<String>> libraries = libraries();
        assertThat(wanted.entrySet()).filteredOn(library -> libraries.containsKey(library.getKey()))
                .allSatisfy(library -> assertThat(Version.parse(libraries.get(library.getKey()).getFirst())).as(library.getKey())
                        .isGreaterThanOrEqualTo(Version.parse(library.getValue())));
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
        classPath().map(entry -> JAR.matcher(entry.getFileName().toString())).filter(Matcher::matches)
                .forEach(name -> found.computeIfAbsent(name.group(1), library -> new ArrayList<>()).add(name.group(2)));
        return found;
    }

    private static Stream<Path> classPath() {
        return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator)).map(Path::of);
    }
}
