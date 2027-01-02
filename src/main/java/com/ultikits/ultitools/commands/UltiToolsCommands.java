package com.ultikits.ultitools.commands;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;


import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandContext;
import com.ultikits.ultitools.abstracts.command.CommandKeys;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.validation.CommandValidator.ValidationResult;
import com.ultikits.ultitools.abstracts.command.validation.ValidatorChain;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;

import static com.ultikits.ultitools.commands.CoreCommandKeys.*;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.annotations.command.CmdParam;
import com.ultikits.ultitools.annotations.command.CmdSender;
import com.ultikits.ultitools.annotations.command.CmdTarget;
import com.ultikits.ultitools.exceptions.CommandException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.StartProblem;
import com.ultikits.ultitools.utils.ModuleFileTransactions;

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
    private final ScheduleAdmin schedule = new ScheduleAdmin();
    // The market keeps its own command, because a server that stops waits for that command's installations.
    private final ServerStatusPage status = new ServerStatusPage(player -> player.performCommand("ultitools:upm"));

    /** The commands that open a page for a player, and the usages that every other sender still gets for them. */
    private static final Map<String, List<String>> PAGES = Map.of(
            "owed", List.of("owed redeliver <id>", "owed redeliver <id> <code>", "owed void <id>", "owed void <id> <code>", "owed list"),
            "schedule", List.of("schedule disable all", "schedule list"));

    /** Creates the command. */
    public UltiToolsCommands() {
        addValidator(UltiToolsCommands::answerWithoutPage);
    }

    /** Comes before the check of the sender type, which would answer that only players can use the command. */
    private static ValidationResult answerWithoutPage(CommandContext context) {
        List<String> usages = context.isPlayer() ? null : PAGES.get(context.getMatchedFormat());
        if (usages == null) {
            return ValidationResult.success();
        }
        usages.forEach(format -> CommandRuntime.messages().send(context.getSender(), CommandKeys.USAGE,
                Arg.string("label", context.getCommandName()), Arg.string("format", format)));
        return ValidationResult.failure((String) null); // Answered above.
    }

    @Override
    protected void executeCommand(CommandContext context, Method method, Object[] params,
                                  ValidatorChain.ChainValidationResult validationResult) {
        if (context.getArgCount() == 0 && !(context.getSender() instanceof Player)) {
            // What a command without an argument answers by itself, with the alias that was typed.
            CommandRuntime.messages().send(context.getSender(), CommandKeys.UNKNOWN,
                    Arg.string("label", context.getCommandName()), Arg.string("help", helpCommand()));
            handleHelp(context.getSender());
            return;
        }
        super.executeCommand(context, method, params, validationResult);
    }

    /** Opens the status page. {@link #executeCommand} answers every sender that is not a player. */
    @CmdMapping(format = "")
    void openStatus(@CmdSender CommandSender sender) {
        status.open((Player) sender);
    }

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
        List<String> reply = ReloadReplies.isNativeConsole(sender) ? PluginManager.nativeConsoleReloadReply(summary) : summary;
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
                ReloadReplies.reload(sender, name, plugin.getPluginName(), plugin::reloadWithReport, false);
                return;
            }
        }
        for (JavaPlugin plugin : connectedExternalPlugins()) {
            if (plugin.getName().equalsIgnoreCase(name)) {
                ReloadReplies.reload(sender, plugin.getName(), plugin.getName(), () -> UltiToolsAPI.reload(plugin), true);
                return;
            }
        }
        CommandRuntime.messages().send(sender, UL_RELOAD_NOT_FOUND, Arg.string("module", String.valueOf(name)));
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

    static List<JavaPlugin> connectedExternalPlugins() {
        return Arrays.stream(Bukkit.getPluginManager().getPlugins())
                .filter(JavaPlugin.class::isInstance)
                .map(JavaPlugin.class::cast)
                .filter(UltiToolsAPI::isConnected)
                .sorted(Comparator.comparing(JavaPlugin::getName))
                .toList();
    }

    @CmdMapping(format = "owed")
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    void openOwedItems(@CmdSender Player player) { new OwedPage().open(player); }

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

    @CmdMapping(format = "schedule")
    @CmdTarget(CmdTarget.CmdTargetType.PLAYER)
    void openScheduledTasks(@CmdSender Player player) { new SchedulePage().open(player); }

    @CmdMapping(format = "schedule list")
    public void listScheduledTasks(@CmdSender CommandSender sender) { schedule.list(sender); }

    @CmdMapping(format = "schedule disable all")
    public void disableScheduledTasks(@CmdSender CommandSender sender) { schedule.disableAll(sender); }

    @CmdMapping(format = "help")
    public void help(@CmdSender CommandSender sender) {
        handleHelp(sender);
    }

    @CmdMapping(format = "list")
    public void listPlugins(@CmdSender CommandSender sender) {
        PluginManager manager = UltiTools.getInstance().getPluginManager();
        // Scripts count the loaded modules by these lines, so everything below is indented or marked.
        for (UltiToolsPlugin plugin : manager.getPluginList()) {
            File jar = manager.pluginsFolderJar(plugin);
            if (jar == null) {
                sender.sendMessage(plugin.getPluginName() + " " + plugin.getVersion());
            } else {
                CommandRuntime.messages().send(sender, UL_LIST_IN_PLUGINS, Arg.string("module", plugin.getPluginName()),
                        Arg.string("version", String.valueOf(plugin.getVersion())), Arg.string("file", jar.getName()));
            }
            Text missing = manager.missingOnServer(plugin);
            if (missing != null) {
                sender.sendMessage(Component.text("    ").append(CommandRuntime.messages().render(missing, sender)));
            }
        }
        for (JavaPlugin plugin : connectedExternalPlugins()) {
            CommandRuntime.messages().send(sender, UL_LIST_EXTERNAL, Arg.string("plugin", plugin.getName()),
                    Arg.string("version", plugin.getPluginMeta().getVersion()));
        }
        List<StartProblem> problems = manager.getStartProblems();
        if (!problems.isEmpty()) {
            CommandRuntime.messages().send(sender, UL_LIST_FAILED_TITLE, Arg.number("count", problems.size()));
            problems.forEach(problem -> sendProblem(sender, problem));
        }
        listUnappliedChanges(sender);
    }

    private static void sendProblem(CommandSender sender, StartProblem problem) {
        String name = problem.getVersion() == null ? problem.getName() : problem.getName() + " " + problem.getVersion();
        if (problem.isExternal()) {
            CommandRuntime.messages().send(sender, UL_LIST_FAILED_ENTRY_EXTERNAL, Arg.string("plugin", name));
        } else if (problem.getFile() == null || problem.getFile().equals(name)) {
            sender.sendMessage("  " + name);
        } else {
            CommandRuntime.messages().send(sender, UL_LIST_FAILED_ENTRY, Arg.string("module", name),
                    Arg.string("file", problem.getFile()));
        }
        CommandRuntime.messages().send(sender, UL_LIST_FAILED_REASON, Arg.string("reason", problem.getReason()));
        CommandRuntime.messages().send(sender, howToFix(problem));
    }

    static Text howToFix(StartProblem problem) {
        if (problem.getAdvice() != null) {
            return Text.of(problem.getKind() == StartProblem.Kind.JAVA ? UL_LIST_FAILED_FIX_JAVA : UL_LIST_FAILED_FIX_ADVICE,
                    Arg.text("advice", problem.getAdvice()));
        }
        return Text.of(switch (problem.getKind()) {
            case FILE -> UL_LIST_FAILED_FIX_FILE;
            case VERSION -> UL_LIST_FAILED_FIX_VERSION;
            case DEPENDENCY -> UL_LIST_FAILED_FIX_DEPENDENCY;
            case CYCLE -> UL_LIST_FAILED_FIX_CYCLE;
            case AFTER_CYCLE -> UL_LIST_FAILED_FIX_AFTER_CYCLE;
            case CONFIG -> UL_LIST_FAILED_FIX_CONFIG;
            case DUPLICATE -> UL_LIST_FAILED_FIX_DUPLICATE;
            case ERROR, JAVA, SERVER -> UL_LIST_FAILED_FIX_ERROR;
        });
    }

    /** The {@code /upm} changes the last start could not make; the others are in {@code /upm pending}. */
    static List<ModuleFileTransactions.StartOutcome> unappliedChanges() {
        var transactions = UltiTools.getInstance().getModuleFileTransactions();
        return transactions == null ? List.of() : transactions.startOutcomes().stream()
                .filter(outcome -> outcome.result() != ModuleFileTransactions.StartOutcome.Result.APPLIED).toList();
    }

    private static void listUnappliedChanges(CommandSender sender) {
        var unapplied = unappliedChanges();
        if (!unapplied.isEmpty()) {
            CommandRuntime.messages().send(sender, UL_LIST_CHANGES);
            unapplied.forEach(outcome -> PluginInstallCommands.sendStartOutcome(sender, outcome));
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
