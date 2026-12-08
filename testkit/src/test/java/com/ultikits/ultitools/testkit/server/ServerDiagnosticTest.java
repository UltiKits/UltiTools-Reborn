package com.ultikits.ultitools.testkit.server;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

class ServerDiagnosticTest {
    private static final String BUNDLE = "/META-INF/ultitools-docs/";

    @Test
    void unrelatedConfigurationErrorDoesNotSuggestChangingProjectKind() {
        assertThat(ServerDiagnostic.CONFIGURATION.message("Paper startup and shutdown timeouts must be positive."))
                .doesNotContain("project kind");
    }

    @Test
    void everyCodeHasThreePartsAndOnePackagedPage() throws Exception {
        var pages = Arrays.stream(ServerDiagnostic.values()).map(ServerDiagnostic::page).toList();
        assertThat(pages).doesNotHaveDuplicates();
        for (ServerDiagnostic diagnostic : ServerDiagnostic.values()) {
            assertThat(diagnostic.message("Specific error context")).contains("What happened: Specific error context",
                    "How to fix: ", "Where to read: META-INF/ultitools-docs/" + diagnostic.page());
            try (var stream = ServerDiagnostic.class.getResourceAsStream(BUNDLE + diagnostic.page())) {
                assertThat(stream).as(diagnostic.page()).isNotNull();
                assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8)).startsWith("# "
                        + diagnostic.page().replace("errors/", "").replace(".md", "") + ":");
            }
        }
        try (var stream = ServerDiagnostic.class.getResourceAsStream(BUNDLE + "index.json")) {
            assertThat(stream).isNotNull();
            var index = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            assertThat(index.get("frameworkVersion").getAsString()).matches("[0-9]+\\.[0-9]+\\.[0-9]+.*");
            assertThat(index.get("formatVersion").getAsInt()).isEqualTo(1);
            var indexedPages = StreamSupport.stream(index.getAsJsonArray("files").spliterator(), false)
                    .map(element -> element.getAsString()).filter(path -> path.startsWith("errors/ULTI-TEST-SERVER-")).toList();
            assertThat(indexedPages).containsExactlyInAnyOrderElementsOf(pages);
        }
    }
}
