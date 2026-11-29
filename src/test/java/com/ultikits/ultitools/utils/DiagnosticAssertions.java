package com.ultikits.ultitools.utils;

import com.ultikits.ultitools.exceptions.ErrorCode;

import static org.assertj.core.api.Assertions.assertThat;

public final class DiagnosticAssertions {
    private DiagnosticAssertions() { }

    public static void assertDiagnostic(String message, ErrorCode code, String... details) {
        var lines = message.split("\n", -1);
        assertThat(lines).hasSize(3);
        assertThat(lines[0]).startsWith("[" + code.getFormattedCode() + "] What happened: ").contains(details);
        assertThat(lines[1]).isEqualTo("How to fix: " + code.getFixText());
        assertThat(lines[2]).isEqualTo("Where to read: META-INF/ultitools-docs/errors/"
                + code.getFormattedCode() + ".md in the UltiTools-API JAR");
    }
}
