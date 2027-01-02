package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.manager.PluginManager.ModuleMessages;

final class ModuleReload {
    /** Code point of the full-width colon the Chinese catalogue ends a headline with. */
    private static final int FULL_WIDTH_COLON = 0xFF1A;

    private final Supplier<Logger> logger;
    private final Function<JavaPlugin, ReloadReport> reloadExternal;
    private final ModuleMessages messages;

    ModuleReload(Supplier<Logger> logger, Function<JavaPlugin, ReloadReport> reloadExternal, ModuleMessages messages) {
        this.logger = logger;
        this.reloadExternal = reloadExternal;
        this.messages = messages;
    }

    static boolean isLoggedPartialReloadLine(List<String> summary, int index) {
        return summary instanceof ReloadSummary reloadSummary && index >= 0 && index < summary.size()
                && reloadSummary.loggedPartialLines.get(index);
    }

    static List<String> nativeConsoleReloadReply(List<String> summary) {
        if (!(summary instanceof ReloadSummary)) {
            return new ArrayList<>(summary);
        }
        List<String> reply = new ArrayList<>();
        for (int index = 0; index < summary.size(); index++) {
            if (!PluginManager.isLoggedPartialReloadLine(summary, index)) {
                String headline = summary.get(index);
                reply.add(PluginManager.isLoggedPartialReloadLine(summary, index + 1) ? withoutTrailingColon(headline) : headline);
            }
        }
        return reply;
    }

    /** A headline without the ASCII or full-width colon that introduced the lines below it. */
    private static String withoutTrailingColon(String headline) {
        if (headline.isEmpty()) {
            return headline;
        }
        int last = headline.charAt(headline.length() - 1);
        return last == ':' || last == FULL_WIDTH_COLON ? headline.substring(0, headline.length() - 1) : headline;
    }

    /** Retains normal List behavior while identifying each group's already-logged detail lines. */
    private static final class ReloadSummary extends ReloadLines {
        private static final long serialVersionUID = 1L;
        private final BitSet loggedPartialLines = new BitSet();

        private void add(ReloadGroup group) {
            group.appendHeadlines(this);
            loggedPartialLines.set(size(), size() + group.partialLines.size());
            append(group.partialLines);
        }
    }

    List<String> reloadAllAndReport(PluginManager manager) {
        logger.get().log(Level.INFO, "[UltiTools-API] Reloading all plugins...");
        ReloadGroup modules = new ReloadGroup(false);
        for (UltiToolsPlugin plugin : new ArrayList<>(manager.pluginList)) {
            modules.reload(plugin.getPluginName(), plugin::reloadWithReport);
        }
        ReloadGroup external = new ReloadGroup(true);
        for (JavaPlugin plugin : manager.getConnectedExternalPlugins()) {
            external.reload(plugin.getName(), () -> reloadExternal.apply(plugin));
        }
        ReloadSummary summary = new ReloadSummary();
        summary.add(modules);
        if (external.total > 0) {
            summary.add(external);
        }
        Level summaryLevel = modules.hasIssues() || external.hasIssues() ? Level.WARNING : Level.INFO;
        for (int index = 0; index < summary.size(); index++) {
            if (!PluginManager.isLoggedPartialReloadLine(summary, index)) {
                logger.get().log(summaryLevel, "[UltiTools-API] " + summary.get(index));
            }
        }
        logger.get().log(
                Level.WARNING,
                "[UltiTools-API] Reload only refreshes configuration and messages. Restart the server to install or uninstall plugins."
        );
        return summary;
    }

    private final class ReloadGroup {
        private final boolean external;
        private final List<String> failed = new ArrayList<>();
        private final ReloadLines partialLines = new ReloadLines();
        private int total;

        private ReloadGroup(boolean external) {
            this.external = external;
        }

        private void reload(String name, Supplier<ReloadReport> action) {
            total++;
            try {
                ReloadReport report = action.get();
                if (report.isPartial()) {
                    say(partialLines, external ? RELOAD_EXTERNAL_PARTIAL : RELOAD_PARTIAL,
                            Arg.string(external ? "plugin" : "module", String.valueOf(name)),
                            Arg.string("reasons", String.join("; ", report.getPartialReasons())));
                }
            } catch (Exception | Error failure) {
                failed.add(name);
            }
        }

        private boolean hasIssues() {
            return !failed.isEmpty() || !partialLines.isEmpty();
        }

        private void say(ReloadLines lines, MessageKey key, Arg... args) {
            lines.say(messages.render(key, args), Text.of(key, args));
        }

        private void appendHeadlines(ReloadLines summary) {
            Arg count = Arg.number("total", total);
            Arg partial = Arg.number("partial", partialLines.size());
            if (!failed.isEmpty()) {
                say(summary, external ? RELOAD_EXTERNAL_SUMMARY_FAILED : RELOAD_SUMMARY_FAILED,
                        Arg.number("failed", failed.size()), count,
                        Arg.string(external ? "plugins" : "modules", String.join(", ", failed)));
                if (!partialLines.isEmpty()) {
                    say(summary, external ? RELOAD_EXTERNAL_SUMMARY_MIXED_PARTIAL
                            : RELOAD_SUMMARY_MIXED_PARTIAL, partial);
                }
            } else if (!partialLines.isEmpty()) {
                say(summary, external ? RELOAD_EXTERNAL_SUMMARY_PARTIAL : RELOAD_SUMMARY_PARTIAL,
                        count, partial);
            } else {
                say(summary, external ? RELOAD_EXTERNAL_SUMMARY_ALL : RELOAD_SUMMARY_ALL, count);
            }
        }
    }
}
