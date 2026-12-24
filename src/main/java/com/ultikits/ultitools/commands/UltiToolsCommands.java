package com.ultikits.ultitools.commands;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;


import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.manager.ManagerKeys;
import com.ultikits.ultitools.text.Arg;

import static com.ultikits.ultitools.commands.CoreCommandKeys.*;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.exceptions.CommandException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.PluginManager;

/**
 * The command that reloads UltiTools-API.
 *
 * @author wisdomme, qianmo
 * @version 1.0.0
 */
@CmdExecutor(description = "UltiToolsCommands", alias = {"ul", "ultitools", "ulti"}, requireOp = true)
@CmdTarget(CmdTarget.CmdTargetType.BOTH)
public class UltiToolsCommands extends BaseCommandExecutor {
    private final OwedItemsAdmin owedItems = new OwedItemsAdmin();

    /**
     * Reloads the framework, modules and connected external plugins. {@code /ul reload} is handled by {@link
     * #reloadAll(CommandSender)} since 6.3.0, which also replies the reload summary to the sender
     * (#509); this method is kept, unchanged, for any code that calls it directly.
     */
    public void reloadPlugins() {
        try {
            UltiTools.getInstance().reloadPlugins();
        } catch (IOException e) {
            // GATE-05 group two (08-21): routed to the typed command hierarchy -- this is a
            // core command's own execution failing.
            throw new CommandException(ErrorCode.COMMAND_EXECUTION_FAILED, "Failed to reload plugins", e);
        }
    }

    /**
     * {@code /ul reload}: reloads the framework and both kinds of plugin, each isolated from the others'
     * failures, and replies the summary to the sender -- which modules failed, if any (#509).
     *
     * @param sender the command sender
     */
    @CmdMapping(format = "reload")
    public void reloadAll(@CmdSender CommandSender sender) {
        List<String> summary;
        try {
            summary = UltiTools.getInstance().reloadPluginsAndReport();
        } catch (IOException e) {
            throw new CommandException(ErrorCode.COMMAND_EXECUTION_FAILED, "Failed to reload plugins", e);
        }
        // Only the real console already received the module details through logging (#665); its reply
        // keeps the headlines without a colon that would introduce nothing (#824). A capturing sender
        // may have console permissions but owns a separate feedback channel, so it gets every line.
        List<String> reply = isNativeConsole(sender) ? PluginManager.nativeConsoleReloadReply(summary) : summary;
        for (String line : reply) {
            sender.sendMessage(line);
        }
    }

    @CmdMapping(format = "reload <name>")
    public void reloadPlugin(@CmdSender CommandSender sender,
                             @CmdParam(value = "name", suggest = "suggestModuleNames") String name) {
        PluginManager manager = UltiTools.getInstance().getPluginManager();
        for (UltiToolsPlugin plugin : manager.getPluginList()) {
            if (plugin.getPluginName().equalsIgnoreCase(name)) {
                reloadNamed(sender, name, plugin.getPluginName(), plugin::reloadWithReport, false);
                return;
            }
        }
        for (JavaPlugin plugin : connectedExternalPlugins()) {
            if (plugin.getName().equalsIgnoreCase(name)) {
                reloadNamed(sender, plugin.getName(), plugin.getName(), () -> UltiToolsAPI.reload(plugin), true);
                return;
            }
        }
        CommandRuntime.messages().send(sender, UL_RELOAD_NOT_FOUND, Arg.string("module", String.valueOf(name)));
    }

