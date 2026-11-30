package com.ultikits.ultitools.exceptions;

import org.jetbrains.annotations.ApiStatus;

import java.util.Collections;
import java.util.IdentityHashMap;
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

    /** Selects a specific framework code through exception wrappers, including reflective invocation. */
    public static Diagnostic fromCause(ErrorCode fallback, String whatHappened, Throwable cause) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (Throwable current = cause; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof UltiToolsException coded) {
                ErrorCode code = coded.getErrorCode();
                // Each area's x000 code is its generic fallback, not a more specific diagnosis.
                if (code != null && code.getCode() % 1000 != 0) {
                    return new Diagnostic(code, whatHappened);
                }
            }
        }
        return new Diagnostic(fallback, whatHappened);
    }

    /** Creates the existing typed exception without changing its cause chain. */
    public ContainerException asContainerException(Throwable cause) {
        return new ContainerException(code, render(), cause);
    }

    static String prefix(ErrorCode code) {
        return "[" + code.getFormattedCode() + "] What happened: ";
    }

    /**
     * Renders this occurrence with the documentation page's location inside the UltiTools-API JAR.
     *
     * @return the three-part diagnostic
     */
    public String render() {
        return prefix(code) + whatHappened
                + "\nHow to fix: " + code.getFixText()
                + "\nWhere to read: META-INF/ultitools-docs/" + code.getDocumentationPath()
                + " in the UltiTools-API JAR";
    }
}
