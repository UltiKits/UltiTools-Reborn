package com.ultikits.ultitools.buildtools.agentdocs;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class DocsBundleSchemaTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final SchemaRegistry SCHEMAS = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
    private static final Path REPOSITORY = Path.of(System.getProperty("basedir", "."));
    private static final String MIGRATION_SAMPLE = """
            {
              "formatVersion": 1,
              "migrations": [{
                "oldQualifiedName": "example.LegacyType",
                "oldSimpleName": "LegacyType",
                "kind": "class",
                "replacement": "Use example.CurrentType.",
                "since": "7.0.0",
                "migrationAnchor": "migration/7.0.md#legacy-type",
                "severity": "removed"
              }]
            }
            """;

    @Test
    void indexSchemaAcceptsRelativeFileStringsAndRejectsInvalidPaths() throws IOException {
        Schema schema = schema("src/main/agent-docs/index.schema.json");
        String sample = """
                {
                  "frameworkVersion": "7.1.0-SNAPSHOT",
                  "formatVersion": 1,
                  "files": ["README.md", "errors/ULTI-1000.md", "index.json"]
                }
                """;
        assertThat(schema.validate(JSON.readTree(sample))).isEmpty();
        assertThat(schema.validate(JSON.readTree(sample.replace("errors/ULTI-1000.md", "/errors/ULTI-1000.md"))))
                .isNotEmpty();
        assertThat(schema.validate(JSON.readTree(sample.replace("errors/ULTI-1000.md", "index.json"))))
                .isNotEmpty();
        assertThat(schema.validate(JSON.readTree(sample.replace("index.json", "index.schema.json"))))
                .isNotEmpty();
    }

    @Test
    void migrationSchemaAcceptsSampleAndRepositoryTable() throws IOException {
        Schema schema = schema("compatibility/migrations.schema.json");
        assertThat(schema.validate(JSON.readTree(MIGRATION_SAMPLE))).isEmpty();
        assertThat(schema.validate(JSON.readTree(Files.readString(REPOSITORY.resolve("compatibility/migrations.json")))))
                .isEmpty();
    }

    @Test
    void migrationSchemaRejectsUnknownSeverityAndMissingPageFragment() throws IOException {
        Schema schema = schema("compatibility/migrations.schema.json");
        assertThat(schema.validate(JSON.readTree(MIGRATION_SAMPLE.replace("removed", "warning")))).isNotEmpty();
        assertThat(schema.validate(JSON.readTree(MIGRATION_SAMPLE.replace("#legacy-type", "")))).isNotEmpty();
    }

    private static Schema schema(String path) throws IOException {
        return SCHEMAS.getSchema(JSON.readTree(Files.readString(REPOSITORY.resolve(path))));
    }
}