    private static void reloadNamed(CommandSender sender, String displayName, String canonicalName,
            Supplier<ReloadReport> action, boolean external) {
        String label = external ? "plugin" : "module";
        Arg target = Arg.string(label, canonicalName);
        ReloadReport report;
        try {
            report = action.get();
        } catch (Exception | Error failure) {
            CommandRuntime.messages().send(sender, external ? UL_RELOAD_EXTERNAL_FAILED : UL_RELOAD_FAILED,
                    target, Arg.string("error", describeFailure(failure)));
            return;
        }
        if (report.isPartial()) {
            if (!isNativeConsole(sender)) {
                CommandRuntime.messages().send(sender, external ? UL_RELOAD_EXTERNAL_PARTIAL : ManagerKeys.RELOAD_PARTIAL,
                        target, Arg.string("reasons", String.join("; ", report.getPartialReasons())));
            }
            return;
        }
        CommandRuntime.messages().send(sender, external ? UL_RELOAD_EXTERNAL_DONE : UL_RELOAD_DONE,
                Arg.string(label, displayName));
    }

    /** Only a console sender can be the native console; ordinary feedback needs no server lookup. */
    private static boolean isNativeConsole(CommandSender sender) {
        return sender instanceof ConsoleCommandSender && sender == Bukkit.getConsoleSender();
    }

    /**
     * A failure's message for a one-line reply, or its class name when it carries none.
     *
     * @param failure the failure to describe
     * @return a non-null description
     */
    private static String describeFailure(Throwable failure) {
        String message = failure.getMessage();
        return message != null ? message : failure.getClass().getName();
    }

    public List<String> suggestModuleNames() {
        List<String> names = new ArrayList<>();
        PluginManager manager = UltiTools.getInstance().getPluginManager();
        for (UltiToolsPlugin plugin : manager.getPluginList()) {
            names.add(plugin.getPluginName());
        }
        for (JavaPlugin plugin : connectedExternalPlugins()) {
            names.add(plugin.getName());
        }
        return names;
    }

    private static List<JavaPlugin> connectedExternalPlugins() {
        return Arrays.stream(Bukkit.getPluginManager().getPlugins())
                .filter(JavaPlugin.class::isInstance)
                .map(JavaPlugin.class::cast)
                .filter(UltiToolsAPI::isConnected)
                .sorted(Comparator.comparing(JavaPlugin::getName))
                .toList();
    }

    @CmdMapping(format = "owed list")
    public void listOwedItems(@CmdSender CommandSender sender) { owedItems.list(sender); }

    @CmdMapping(format = "owed redeliver <id>")
    public void askRedeliver(@CmdSender CommandSender sender, @CmdParam(value = "id", suggest = "suggestOwedItems") String id) {
        owedItems.ask(sender, id, true);
    }

    @CmdMapping(format = "owed redeliver <id> <code>")
    public void redeliver(@CmdSender CommandSender sender, @CmdParam(value = "id", suggest = "suggestOwedItems") String id,
                          @CmdParam("code") String code) {
        owedItems.decide(sender, id, code, true);
    }

    @CmdMapping(format = "owed void <id>")
    public void askVoid(@CmdSender CommandSender sender, @CmdParam(value = "id", suggest = "suggestOwedItems") String id) {
        owedItems.ask(sender, id, false);
    }

    @CmdMapping(format = "owed void <id> <code>")
    public void voidOwedItems(@CmdSender CommandSender sender, @CmdParam(value = "id", suggest = "suggestOwedItems") String id,
                              @CmdParam("code") String code) {
        owedItems.decide(sender, id, code, false);
    }

    /** The records that {@code /ul owed list} showed last. */
    public List<String> suggestOwedItems() { return owedItems.listed(); }

    @CmdMapping(format = "help")
    public void help(@CmdSender CommandSender sender) {
        handleHelp(sender);
    }

    @CmdMapping(format = "list")
    public void listPlugins(@CmdSender CommandSender sender) {
        List<UltiToolsPlugin> pluginList = UltiTools.getInstance().getPluginManager().getPluginList();
        for (UltiToolsPlugin plugin : pluginList) {
            sender.sendMessage(plugin.getPluginName() + " " + plugin.getVersion());
        }
    }

    /**
     * @param sender the command sender
     */
    @Override
    protected void handleHelp(CommandSender sender) {
        CommandRuntime.messages().send(sender, UL_HELP);
    }
}
