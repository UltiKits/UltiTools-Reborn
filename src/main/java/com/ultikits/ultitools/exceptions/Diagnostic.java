package com.ultikits.ultitools.exceptions;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.Optional;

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

    private static final int MAX_CAUSE_DEPTH = 32;

    public Diagnostic {
        Objects.requireNonNull(code, "code");
        if (Objects.requireNonNull(whatHappened, "whatHappened").isBlank()) {
            throw new IllegalArgumentException("The diagnostic must describe what happened");
        }
    }

    /** Selects a specific framework code through exception wrappers, including reflective invocation. */
    public static Diagnostic fromCause(ErrorCode fallback, String whatHappened, Throwable cause) {
        Throwable current = cause;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++, current = causeOf(current)) {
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
        String message = messageOf(failure);
        Diagnostic diagnostic = readRendered(message);
        return diagnostic == null ? message : diagnostic.whatHappened();
    }

    static @Nullable String messageWithCause(@Nullable ErrorCode code, @Nullable String message,
                                            @Nullable Throwable cause) {
        Diagnostic diagnostic = readRendered(message);
        // Typed exceptions add the code themselves in getFormattedMessage().
        return diagnostic != null && diagnostic.code() == code && hasRenderedCause(cause)
                ? diagnostic.whatHappened() : message;
    }

    private static boolean hasRenderedCause(@Nullable Throwable cause) {
        Throwable current = cause;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++, current = causeOf(current)) {
            if (readRendered(messageOf(current)) != null) {
                return true;
            }
        }
        return false;
    }

    /** Adds context to a failure without repeating the cause's fix and documentation lines. */
    public static Diagnostic fromFailure(ErrorCode fallback, String context, Throwable failure) {
        return findIn(failure, fallback)
                .map(cause -> new Diagnostic(cause.code(), context + ": " + cause.whatHappened()))
                .orElseGet(() -> new Diagnostic(fallback, context + ": " + describe(unwrapInvocation(failure))));
    }

    /**
     * Recognises a coded cause, but gives a failed direct class lookup the caller's code.
     * A linkage failure for a referenced class keeps its dependency code instead.
     */
    public static Optional<Diagnostic> findIn(Throwable failure, ErrorCode directClassMissCode) {
        return findIn(failure).map(cause -> {
            if (failure instanceof ClassNotFoundException
                    && cause.code() == ErrorCode.MODULE_DEPENDENCY_CLASS_UNAVAILABLE) {
                return new Diagnostic(directClassMissCode, cause.whatHappened());
            }
            return cause;
        });
    }

    /**
     * Looks through wrappers for a more specific failure. Framework exceptions carry their code
     * explicitly. The bootstrap and class-loader boundaries must keep their exact JDK exception
     * types, so there we recognise only a complete diagnostic, not a code mentioned in prose.
     */
    public static Optional<Diagnostic> findIn(@Nullable Throwable failure) {
        Diagnostic selected = null;
        Throwable current = failure;
        // Bound traversal even for throwables with cyclic or synthetic cause chains.
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++, current = causeOf(current)) {
            if (current instanceof UltiToolsException coded) {
                ErrorCode error = coded.getErrorCode();
                if (error != null && (selected == null || error != ErrorCode.PLUGIN_LOAD_FAILED)) {
                    String message = describe(coded);
                    Diagnostic rendered = readRendered(message);
                    selected = rendered != null && rendered.code() == error ? rendered : new Diagnostic(error, message);
                }
            } else if (current.getClass() == IllegalStateException.class
                    || current.getClass() == ClassNotFoundException.class) {
                Diagnostic rendered = readRendered(messageOf(current));
                if (rendered != null && (selected == null || rendered.code() != ErrorCode.PLUGIN_LOAD_FAILED)) {
                    selected = rendered;
                }
            }
        }
        return Optional.ofNullable(selected);
    }

    private static @Nullable Diagnostic readRendered(@Nullable String message) {
        if (message == null || !message.startsWith("[ULTI-")) {
            return null;
        }
        for (ErrorCode error : ErrorCode.values()) {
            String heading = prefix(error);
            if (message.startsWith(heading)) {
                String guidance = guidance(error);
                int end = message.length() - guidance.length();
                if (end > heading.length() && message.endsWith(guidance)) {
                    String occurrence = message.substring(heading.length(), end);
                    return occurrence.isBlank() ? null : new Diagnostic(error, occurrence);
                }
                return null;
            }
        }
        return null;
    }

    private static Throwable unwrapInvocation(Throwable failure) {
        Throwable cause = failure instanceof InvocationTargetException ? causeOf(failure) : null;
        return cause == null ? failure : cause;
    }

    private static @Nullable Throwable causeOf(Throwable failure) {
        try {
            return failure.getCause();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) { // NOPMD - a module exception's accessor can itself fail
            return null;
        }
    }

    private static String describe(Throwable failure) {
        String message = messageOf(failure);
        return message == null ? failure.getClass().getName() : message;
    }

    private static @Nullable String messageOf(Throwable failure) {
        try {
            String message = failure.getMessage();
            return message == null || message.isBlank() ? null : message;
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) { // NOPMD - do not let diagnostics replace the original failure
            return null;
        }
    }

    private static String guidance(ErrorCode error) {
        return "\nHow to fix: " + error.getFixText()
                + "\nWhere to read: META-INF/ultitools-docs/" + error.getDocumentationPath()
                + " in the UltiTools-API JAR";
    }
}
