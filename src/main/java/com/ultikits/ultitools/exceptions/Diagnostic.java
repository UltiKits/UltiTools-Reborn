package com.ultikits.ultitools.exceptions;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;

/**
 * Formats an occurrence of an error as a description, a repair, and a documentation reference.
 * When a cause already carries that structure, outer layers add context without repeating it.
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
        return prefix(code) + whatHappened + guidance(code);
    }

    /**
     * Formats a log message or an untyped wrapper that will be displayed together with its cause.
     * If the cause chain already contains a diagnostic, keep only this layer's code and context.
     */
    public String renderWithCause(@Nullable Throwable cause) {
        return hasRenderedCause(cause) ? "[" + code.getFormattedCode() + "] " + whatHappened : render();
    }

    /** Returns the occurrence text, without embedding the fix and reference in another heading. */
    public static @Nullable String descriptionOf(Throwable failure) {
        String message = failure.getMessage();
        Diagnostic diagnostic = readRendered(message);
        return diagnostic == null ? message : diagnostic.whatHappened();
    }

    static @Nullable String messageWithCause(@Nullable ErrorCode code, @Nullable String message,
                                            @Nullable Throwable cause) {
        if (cause == null || code == null || message == null) {
            return message;
        }
        Diagnostic diagnostic = readRendered(message, code);
        // Typed exceptions add the code themselves in getFormattedMessage().
        return diagnostic != null && hasRenderedCause(cause) ? diagnostic.whatHappened() : message;
    }

    private static boolean hasRenderedCause(@Nullable Throwable cause) {
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        for (Throwable current = cause; current != null && seen.add(current); current = current.getCause()) {
            if (readRendered(current.getMessage()) != null) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable Diagnostic readRendered(@Nullable String message) {
        if (message == null || !message.startsWith("[ULTI-")) {
            return null;
        }
        // Some paths deliberately keep a JDK exception type, so check the complete format,
        // rather than requiring UltiToolsException or treating a code mention as a diagnostic.
        for (ErrorCode candidate : ErrorCode.values()) {
            Diagnostic diagnostic = readRendered(message, candidate);
            if (diagnostic != null) {
                return diagnostic;
            }
        }
        return null;
    }

    private static @Nullable Diagnostic readRendered(String message, ErrorCode code) {
        String heading = prefix(code);
        if (!message.startsWith(heading)) {
            return null;
        }
        String guidance = guidance(code);
        int end = message.length() - guidance.length();
        if (end <= heading.length() || !message.endsWith(guidance)) {
            return null;
        }
        String description = message.substring(heading.length(), end);
        return description.isBlank() ? null : new Diagnostic(code, description);
    }

    private static String guidance(ErrorCode code) {
        return "\nHow to fix: " + code.getFixText()
                + "\nWhere to read: META-INF/ultitools-docs/" + code.getDocumentationPath()
                + " in the UltiTools-API JAR";
    }
}
