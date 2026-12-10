package com.ultikits.ultitools.buildtools.agentdocs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Verify the documentation contract against the final shaded JAR, not the resource staging directory. */
@SuppressWarnings("PMD.ClassNamingConventions") // Maven Failsafe discovers *IT after package.
class PackagedDocsBundleIT {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PREFIX = "META-INF/ultitools-docs/";
    private static final String INDEX = "index.json";
    private static final String MIGRATIONS = "migration/migrations.json";
    private static final String MIGRATIONS_SCHEMA = "migration/migrations.schema.json";

    @Test
    void shadedArtifactContainsExactlyTheIndexedBundleForItsFrameworkVersion() throws IOException {
        String artifact = System.getProperty("runtimeGuardArtifact");
        String version = System.getProperty("docsBundleVersion");
        assertThat(artifact).as("Maven must provide its primary artifact path").isNotBlank();
        assertThat(version).as("Maven must provide the effective project version").isNotBlank();
        Path repository = Path.of(System.getProperty("basedir", "."));
        try (JarFile archive = new JarFile(artifact)) {
            JsonNode index = JSON.readTree(readEntry(archive, INDEX));
            JsonNode indexSchema = JSON.readTree(readEntry(archive, "index.schema.json"));
            assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(indexSchema).validate(index)).isEmpty();
            assertThat(index.get("frameworkVersion").textValue()).isEqualTo(version);
            List<String> files = new ArrayList<>();
            index.get("files").forEach(file -> files.add(file.textValue()));
            List<String> actual = archive.stream()
                    .filter(entry -> !entry.isDirectory() && entry.getName().startsWith(PREFIX))
                    .map(entry -> entry.getName().substring(PREFIX.length()))
                    .sorted()
                    .toList();
            assertThat(files).contains("README.md", INDEX, "index.schema.json", MIGRATIONS, MIGRATIONS_SCHEMA)
                    .containsExactlyElementsOf(actual)
                    .containsExactlyElementsOf(expectedPaths(repository.resolve("src/main/agent-docs")));
            assertThat(readEntry(archive, MIGRATIONS))
                    .isEqualTo(Files.readAllBytes(repository.resolve("compatibility/migrations.json")));
            assertThat(readEntry(archive, MIGRATIONS_SCHEMA))
                    .isEqualTo(Files.readAllBytes(repository.resolve("compatibility/migrations.schema.json")));
        }
    }

    @Test
    void sourcesArtifactContainsTheSameCompleteBundleAsTheShadedArtifact() throws IOException {
        Path artifact = Path.of(System.getProperty("runtimeGuardArtifact"));
        String sources = artifact.getFileName().toString().replaceFirst("\\.jar$", "-sources.jar");
        try (JarFile main = new JarFile(artifact.toFile()); JarFile source = new JarFile(artifact.resolveSibling(sources).toFile())) {
            List<String> mainPaths = main.stream()
                    .filter(entry -> !entry.isDirectory() && entry.getName().startsWith(PREFIX))
                    .map(entry -> entry.getName().substring(PREFIX.length())).toList();
            assertThat(source.stream().filter(entry -> !entry.isDirectory() && entry.getName().startsWith(PREFIX))
                    .map(entry -> entry.getName().substring(PREFIX.length())).toList())
                    .containsExactlyInAnyOrderElementsOf(mainPaths);
            for (String path : mainPaths) {
                assertThat(readEntry(source, path)).as(path).isEqualTo(readEntry(main, path));
            }
        }
    }

    private static List<String> expectedPaths(Path sources) throws IOException {
        try (Stream<Path> paths = Files.walk(sources)) {
            return Stream.concat(paths.filter(Files::isRegularFile)
                            .map(sources::relativize).map(path -> path.toString().replace(File.separatorChar, '/')),
                    Stream.of(INDEX, MIGRATIONS, MIGRATIONS_SCHEMA)).sorted().toList();
        }
    }

    private static byte[] readEntry(JarFile archive, String path) throws IOException {
        JarEntry entry = archive.getJarEntry(PREFIX + path);
        assertThat(entry).as(PREFIX + path).isNotNull();
        try (InputStream stream = archive.getInputStream(entry)) {
            return stream.readAllBytes();
        }
    }
}
