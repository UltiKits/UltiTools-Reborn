package com.ultikits.ultitools.manager;

import java.io.File;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.StartProblem.Kind;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.SecretNames;
import com.ultikits.ultitools.utils.ServerRoot;

/** Remembers what did not start and why. It only watches: no refusal is decided or logged here. */
final class StartProblems {
    /** Some reasons name two long paths before they say what to do, so a shorter limit cuts that off. */
    private static final int MAX_REASON = 1000;
    /** Far more than is shown; it bounds the work on a message of any length. */
    private static final int MAX_READ = 2000;
    private static final int MAX_CAUSES = 32;
    private static final Pattern CLASS_FILE_VERSION = Pattern.compile("class file version (\\d{1,5})");
    /** The class file version of Java 1 is 45. */
    private static final int JAVA_0 = 44;
    private static final Pattern METHOD_OWNER = Pattern.compile("([\\w.$]+)\\.[\\w$<>]+\\(");
    private static final Pattern FIELD_OWNER = Pattern.compile("^Class (\\S+) does not have member field");
    static final Refusal UNKNOWN = new Refusal(
            new Diagnostic(ErrorCode.PLUGIN_LOAD_FAILED, "See the start-up log for the reason."), null);
    private static final ScopedValue<AtomicReference<Refusal>> REFUSAL = ScopedValue.newInstance();

    private final Map<String, StartProblem> problems = Collections.synchronizedMap(new LinkedHashMap<>());

    /**
     * @param kind   the kind the error code cannot tell, or {@code null}
     * @param advice what to do, if that depends on the failure and not only on the kind
     */
    record Refusal(Diagnostic reason, @Nullable Kind kind, @Nullable Text advice) {
        Refusal(Diagnostic reason, @Nullable Kind kind) {
            this(reason, kind, null);
        }
    }

    /** What a failure itself tells about its remedy; {@code null} advice means the general one of the kind. */
    private record Remedy(Kind kind, @Nullable Text advice) { }

    record Attempt<T>(T result, Refusal refusal) { }

    /** Hands the reason about to be logged to the enclosing {@link #attempt}, and returns it unchanged. */
    static Diagnostic why(Diagnostic refusal) {
        remember(new Refusal(refusal, null));
        return refusal;
    }

    /** For a failure whose log line leaves the author's own words to the stack trace below it. */
    static Diagnostic why(Diagnostic refusal, Throwable failure) {
        why(refusal);
        note(() -> refusal, failure);
        return refusal;
    }

    /** Logs a failure, with the advice that {@code /ul list} gives for it. */
    static void log(Diagnostic refusal, Throwable failure, Logger logger, Level level) {
        why(refusal, failure);
        var advice = new AtomicReference<String>();
        guarded(() -> {
            Remedy remedy = remedy(failure);
            advice.set(remedy == null || remedy.advice() == null ? null : FrameworkMessages.plain(remedy.advice()));
        });
        refusal.log(logger, level, failure, advice.get());
    }

    /** What to do about a class file for a newer Java than the server runs on, or {@code null} if that is not the failure. */
    static @Nullable Text newerJava(Throwable failure) {
        Remedy remedy = remedy(failure);
        return remedy != null && remedy.kind() == Kind.JAVA ? remedy.advice() : null;
    }

