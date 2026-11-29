package com.ultikits.ultitools.exceptions;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DiagnosticTest {

    @Test
    void rendersOccurrenceWithItsFixAndPageInsideApiJar() {
        Diagnostic diagnostic = new Diagnostic(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                "Cannot inject Clock into report.DailyReport#clock.");

        assertThat(diagnostic.render()).isEqualTo("""
                [ULTI-2003] What happened: Cannot inject Clock into report.DailyReport#clock.
                How to fix: %s
                Where to read: META-INF/ultitools-docs/errors/ULTI-2003.md in the UltiTools-API JAR""".formatted(ErrorCode.DEPENDENCY_INJECTION_FAILED.getFixText()));
    }

    @Test
    void rejectsBlankOccurrence() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Diagnostic(ErrorCode.CONFIG_ERROR, " \n"));
    }
}
