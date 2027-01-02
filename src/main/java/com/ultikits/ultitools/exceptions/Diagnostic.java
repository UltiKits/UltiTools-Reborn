package com.ultikits.ultitools.exceptions;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.io.Serial;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Formats an occurrence of an error as a description, a repair, and a documentation reference.
 * Framework exceptions and the load boundaries that keep exact JDK exception types can store
 * the rendered text as their message (for example, {@link #asContainerException}).
 * {@code UltiToolsException#getFormattedMessage} returns such a rendered message unchanged.
 * Repeated guidance in a nested cause is removed only when displayed.
 *
 * @param code the error code for this occurrence
 * @param whatHappened the caller's description of the failure, including the concrete subjects
 *                     (such as the affected class and field) when applicable
 */
@ApiStatus.Internal
public record Diagnostic(ErrorCode code, String whatHappened) {

    private static final int MAX_CAUSE_DEPTH = 32;
    private static final String POST_CONSTRUCT_FAILURE = "Failed to invoke @PostConstruct method ";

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
                ErrorCode code = errorCodeOf(coded);
                if (code != null && !isAreaFallback(code)) {
                    return new Diagnostic(code, whatHappened);
                }
            } else if (current.getClass() == IllegalStateException.class
                    || current.getClass() == ClassNotFoundException.class) {
                // Some boundaries must keep a JDK exception type, so they carry the code in the message.
                Diagnostic rendered = readRendered(messageOf(current));
                if (rendered != null && !isAreaFallback(rendered.code())) {
                    return new Diagnostic(rendered.code(), whatHappened);
                }
            }
        }
        return new Diagnostic(fallback, whatHappened);
    }

    /** Names the failing lifecycle callback independently of the code selected from its cause. */
    public static Diagnostic forPostConstruct(String beanName, Class<?> declaringClass, String method, Throwable cause) {
        return fromCause(ErrorCode.BEAN_POST_CONSTRUCT_FAILED, POST_CONSTRUCT_FAILURE + "`"
                + declaringClass.getName() + "#" + method + "()` of bean '" + beanName + "'", cause);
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
        return renderWithFix(code.getFixText());
    }

    public String renderWithFix(String howToFix) {
        return prefix(code) + whatHappened + guidance(code, howToFix);
    }

    /** Renders this occurrence without its fix and documentation lines. */
    public String headline() {
        return "[" + code.getFormattedCode() + "] " + whatHappened;
    }

    /**
     * Logs the selected guidance exactly once. If a cause already carries the selected code's
     * guidance, the record adds only context. Other rendered causes retain their text and frames
     * but not a second fix or documentation link. No exception received by callers is rewritten.
     */
    public void log(Logger logger, Level level, Throwable failure) {
        log(logger, level, failure, null);
    }

    /** @param howToFix what to do about this failure, or {@code null} for the general advice of the code */
    public void log(Logger logger, Level level, Throwable failure, @Nullable String howToFix) {
        List<LogFrame> frames = new ArrayList<>();
        var seen = Collections.newSetFromMap(new IdentityHashMap<Throwable, Boolean>());
        int owner = -1;
        Throwable current = failure;
        while (current != null && frames.size() < MAX_CAUSE_DEPTH && seen.add(current)) {
            String message = messageOf(current);
            Diagnostic rendered = readRendered(message);
            if (howToFix == null && rendered != null && rendered.code() == code) {
                owner = frames.size();
            }
            frames.add(new LogFrame(current, message, rendered));
            current = causeOf(current);
        }

        int lastCompact = lastCompactFrame(frames, owner);
        Throwable displayed = failure;
        if (lastCompact >= 0) {
            if (seen.contains(current)) {
                // Do not link a projected cycle back into the original, untrimmed chain.
                current = null;
                lastCompact = frames.size() - 1;
            }
            displayed = projectLogPrefix(frames, owner, lastCompact, current);
        }
        String advised = howToFix == null ? render() : renderWithFix(howToFix);
        logger.log(level, owner < 0 ? advised : headline(), displayed);
    }

    private static int lastCompactFrame(List<LogFrame> frames, int owner) {
        for (int i = frames.size() - 1; i >= 0; i--) {
            if (i != owner && frames.get(i).diagnostic() != null) {
                return i;
            }
        }
        return -1;
    }

    private static Throwable projectLogPrefix(List<LogFrame> frames, int owner, int lastCompact,
                                              @Nullable Throwable tail) {
        // Reuse the original suffix and its stack; project only the prefix that needs trimming.
        Throwable displayed = lastCompact + 1 < frames.size() ? frames.get(lastCompact + 1).failure() : tail;
        for (int i = lastCompact; i >= 0; i--) {
            LogFrame frame = frames.get(i);
            String message = i != owner && frame.diagnostic() != null
                    ? frame.diagnostic().headline() : frame.message();
            displayed = new LogFailure(frame.failure(), message, displayed);
        }
        return displayed;
    }

    /** Returns the original exception for consumers that use the exception's type and identity. */
    public static Throwable originalFailure(Throwable failure) {
        return failure instanceof LogFailure displayed ? displayed.original : failure;
    }

    /** Formats a stack heading after the surrounding report has already included the guidance. */
    public static String compactStackHeading(Throwable failure) {
        Diagnostic rendered = readRendered(messageOf(failure));
        return rendered == null ? failure.toString() : failureName(failure) + ": " + rendered.headline();
    }

    private static String failureName(Throwable failure) {
        return failure instanceof UltiToolsException
                ? failure.getClass().getSimpleName() : failure.getClass().getName();
    }

    private record LogFrame(Throwable failure, @Nullable String message, @Nullable Diagnostic diagnostic) { }

    private static final class LogFailure extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        private final Throwable original;

        private LogFailure(Throwable original, @Nullable String message, @Nullable Throwable cause) {
            super(message, cause);
            this.original = original;
            setStackTrace(original.getStackTrace());
            for (Throwable suppressed : original.getSuppressed()) {
                addSuppressed(suppressed);
            }
        }

        @Override
        public String toString() {
            String name = failureName(original);
            return getMessage() == null ? name : name + ": " + getMessage();
        }
    }

    /** Returns the occurrence text, without embedding the fix and reference in another heading. */
    public static @Nullable String descriptionOf(Throwable failure) {
        String message = messageOf(failure);
        Diagnostic diagnostic = readRendered(message);
        return diagnostic == null ? message : diagnostic.whatHappened();
    }

    /** Adds context to the failure selected by {@link #findIn(Throwable, ErrorCode)}, without repeating guidance. */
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
     * Looks through wrappers for the innermost specific code, then the innermost generic area code
     * ({@code x000}), then {@code ULTI-6001} if neither is found. Framework exceptions carry their
     * code explicitly. A complete rendered diagnostic is also recognised on exact
     * {@link IllegalStateException} and {@link ClassNotFoundException} instances, not their subclasses.
     */
    public static Optional<Diagnostic> findIn(@Nullable Throwable failure) {
        Diagnostic selected = null;
        String callback = null;
        Throwable current = failure;
        // Bound traversal even for throwables with cyclic or synthetic cause chains.
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++, current = causeOf(current)) {
            Diagnostic candidate = null;
            if (current instanceof UltiToolsException coded) {
                ErrorCode error = errorCodeOf(coded);
                if (error != null && (selected == null || error != ErrorCode.PLUGIN_LOAD_FAILED)) {
                    String description = describe(coded);
                    if (callback == null && coded instanceof ContainerException
                            && description.startsWith(POST_CONSTRUCT_FAILURE)) {
                        callback = description;
                    }
                    candidate = new Diagnostic(error, description);
                }
            } else if (current.getClass() == IllegalStateException.class
                    || current.getClass() == ClassNotFoundException.class) {
                candidate = readRendered(messageOf(current));
            }
            if (candidate != null && shouldSelect(selected, candidate.code())) {
                selected = candidate;
            }
        }
        // A deeper typed cause can supply the code and detail without hiding the callback location.
        if (selected != null && callback != null && !callback.equals(selected.whatHappened())) {
            selected = new Diagnostic(selected.code(), callback + ": " + selected.whatHappened());
        }
        return Optional.ofNullable(selected);
    }

    private static boolean shouldSelect(@Nullable Diagnostic selected, ErrorCode candidate) {
        if (selected == null) {
            return true;
        }
        if (candidate == ErrorCode.PLUGIN_LOAD_FAILED) {
            return false;
        }
        return !isAreaFallback(candidate) || selected.code() == ErrorCode.PLUGIN_LOAD_FAILED
                || isAreaFallback(selected.code());
    }

    private static boolean isAreaFallback(ErrorCode code) {
        return code.getCode() % 1000 == 0;
    }

    /** Recognizes only a complete diagnostic, not a code or a guidance label mentioned in prose. */
    public static @Nullable Diagnostic readRendered(@Nullable String message) {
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

    /** Returns the cause, or {@code null} when there is none or the exception fails to tell it. */
    public static @Nullable Throwable causeOf(Throwable failure) {
        try {
            return failure.getCause();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) { // NOPMD - a module exception's accessor can itself fail
            return null;
        }
    }

    private static @Nullable ErrorCode errorCodeOf(UltiToolsException failure) {
        try {
            return failure.getErrorCode();
        } catch (VirtualMachineError fatal) {
            throw fatal;
        } catch (Throwable unavailable) { // NOPMD - an override must not replace the original failure
            return null;
        }
    }

    private static String describe(Throwable failure) {
        String message = descriptionOf(failure);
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
        return guidance(error, error.getFixText());
    }

    private static String guidance(ErrorCode error, String howToFix) {
        return "\nHow to fix: " + howToFix
                + "\nWhere to read: META-INF/ultitools-docs/" + error.getDocumentationPath()
                + " in the UltiTools-API JAR";
    }
}
