package com.ultikits.ultitools.exceptions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Assertions for diagnostics emitted by real module-loading paths. */
public final class ModuleDiagnosticAssertions {
    private ModuleDiagnosticAssertions() {
    }

    public static void assertDiagnostic(String message, ErrorCode code, String... subjects) {
        List<String> lines = message.lines().toList();
        assertThat(lines).as("diagnostic lines").hasSizeGreaterThanOrEqualTo(3);
        assertThat(lines.getFirst()).startsWith("[" + code.getFormattedCode() + "] What happened: ")
                .contains(subjects);
        assertThat(lines.subList(lines.size() - 2, lines.size())).containsExactly(
                "How to fix: " + code.getFixText(),
                "Where to read: META-INF/ultitools-docs/errors/" + code.getFormattedCode()
                        + ".md in the UltiTools-API JAR");
    }
}