    private static @Nullable Remedy remedy(Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSES; depth++, current = Diagnostic.causeOf(current)) {
            if (current instanceof UnsupportedClassVersionError) {
                Matcher version = CLASS_FILE_VERSION.matcher(messageOf(current));
                int needed = version.find() ? Integer.parseInt(version.group(1)) - JAVA_0 : 0;
                int running = Runtime.version().feature();
                // Otherwise it uses preview features, which only its author can change.
                return needed <= running ? new Remedy(Kind.ERROR, null) : new Remedy(Kind.JAVA, Text.of(
                        ManagerKeys.MODULE_NEEDS_NEWER_JAVA, Arg.string("needed", String.valueOf(needed)),
                        Arg.string("running", String.valueOf(running))));
            } else if (ModuleReferences.isOfServer(missingType(current))) {
                return new Remedy(Kind.SERVER, ReferenceCheck.advice());
            }
        }
        return null;
    }

    /** The class that is not there or lacks the member, or an empty text. */
    private static String missingType(Throwable failure) {
        if (failure instanceof NoClassDefFoundError || failure instanceof ClassNotFoundException) {
            // Anything with a space is a sentence, such as "Could not initialize class ...".
            String message = messageOf(failure);
            return message.indexOf(' ') < 0 ? message : "";
        }
        if (!(failure instanceof NoSuchMethodError || failure instanceof NoSuchFieldError)) {
            return ""; // The message of any other failure is the author's and not read here.
        }
        Matcher owner = (failure instanceof NoSuchMethodError ? METHOD_OWNER : FIELD_OWNER).matcher(messageOf(failure));
        return owner.find() ? owner.group(1) : "";
    }

    private static String messageOf(Throwable failure) {
        return Objects.requireNonNullElse(failure.getMessage(), "");
    }

    /** The advice for a problem whose reason already tells what to do. */
    static Text adviceAbove() {
        return Text.of(ManagerKeys.MODULE_ADVICE_ABOVE);
    }

    /** For a failure whose log line does not tell the reason at all. */
    static void note(Supplier<Diagnostic> refusal, Throwable failure) {
        guarded(() -> remember(explain(refusal.get(), failure)));
    }

    static void remember(Refusal refusal) {
        if (REFUSAL.isBound()) {
            REFUSAL.get().set(refusal);
        }
    }

    /**
     * Runs a step that reads what a module or plugin supplied, such as its exception. Whatever goes wrong in the step
     * ends here, because the start, the log line and the original failure matter more than a better entry.
     */
    private static void guarded(Runnable step) {
        try {
            step.run();
        } catch (Throwable unreadable) { // NOPMD - even an endless recursion in a module's accessor must not stop the start
            // What was recorded before the step stays.
        }
    }

    private static Refusal explain(Diagnostic refusal, Throwable failure) {
        Throwable root = failure;
        for (int depth = 0; depth < MAX_CAUSES; depth++) {
            Throwable cause = Diagnostic.causeOf(root);
            if (cause == null) {
                break;
            }
            root = cause;
        }
        String words = firstLine(Objects.requireNonNullElse(Diagnostic.descriptionOf(root), ""));
        String told = firstLine(refusal.whatHappened());
        // A coded root cause is what the refusal already quotes.
        boolean nothingNew = words.isEmpty() || told.contains(words) || Diagnostic.findIn(root).isPresent();
        Diagnostic reason = nothingNew ? refusal : new Diagnostic(refusal.code(), told + " Caused by: " + words);
        Remedy remedy = remedy(failure);
        return remedy == null ? new Refusal(reason, null) : new Refusal(reason, remedy.kind(), remedy.advice());
    }

    private static String firstLine(String text) {
        return text.strip().lines().findFirst().orElse("");
    }

    /** Runs one attempt to start something; a nested attempt keeps its reasons to itself. */
    static <T> Attempt<T> attempt(Supplier<T> start) {
        var refusal = new AtomicReference<>(UNKNOWN);
        T result = ScopedValue.where(REFUSAL, refusal).call(start::get);
        return new Attempt<>(result, refusal.get());
    }

    /** Runs a registration and records its failure, or forgets an earlier one of the same main class. */
    boolean register(Class<?> type, @Nullable UltiToolsPlugin instance, BooleanSupplier registration) {
        return register(type.getName(), type, instance, registration);
    }

    /** @param id tells two copies of one main class apart, so that the start of one does not hide why the other failed */
    boolean register(String id, Class<?> type, @Nullable UltiToolsPlugin instance, BooleanSupplier registration) {
        Attempt<Boolean> attempt = attempt(registration::getAsBoolean);
        if (attempt.result()) {
            problems.remove(id);
        } else {
            moduleFailed(id, type, instance, attempt.refusal());
        }
        return attempt.result();
    }

    void moduleFailed(Class<?> type, @Nullable UltiToolsPlugin instance, Refusal refusal) {
        moduleFailed(type.getName(), type, instance, refusal);
    }

    private void moduleFailed(String id, Class<?> type, @Nullable UltiToolsPlugin instance, Refusal refusal) {
        put(id, false, type.getName(), null, null, refusal);
        guarded(() -> {
            File jar = ModuleEntityDiscovery.resolveOwnJarFile(type);
            var descriptor = PluginYmlReader.Startup.read(type);
            String name = instance == null ? descriptor.getName() : instance.getPluginName();
            put(id, false, isBlank(name) && jar == null ? type.getSimpleName() : name,
                    instance == null ? descriptor.getVersion() : instance.getVersion(), jar, refusal);
        });
    }

    static String idOf(File jar) {
        return "jar " + jar.getAbsolutePath();
    }

    /** @param descriptor what the JAR declares, or {@code null} when it was refused before it was read */
    void jarFailed(File jar, @Nullable PluginYmlReader.PluginYmlInfo descriptor, Refusal refusal) {
        put(idOf(jar), false, descriptor == null ? null : descriptor.getName(),
                descriptor == null ? null : descriptor.getVersion(), jar, refusal);
    }

    /** Whether the module from this JAR already tried to start and failed. */
    boolean hasFailed(File jar) {
        return problems.containsKey(idOf(jar));
    }

    void connectionFailed(JavaPlugin plugin, Throwable failure) {
        guarded(() -> connectionFailed(plugin.getName(), null, failure));
    }

    void connectionFailed(String plugin, @Nullable String version, Throwable failure) {
        put("plugin " + plugin, true, plugin, version, null, UNKNOWN);
        guarded(() -> put("plugin " + plugin, true, plugin, version, null, explain(Diagnostic.fromFailure(
                ErrorCode.PLUGIN_LOAD_FAILED, "Failed to connect plugin " + plugin + " to UltiTools", failure), failure)));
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
            Refusal refusal) {
        String file = jar == null ? null : jar.getName();
        Kind kind = refusal.kind() == null ? Kind.of(refusal.reason().code()) : refusal.kind();
        Function<String, StartProblem> entry = reason -> new StartProblem(external, isBlank(name) ? file : name,
                isBlank(version) ? null : version, file, kind, reason, refusal.advice());
        problems.put(id, entry.apply(UNKNOWN.reason().headline()));
        guarded(() -> problems.put(id, entry.apply(clean(refusal.reason().headline()))));
    }

    private static boolean isBlank(@Nullable String text) {
        return text == null || text.isBlank();
    }

    /**
     * Makes a reason fit for a chat line that may end up in a screenshot: one line, no server or home directory, no
     * recognisable password, and masked before it is cut to the length that is shown.
     */
    static String clean(String reason) {
        String line = firstLine(reason);
        boolean cut = line.length() > MAX_READ;
        if (cut) {
            // Between two words, so that no part of one is left for the masks to miss.
            line = line.substring(0, Math.max(0, line.lastIndexOf(' ', MAX_READ)));
        }
        line = replaceFolder(line, ServerRoot.workingDirectory().getAbsolutePath(), ".");
        line = SecretNames.maskValues(replaceFolder(line, System.getProperty("user.home", ""), "~"));
        if (line.codePointCount(0, line.length()) > MAX_REASON) {
            cut = true;
            line = line.substring(0, line.offsetByCodePoints(0, MAX_REASON));
        }
        return cut ? line + "..." : line;
    }

    private static String replaceFolder(String text, String folder, String shorthand) {
        // "/" as a home directory would match every path.
        return folder.length() < 2 ? text : Pattern.compile("(?<![\\w.-])" + Pattern.quote(folder) + "(?![\\w-])")
                .matcher(text).replaceAll(Matcher.quoteReplacement(shorthand));
    }
}
