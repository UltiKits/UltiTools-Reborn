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
                How to fix: Register the missing dependency in the module's container; for automatic registration, check the scan packages and put @UltiToolsModule or @EnableAutoRegister on the module main class.
                Where to read: META-INF/ultitools-docs/errors/ULTI-2003.md in the UltiTools-API JAR""");
    }

    @Test
    void rejectsBlankOccurrence() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Diagnostic(ErrorCode.CONFIG_ERROR, " \n"));
    }
}
