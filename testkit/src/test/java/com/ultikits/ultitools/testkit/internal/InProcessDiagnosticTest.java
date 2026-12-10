package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.stream.StreamSupport;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

class InProcessDiagnosticTest {
    private static final String BUNDLE = "/META-INF/ultitools-docs/";
    private static final String PAGE_PREFIX = "errors/ULTI-TEST-INPROC-";

    @Test
    void everyDiagnosticHasOnePackagedPageAndIndexEntry() throws Exception {
        var pages = Arrays.stream(InProcessDiagnostic.values()).map(diagnostic -> {
            String message = diagnostic.message("Test diagnostic");
            String code = message.substring(1, message.indexOf(']'));
            String page = "errors/" + code + ".md";
            assertThat(message).contains("Where to read: META-INF/ultitools-docs/" + page);
            return page;
        }).toList();
        assertThat(pages).doesNotHaveDuplicates().contains(PAGE_PREFIX + "013.md");
        for (String page : pages) {
            try (var stream = InProcessDiagnostic.class.getResourceAsStream(BUNDLE + page)) {
                assertThat(stream).as(page).isNotNull();
                assertThat(new String(stream.readAllBytes(), StandardCharsets.UTF_8))
                        .startsWith("# " + page.substring("errors/".length(), page.length() - ".md".length()) + " — ");
            }
        }
        try (var stream = InProcessDiagnostic.class.getResourceAsStream(BUNDLE + "index.json")) {
            assertThat(stream).isNotNull();
            var index = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var indexed = StreamSupport.stream(index.getAsJsonArray("files").spliterator(), false)
                    .map(element -> element.getAsString()).filter(path -> path.startsWith(PAGE_PREFIX)).toList();
            assertThat(indexed).containsExactlyInAnyOrderElementsOf(pages);
        }
    }

    @Test
    void missingPaperApiNamesTheGradleTestConfiguration() {
        assertThat(InProcessDiagnostic.PAPER_API_MISSING.message("Missing Paper API"))
                .contains("ULTI-TEST-INPROC-018", "In Gradle, also add it to testImplementation.");
    }
}
