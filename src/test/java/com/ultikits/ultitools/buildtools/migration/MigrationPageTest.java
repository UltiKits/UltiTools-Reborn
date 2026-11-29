package com.ultikits.ultitools.buildtools.migration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationPageTest {
    private static final Path REPOSITORY = Path.of(System.getProperty("basedir", "."));
    private static final Pattern PAGE_ANCHOR = Pattern.compile("(?m)^<a id=\"([A-Za-z0-9_-]+)\"></a>$");
    private static final String REMOVED_EXECUTOR = "com.ultikits.ultitools.abstracts.AbstractCommandExecutor";

    @Test
    void committedPageMatchesTableAndExposesEachUniqueAnchor() throws IOException {
        JsonNode table = MigrationPageGenerator.readTable(REPOSITORY);
        String page = Files.readString(REPOSITORY.resolve(MigrationPageGenerator.SOURCE_PAGE));
        assertThat(page).as("regenerate the committed migration page after editing the table")
                .isEqualTo(MigrationPageGenerator.render(table));

        Set<String> oldNames = new HashSet<>();
        Set<String> anchors = new HashSet<>();
        for (JsonNode row : table.required("migrations")) {
            String oldName = row.required("oldQualifiedName").asText();
            assertThat(oldNames.add(oldName)).as("unique migration name: %s", oldName).isTrue();
            if (REMOVED_EXECUTOR.equals(oldName)) {
                assertThat(row.required("severity").asText()).isEqualTo("removed");
            }
            assertThat(row.required("oldSimpleName").asText())
                    .isEqualTo(oldName.substring(Math.max(oldName.lastIndexOf('.'), oldName.lastIndexOf('#')) + 1));
            String anchor = row.required("migrationAnchor").asText();
            assertThat(anchors.add(anchor)).as("unique migration anchor: %s", anchor).isTrue();
        }
        assertThat(oldNames).contains(REMOVED_EXECUTOR);
        assertThat(PAGE_ANCHOR.matcher(page).results()
                .map(match -> MigrationPageGenerator.PAGE + "#" + match.group(1)).toList())
                .containsExactlyInAnyOrderElementsOf(anchors);
    }
}
