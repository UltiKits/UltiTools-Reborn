package com.ultikits.ultitools.utils;

import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;

/**
 * Turns a silently-skipped class from a module or external plugin startup scan into a single, named, loud line an
 * operator actually reads (D-19).
 * <p>
 * {@code ComponentScanner} and {@code PluginManager} both catch {@code ClassNotFoundException |
 * LinkageError} per class during a module's scan and skip-and-continue — the module still loads,
 * every other command still registers, and the one stale command silently does not exist. This
 * class does not change that shape; it only makes it loud. Its API is deliberately small: {@link
 * #recordSkippedClass(String, String, Throwable)} accumulates one skipped class for the owner
 * currently being scanned, and {@link #emitSummary(String)} — called once, after that owner's
 * scan loop finishes — turns the accumulated list into exactly ONE {@link Level#SEVERE} record
 * naming the owner and every skipped class, with a migration guide link for framework mismatches.
 * A scan that skips nothing produces no output from this class.
 * <p>
 * <b>Never routes through the root logger.</b> {@link #DIAGNOSTICS_LOGGER} disables parent
 * handlers, exactly as {@code RemoteActionLog} does and for the same measured reason:
 * {@code SystemLogHandler} attaches only to the root (empty-name) logger and
 * auto-reports any {@link Level#SEVERE} record carrying a {@link Throwable} into
 * {@code ErrorReportCollector} — which would turn this per-module summary into an error report
 * and risk the circular logging both classes' javadoc already warns about. The summary emitted by
 * {@link #emitSummary(String)} deliberately carries no {@link Throwable} for the same reason: it
 * names each cause's type and message as text, and the stack traces live only on the per-class
 * {@link Level#FINE} detail recorded by {@link
 * #recordSkippedClass(String, String, Throwable)}. Disabling parent handlers also disconnects this
 * logger from the console/{@code logs/latest.log} sink the server installs on the root logger, so a
 * {@link PluginLoggerBridge} forwards the records to the plugin's own logger (#557) -- the summary
 * then reaches the console at its real level and in the server's normal log format. (A private
 * console handler used here before wrote to the standard error stream, which Paper prints as two
 * WARN lines per record.)
 *
 * @since 6.3.0
 */
@ApiStatus.Internal
public final class ModuleScanDiagnostics {

    private static final Logger DIAGNOSTICS_LOGGER = Logger.getLogger(ModuleScanDiagnostics.class.getName());

    static {
        // Load-bearing (see class javadoc): the only way this logger's records could ever reach
        // SystemLogHandler is by propagating to the root logger, and this call removes that path
        // entirely, regardless of whether a Throwable happens to be attached.
        DIAGNOSTICS_LOGGER.setUseParentHandlers(false);
        DIAGNOSTICS_LOGGER.setLevel(Level.ALL);
        // setUseParentHandlers(false) above also disconnects this logger from the root logger's
        // own handlers -- the console/logs-latest.log sink the server installs there. Forwarding to the
        // plugin logger restores that reach, at each record's real level. The plugin logger's own level
        // decides whether the FINE per-class detail is shown, so nothing extra reaches a default console.
        DIAGNOSTICS_LOGGER.addHandler(new PluginLoggerBridge(Level.ALL));
    }

    /**
     * The cause phrase shared by this class's scan summary and {@code PluginManager}'s refusal of a
     * module whose declared main class fails to link against this framework, so an operator reads one
     * wording for one cause. The failure does not show which side is older, so the phrase does not
     * say (#1989); the constant keeps its earlier name for binary compatibility.
     */
    public static final String OLDER_API_CAUSE = "not compatible with the installed UltiTools-API version";

    /** What to do about {@link #OLDER_API_CAUSE}, for either direction, in both places. */
    public static final String COMPATIBILITY_POINTER =
            "If the JAR was built for a newer UltiTools-API version, update UltiTools-API; if it was built for an "
                    + "older one, install or rebuild the JAR for the installed version (see "
                    + "https://github.com/UltiKits/UltiTools-Reborn/blob/main/COMPATIBILITY.md"
                    + "#compatibility-and-versioning-policy for the 7.0 migration guide).";

    /** One accumulator entry per scan; cleared as each is emitted. */
    private static final Map<String, List<String>> SKIPPED_CLASSES_BY_SCAN = new ConcurrentHashMap<>();

    private ModuleScanDiagnostics() {
    }

