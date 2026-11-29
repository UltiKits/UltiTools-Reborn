package com.ultikits.ultitools.exceptions;

import org.jetbrains.annotations.ApiStatus;

import java.util.Objects;

/**
 * Formats an occurrence of an error as a description, a repair, and a documentation reference.
 * This does not change how exceptions store or display their messages.
 *
 * @param code the error code for this occurrence
 * @param whatHappened the caller's description of the failure, including the concrete subjects
 *                     (such as the affected class and field) when applicable
 */
@ApiStatus.Internal
public record Diagnostic(ErrorCode code, String whatHappened) {

    public Diagnostic {
        Objects.requireNonNull(code, "code");
        if (Objects.requireNonNull(whatHappened, "whatHappened").isBlank()) {
            throw new IllegalArgumentException("The diagnostic must describe what happened");
        }
    }

    /**
     * Renders this occurrence with a path relative to the UltiTools documentation bundle.
     *
     * @return the three-part diagnostic
     */
    public String render() {
        return "[" + code.getFormattedCode() + "] What happened: " + whatHappened
                + "\nHow to fix: " + code.getFixText()
                + "\nWhere to read: " + code.getDocumentationPath();
    }
}
