package com.ultikits.ultitools.exceptions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ErrorCodeDocumentationTest {
    private static final Path BUNDLE = Path.of(System.getProperty("basedir", "."), "src/main/agent-docs");
    private static final String FIX_HEADING = "## How to fix";

    @Test
    void errorPagesAndEnumCodesMatchOneToOne() throws IOException {
        Path errors = BUNDLE.resolve("errors");
        List<Path> expected = Arrays.stream(ErrorCode.values())
                .map(code -> errors.resolve(code.getFormattedCode() + ".md"))
                .toList();
        try (Stream<Path> pages = Files.walk(errors)) {
            assertThat(pages.filter(Files::isRegularFile).toList())
                    .containsExactlyInAnyOrderElementsOf(expected);
        }
    }

    @ParameterizedTest
    @EnumSource(ErrorCode.class)
    void errorPageIdentifiesTheCodeAndUsesItsExactFixText(ErrorCode code) throws IOException {
        assertThat(code.getFixText()).isNotBlank();
        assertThat(code.getDocumentationPath()).isEqualTo("errors/" + code.getFormattedCode() + ".md");
        String page = Files.readString(BUNDLE.resolve(code.getDocumentationPath()));
        String[] sections = page.split("\\R" + FIX_HEADING + "\\R", -1);
        assertThat(sections).hasSize(2);
        assertThat(page.lines().findFirst()).contains("# " + code.getFormattedCode() + ": " + code.getDefaultMessage());
        String[] description = sections[0].split("\\R## What it means\\R", -1);
        assertThat(description).hasSize(2);
        assertThat(description[0]).doesNotContain("## Typical causes");
        String[] meaningAndCauses = description[1].split("\\R## Typical causes\\R", -1);
        assertThat(meaningAndCauses).hasSize(2).allSatisfy(body -> assertThat(body).isNotBlank());
        if (code == ErrorCode.MODULE_DUPLICATE_COPY) {
            // Discovery uses the default fix. Live registration supplies a different one via renderWithFix.
            assertThat(sections[1].strip().split("\\R\\R")).containsExactly(
                    "### Duplicate JARs at startup", code.getFixText(),
                    "### Live registration through `PluginManager.register(...)`",
                    "The replacement version must be strictly higher than the registered version.");
        } else {
            assertThat(sections[1].strip()).isEqualTo(code.getFixText());
        }
    }

    @Test
    void failedCommitFixRequiresCheckingTheOutcomeBeforeRetry() {
        assertThat(ErrorCode.TRANSACTION_FAILED.getFixText())
                .contains("SQLite", "MySQL", "outcome is unknown", "re-read", "conditional write", "before retrying",
                        "whole unit of work");
    }

    @Test
    void configConstructionFixExplainsWhenTheNoArgConstructorIsUsed() {
        assertThat(ErrorCode.CONFIG_VALIDATION_FAILED.getFixText())
                .contains("declares a (String) constructor", "has no (String) constructor", "no-arg constructor");
    }

    @Test
    void deferredCommandFixExplainsBothStartupPaths() {
        assertThat(ErrorCode.COMMAND_REGISTRATION_DEFERRED.getFixText())
                .contains("module startup", "external plugin", "UltiToolsAPI.connect(this)", "onEnable()");
    }
}
