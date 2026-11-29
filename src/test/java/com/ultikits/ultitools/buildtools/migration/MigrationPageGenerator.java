package com.ultikits.ultitools.buildtools.migration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Renders the checked-in 7.0 upgrade page from the bundled migration table. */
public final class MigrationPageGenerator {
    static final String PAGE = "migration/7.0.md";
    static final Path SOURCE_PAGE = Path.of("src/main/agent-docs").resolve(PAGE);
    private static final Path TABLE = Path.of("compatibility/migrations.json");

    private MigrationPageGenerator() {}

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("Expected the framework repository directory");
        }
        Path repository = Path.of(args[0]);
        Path page = repository.resolve(SOURCE_PAGE);
        Files.createDirectories(page.getParent());
        Files.writeString(page, render(readTable(repository)));
    }

    static JsonNode readTable(Path repository) throws IOException {
        return new ObjectMapper().readTree(Files.readString(repository.resolve(TABLE)));
    }

    static String render(JsonNode table) {
        StringBuilder page = new StringBuilder("""
                <!-- Generated from compatibility/migrations.json. Do not edit by hand.
                Regenerate with: mvn test-compile exec:java@generate-migration-page
                -->
                # Migrating from UltiTools 6.x to 7.0

                This reference lists old names that can be recognized in module source.
                Some names were already removed during 6.x. The release shown for each
                name is when the removal or deprecation took effect, not when it was
                added to this reference.

                This is not a complete upgrade checklist: changes that require inspecting
                signatures, configuration or behavior are not identified by these names.
                See the [full upgrade guide](https://dev.ultikits.com/guide/advanced/upgrading-to-7)
                for build requirements, module admission and behavioral changes.
                """);
        for (JsonNode row : table.required("migrations")) {
            String anchor = row.required("migrationAnchor").asText();
            if (!anchor.startsWith(PAGE + "#")) {
                throw new IllegalArgumentException("Expected an anchor in " + PAGE + ": " + anchor);
            }
            page.append("\n<a id=\"").append(anchor.substring(PAGE.length() + 1)).append("\"></a>\n")
                    .append("## `").append(row.required("oldQualifiedName").asText()).append("`\n\n")
                    .append("**Status:** `").append(row.required("severity").asText()).append("` since ")
                    .append(row.required("since").asText()).append(".\n\n")
                    .append(row.required("replacement").asText().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                    .append('\n');
        }
        return page.toString();
    }
}
