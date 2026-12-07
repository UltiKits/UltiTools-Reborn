package com.ultikits.ultitools.exceptions;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Shared checks for the occurrence and the guidance rendered by Diagnostic. */
public final class DiagnosticAssertions {
    private DiagnosticAssertions() { }

    public static void assertSingleLineDiagnostic(String message, ErrorCode code, String... subjects) {
        assertThat(message.split("\n", -1)).hasSize(3);
        assertDiagnostic(message, code, subjects);
    }

    public static void assertDiagnostic(String message, ErrorCode code, String... subjects) {
        List<String> lines = message.lines().toList();
        assertThat(lines).as("diagnostic lines").hasSizeGreaterThanOrEqualTo(3);
        assertThat(lines.getFirst()).startsWith(Diagnostic.prefix(code)).contains(subjects);
        assertThat(lines.get(lines.size() - 2)).isEqualTo("How to fix: " + code.getFixText());
        var expected = new Diagnostic(code, "example").render().lines().skip(1).toList();
        assertThat(lines.subList(lines.size() - 2, lines.size())).isEqualTo(expected);
    }
}
