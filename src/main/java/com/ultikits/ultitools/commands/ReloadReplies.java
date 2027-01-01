package com.ultikits.ultitools.commands;

import static com.ultikits.ultitools.commands.CoreCommandKeys.*;

import java.util.function.Supplier;

import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.manager.ManagerKeys;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;

/** Reloads one module or external plugin and tells the sender the outcome, for {@code /ul reload <name>} and its public counterparts. */
@ApiStatus.Internal
public final class ReloadReplies {
    private ReloadReplies() {
    }

    /**
     * Runs one reload and replies its outcome. A failure is replied, not thrown; the reload itself has logged it.
     *
     * @param sender        receives the reply
     * @param displayName   the name a success reply shows
     * @param canonicalName the name every other reply shows
     * @param action        the reload
     * @param external      whether the host is an external plugin
     */
    public static void reload(CommandSender sender, String displayName, String canonicalName,
            Supplier<ReloadReport> action, boolean external) {
        Answer answer = run(displayName, canonicalName, action, external);
        if (answer.outcome() != Outcome.PARTIAL || !isNativeConsole(sender)) {
            CommandRuntime.messages().send(sender, answer.text());
        }
    }

    enum Outcome { DONE, PARTIAL, FAILED }

    record Answer(Outcome outcome, Text text) {
    }

    /** {@link #reload} without the reply. */
    static Answer run(String displayName, String canonicalName, Supplier<ReloadReport> action, boolean external) {
        String label = external ? "plugin" : "module";
        Arg target = Arg.string(label, canonicalName);
        ReloadReport report;
        try {
            report = action.get();
        } catch (Exception | Error failure) {
            return new Answer(Outcome.FAILED, Text.of(external ? UL_RELOAD_EXTERNAL_FAILED : UL_RELOAD_FAILED,
                    target, Arg.string("error", describeFailure(failure))));
        }
        if (report.isPartial()) {
            return new Answer(Outcome.PARTIAL, Text.of(external ? UL_RELOAD_EXTERNAL_PARTIAL : ManagerKeys.RELOAD_PARTIAL,
                    target, Arg.string("reasons", String.join("; ", report.getPartialReasons()))));
        }
        return new Answer(Outcome.DONE, Text.of(external ? UL_RELOAD_EXTERNAL_DONE : UL_RELOAD_DONE,
                Arg.string(label, displayName)));
    }

    /** Only a console sender can be the native console; ordinary feedback needs no server lookup. */
    static boolean isNativeConsole(CommandSender sender) {
        return sender instanceof ConsoleCommandSender && sender == Bukkit.getConsoleSender();
    }

    /** A failure's message for a one-line reply, or its class name when it carries none. */
    private static String describeFailure(Throwable failure) {
        String message = failure.getMessage();
        return message != null ? message : failure.getClass().getName();
    }
}