    /**
     * Records one class that failed to load or initialize during the owner's scan, and immediately logs
     * the per-class detail at {@link Level#FINE} with {@code cause} attached — matching the shape
     * the GEN-07 audit evaluator (D-14) also uses, so the two diagnostics read as one pattern.
     * <p>
     * A {@code null} or blank {@code ownerLabel} or {@code className} is ignored entirely — neither
     * the accumulator nor the FINE detail record it — rather than producing a summary entry reading
     * the literal text {@code "null"}.
     *
     * @param ownerLabel the scan owner's display label, including its kind (for example {@code Plugin 'Example'})
     * @param className   the class that failed to load or initialize
     * @param cause       the exception the scan caught; may be {@code null}
     */
    public static void recordSkippedClass(String ownerLabel, String className, Throwable cause) {
        if (isBlank(ownerLabel) || isBlank(className)) {
            return;
        }
        SKIPPED_CLASSES_BY_SCAN
                .computeIfAbsent(ownerLabel, key -> new CopyOnWriteArrayList<>())
                .add(describeFailure(className, cause));
        DIAGNOSTICS_LOGGER.log(Level.FINE,
                ownerLabel + " could not load or initialize scanned class '" + className + "'", cause);
    }

    /**
     * Emits ONE {@link Level#SEVERE} summary for the scan only if at least one class was recorded
     * since the last call, then resets the accumulator so a subsequent clean scan never repeats it.
     *
     * @param ownerLabel the label passed to {@link #recordSkippedClass(String, String, Throwable)}
     */
    public static void emitSummary(String ownerLabel) {
        if (isBlank(ownerLabel)) {
            return;
        }
        List<String> skipped = SKIPPED_CLASSES_BY_SCAN.remove(ownerLabel);
        if (skipped == null || skipped.isEmpty()) {
            return;
        }
        String message = ownerLabel + " skipped " + skipped.size()
                + " class(es) that failed to load or initialize during startup and continued loading without "
                + "them: " + String.join(", ", skipped) + ".";
        if (skipped.stream().anyMatch(entry -> entry.contains(OLDER_API_CAUSE))) {
            message += " " + COMPATIBILITY_POINTER;
        }
        DIAGNOSTICS_LOGGER.log(Level.SEVERE, new Diagnostic(ErrorCode.MODULE_CLASSES_SKIPPED, message).render());
    }

    private static String describeFailure(String className, Throwable cause) {
        if (cause instanceof ExceptionInInitializerError) {
            return className + " (class initialization failed" + inlineCause(cause) + ")";
        }
        Throwable frameworkMismatch = null;
        Throwable cursor = cause;
        for (int depth = 0; cursor != null && depth < 8; depth++, cursor = cursor.getCause()) {
            String message = cursor.getMessage();
            if (message == null) {
                continue;
            }
            String normalized = message.trim().replace('/', '.');
            if (cursor instanceof NoClassDefFoundError || cursor instanceof ClassNotFoundException) {
                // A failed initializer ("Could not initialize class ...") is not an absent type.
                if (normalized.indexOf(' ') >= 0) {
                    continue;
                }
                if (isServerClass(normalized)) {
                    return className + " (missing server class " + normalized
                            + "; handlers/signatures requiring this class are unavailable on this server)";
                }
                if (frameworkMismatch == null && normalized.startsWith("com.ultikits.ultitools.")) {
                    frameworkMismatch = cursor;
                }
            } else if (cursor instanceof IncompatibleClassChangeError && frameworkMismatch == null
                    && normalized.contains("com.ultikits.ultitools.")) {
                frameworkMismatch = cursor;
            }
        }
        return className + " (" + (frameworkMismatch == null ? "class linkage failed" + inlineCause(cause)
                : OLDER_API_CAUSE + inlineCause(frameworkMismatch)) + ")";
    }

    /**
     * The per-class detail is logged at {@link Level#FINE}, which a default console hides, so the
     * summary names the caught failure itself rather than pointing at a line the operator cannot see.
     */
    private static String inlineCause(Throwable cause) {
        if (cause == null) {
            return "";
        }
        String message = cause.getMessage();
        return ": " + cause.getClass().getName()
                + (message == null || message.trim().isEmpty() ? "" : ": " + message.trim());
    }

    private static boolean isServerClass(String name) {
        return name.startsWith("org.bukkit.") || name.startsWith("io.papermc.")
                || name.startsWith("com.destroystokyo.") || name.startsWith("org.spigotmc.")
                || name.startsWith("net.kyori.") || name.startsWith("co.aikar.");
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }
}
