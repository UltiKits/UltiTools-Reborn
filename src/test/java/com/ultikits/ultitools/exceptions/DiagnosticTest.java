package com.ultikits.ultitools.exceptions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class DiagnosticTest {

    @Test
    void findInSkipsAThrowingErrorCodeAccessorAndKeepsInspectingCauses() {
        var nested = new ConfigurationException(ErrorCode.CONFIG_PARSE_FAILED, "Invalid YAML");
        var wrapper = new ContainerException(ErrorCode.PLUGIN_LOAD_FAILED, "Wrapper", nested) {
            @Override public ErrorCode getErrorCode() { throw new IllegalStateException("Unusable accessor"); }
        };

        assertThat(Diagnostic.findIn(wrapper)).contains(new Diagnostic(ErrorCode.CONFIG_PARSE_FAILED, "Invalid YAML"));
    }

    @Test
    void rendersOccurrenceWithItsFixAndPageInsideApiJar() {
        Diagnostic diagnostic = new Diagnostic(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                "Cannot inject Clock into report.DailyReport#clock.");

        assertThat(diagnostic.render()).isEqualTo("""
                [ULTI-2003] What happened: Cannot inject Clock into report.DailyReport#clock.
                How to fix: %s
                Where to read: META-INF/ultitools-docs/errors/ULTI-2003.md in the UltiTools-API JAR""".formatted(ErrorCode.DEPENDENCY_INJECTION_FAILED.getFixText()));
    }

    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"UNKNOWN_ERROR", "BEAN_CREATION_FAILED", "DATA_ACCESS_ERROR",
            "COMMAND_ERROR", "CONFIG_ERROR", "PLUGIN_ERROR", "WEBSOCKET_ERROR"})
    void areaFallbackDoesNotOverrideSiteOrHideASpecificNestedCode(ErrorCode areaFallback) {
        ErrorCode site = ErrorCode.BEAN_POST_CONSTRUCT_FAILED;
        ErrorCode specific = ErrorCode.DATA_QUERY_FAILED;
        assertThat(Diagnostic.fromCause(site, "Callback failed", new ContainerException(areaFallback, "Generic")).code())
                .isEqualTo(site);
        var nested = new DataAccessException(specific, "Specific");
        assertThat(Diagnostic.fromCause(site, "Callback failed",
                new ContainerException(areaFallback, "Generic", nested)).code()).isEqualTo(specific);
    }

    @Test
    void getMessagePreservesSingleRenderedCode() {
        assertThat(renderedException().getMessage()).containsOnlyOnce("[ULTI-2003]")
                .startsWith("[ULTI-2003] What happened: ");
    }

    @Test
    void getFormattedMessageDoesNotAddASecondCode() {
        var failure = renderedException();
        assertThat(failure.getFormattedMessage()).containsOnlyOnce("[ULTI-2003]").isEqualTo(failure.getMessage());
    }

    @Test
    void toStringDoesNotAddASecondCode() {
        var failure = renderedException();
        assertThat(failure.toString()).containsOnlyOnce("[ULTI-2003]")
                .isEqualTo("ContainerException: " + failure.getMessage());
    }

    private static ContainerException renderedException() {
        var diagnostic = new Diagnostic(ErrorCode.DEPENDENCY_INJECTION_FAILED, "Cannot inject a Clock bean.");
        return diagnostic.asContainerException(new IllegalStateException("Missing bean"));
    }

    @Test
    void uncodedReflectiveInvocationUsesTheInvokedFailureInTheDiagnostic() {
        var cause = new IllegalArgumentException("Missing constructor argument for report.DailyReport#clock");
        var outer = new java.lang.reflect.InvocationTargetException(cause);

        Diagnostic diagnostic = Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED, "Cannot initialize daily-report.jar", outer);
        assertThat(diagnostic.whatHappened()).isEqualTo("Cannot initialize daily-report.jar: " + cause.getMessage());
        DiagnosticAssertions.assertDiagnostic(diagnostic.render(), ErrorCode.PLUGIN_LOAD_FAILED,
                "daily-report.jar", cause.getMessage());
    }

    @Test
    void rejectsBlankOccurrence() {
        assertThatIllegalArgumentException().isThrownBy(() -> new Diagnostic(ErrorCode.CONFIG_ERROR, " \n"));
    }
}
