package com.ultikits.ultitools.manager;

import java.io.File;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.StartProblem.Kind;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.SecretNames;
import com.ultikits.ultitools.utils.ServerRoot;

/** Remembers what did not start and why. It only watches: no refusal is decided or logged here. */
final class StartProblems {
    /** A refused configuration names the module and the file first, so a shorter limit cuts off the wrong setting. */
    private static final int MAX_REASON = 400;
    private static final int MAX_CAUSES = 32;
    private static final Diagnostic UNKNOWN = new Diagnostic(ErrorCode.PLUGIN_LOAD_FAILED, "See the start-up log for the reason.");
    private static final ScopedValue<AtomicReference<Diagnostic>> REFUSAL = ScopedValue.newInstance();

    private final Map<String, StartProblem> problems = Collections.synchronizedMap(new LinkedHashMap<>());

    record Attempt<T>(T result, @Nullable Diagnostic refusal) { }

    /** Hands the reason about to be logged to the enclosing {@link #attempt}, and returns it unchanged. */
    static Diagnostic why(Diagnostic refusal) {
        if (REFUSAL.isBound()) {
            REFUSAL.get().set(refusal);
        }
        return refusal;
    }

    /** For a failure whose log line leaves the author's own words to the stack trace below it. */
    static Diagnostic why(Diagnostic refusal, Throwable failure) {
        why(withRootCause(refusal, failure));
        return refusal;
    }

    private static Diagnostic withRootCause(Diagnostic refusal, Throwable failure) {
        Throwable root = failure;
        for (int depth = 0; root.getCause() != null && depth < MAX_CAUSES; depth++) {
            root = root.getCause();
        }
        String words = firstLine(String.valueOf(root.getMessage()));
        String told = firstLine(refusal.whatHappened());
        // A coded root cause is what the refusal already quotes.
        boolean nothingNew = root.getMessage() == null || words.isEmpty() || told.contains(words)
                || Diagnostic.findIn(root).isPresent();
        return nothingNew ? refusal : new Diagnostic(refusal.code(), told + " Caused by: " + words);
    }

    private static String firstLine(String text) {
        return text.strip().lines().findFirst().orElse("");
    }

    /** Runs one attempt to start something; a nested attempt keeps its reasons to itself. */
    static <T> Attempt<T> attempt(Supplier<T> start) {
        var refusal = new AtomicReference<Diagnostic>();
        T result = ScopedValue.where(REFUSAL, refusal).call(start::get);
        return new Attempt<>(result, refusal.get());
    }

    /** Runs a registration and records its failure, or forgets an earlier one of the same main class. */
    boolean register(Class<?> type, @Nullable UltiToolsPlugin instance, BooleanSupplier registration) {
        Attempt<Boolean> attempt = attempt(registration::getAsBoolean);
        if (attempt.result()) {
            problems.remove(type.getName());
        } else {
            moduleFailed(type, instance, attempt.refusal(), null);
        }
        return attempt.result();
    }

    /** @param kind the kind the error code cannot tell, or {@code null} */
    void moduleFailed(Class<?> type, @Nullable UltiToolsPlugin instance, @Nullable Diagnostic refusal, @Nullable Kind kind) {
        File jar = ModuleEntityDiscovery.resolveOwnJarFile(type);
        var descriptor = PluginYmlReader.Startup.read(type);
        String name = instance == null ? descriptor.getName() : instance.getPluginName();
        put(type.getName(), false, isBlank(name) && jar == null ? type.getSimpleName() : name,
                instance == null ? descriptor.getVersion() : instance.getVersion(), jar, refusal, kind);
    }

    /** @param descriptor what the JAR declares, or {@code null} when it was refused before it was read */
    void jarFailed(File jar, @Nullable PluginYmlReader.PluginYmlInfo descriptor, @Nullable Diagnostic refusal) {
        put("jar " + jar.getName(), false, descriptor == null ? null : descriptor.getName(),
                descriptor == null ? null : descriptor.getVersion(), jar, refusal, null);
    }

    void connectionFailed(String plugin, @Nullable String version, Throwable failure) {
        Diagnostic refusal = Diagnostic.fromFailure(ErrorCode.PLUGIN_LOAD_FAILED,
                "Failed to connect plugin " + plugin + " to UltiTools", failure);
        put("plugin " + plugin, true, plugin, version, null, withRootCause(refusal, failure), null);
    }

    void connected(String plugin) {
        problems.remove("plugin " + plugin);
    }

    List<StartProblem> list() {
        synchronized (problems) {
            return List.copyOf(problems.values());
        }
    }

    private void put(String id, boolean external, @Nullable String name, @Nullable String version, @Nullable File jar,
            @Nullable Diagnostic refusal, @Nullable Kind kind) {
        Diagnostic reason = refusal == null ? UNKNOWN : refusal;
        String file = jar == null ? null : jar.getName();
        problems.put(id, new StartProblem(external, isBlank(name) ? file : name, isBlank(version) ? null : version, file,
                kind == null ? Kind.of(reason.code()) : kind, clean(reason.headline())));
    }

    private static boolean isBlank(@Nullable String text) {
        return text == null || text.isBlank();
    }

    /**
     * Makes a reason fit for a chat line that may end up in a screenshot: one line, no server or home directory, no
     * recognisable password, and masked before it is cut so that half a password cannot remain.
     */
    static String clean(String reason) {
        String line = replaceFolder(firstLine(reason), ServerRoot.workingDirectory().getAbsolutePath(), ".");
        line = SecretNames.maskValues(replaceFolder(line, System.getProperty("user.home", ""), "~"));
        return line.codePointCount(0, line.length()) <= MAX_REASON ? line
                : line.substring(0, line.offsetByCodePoints(0, MAX_REASON)) + "...";
    }

    private static String replaceFolder(String text, String folder, String shorthand) {
        // "/" as a home directory would match every path.
        return folder.length() < 2 ? text : Pattern.compile("(?<![\\w.-])" + Pattern.quote(folder) + "(?![\\w-])")
                .matcher(text).replaceAll(Matcher.quoteReplacement(shorthand));
    }
}
