package com.ultikits.ultitools.command.engine;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import org.bukkit.Bukkit;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandOrigin;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.annotations.command.CmdConfirm;
import com.ultikits.ultitools.annotations.command.CmdExecutor;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.ui.UiService;
import io.papermc.paper.command.brigadier.CommandSourceStack;

/** Adapts parsed Brigadier values to the existing validation and execution pipeline. */
final class CommandInvocation {
    private final BaseCommandExecutor executor;
    private final String commandName;
    private final CommandBindings bindings;

    CommandInvocation(BaseCommandExecutor executor) { this(executor, null); }
    CommandInvocation(BaseCommandExecutor executor, String commandName) {
        this(executor, commandName, null);
    }
    CommandInvocation(BaseCommandExecutor executor, String commandName, CommandBindings bindings) {
        this.bindings = bindings;
        this.executor = executor;
        this.commandName = commandName;
    }

    int run(CommandContext<CommandSourceStack> context, Method method, Map<String, Object> values) {
        if (!refused(context)) {
            var matched = context(context).withMatchedMethod(method, executor.getMappings().entrySet().stream()
                    .filter(entry -> entry.getValue().equals(method)).map(Map.Entry::getKey).findFirst().orElse(""));
            Map<String, Object> names = new LinkedHashMap<>();
            Map<String, Object> typed = new LinkedHashMap<>();
            values.forEach((key, value) -> {
                if (value instanceof ArgumentMapping.PlayerName player) names.put(key, player.name());
                else if (value instanceof ArgumentMapping.PlayerName[] players) {
                    names.put(key, Arrays.stream(players).map(ArgumentMapping.PlayerName::name).toArray(String[]::new));
                } else typed.put(key, value);
            });
            CommandRuntime.invoke(executor, matched.withParsedParams(typed), names,
                    origin(context.getSource(), method));
        }
        return Command.SINGLE_SUCCESS;
    }

    private CommandOrigin origin(CommandSourceStack source, Method method) {
        boolean panel = CommandExecutionManager.isPanelDispatch();
        var registration = bindings == null ? null : bindings.find(commandName);
        BooleanSupplier active = currentRegistration(registration);
        return new CommandOrigin(active, () -> active.getAsBoolean()
                && (registration == null || registration.command().tree().canUse(source)),
                () -> ui(registration), panel,
                method.isAnnotationPresent(CmdConfirm.class) ? Bukkit.getCurrentTick() : CommandOrigin.UNKNOWN_TICK);
    }

    private static UiService ui(CommandBindings.Binding registration) {
        SimpleContainer owner = switch (registration == null ? null : registration.owner()) {
            case UltiToolsPlugin module -> module.getContext();
            case ExternalPluginAdapter adapter -> adapter.getContext();
            case null, default -> null;
        };
        return owner == null ? null : owner.getBean(UiService.class);
    }

    private BooleanSupplier currentRegistration(CommandBindings.Binding registration) {
        if (bindings == null) return () -> true;
        return () -> {
            var framework = UltiTools.getInstance();
            return framework != null && framework.isEnabled() && registration != null
                    && registration.instance() == executor && registration == bindings.find(commandName)
                    && (!(registration.owner() instanceof ExternalPluginAdapter adapter)
                        || adapter.isConnected() && adapter.getJavaPlugin().isEnabled());
        };
    }

    int help(CommandContext<CommandSourceStack> context) {
        if (!refused(context)) executor.handleGatedHelp(context(context));
        return Command.SINGLE_SUCCESS;
    }

    boolean refused(CommandContext<CommandSourceStack> context) {
        if (!CommandExecutionManager.isPanelDispatch()) return false;
        var input = CommandInput.from(context);
        String label = rootName(input);
        var command = Bukkit.getServer().getCommandMap().getCommand(label);
        String[] args = input.rawArgs();
        String suffix = args.length == 0 ? "" : " " + String.join(" ", args);
        return CommandExecutionManager.refusePanelCommand(context.getSource().getSender(), command, label + suffix)
                || CommandExecutionManager.refusePanelCommand(context.getSource().getSender(), input.text());
    }

    com.ultikits.ultitools.abstracts.command.CommandContext context(CommandContext<CommandSourceStack> context) {
        var input = CommandInput.from(context);
        return com.ultikits.ultitools.abstracts.command.CommandContext.builder()
                .sender(context.getSource().getSender()).commandName(rootName(input)).alias(input.executionLabel())
                .rawArgs(input.rawArgs()).executorClass(executor.getClass()).executor(executor).build();
    }

    private String rootName(CommandInput input) {
        if (commandName != null) return commandName;
        CmdExecutor annotation = MergedAnnotationResolver.find(executor.getClass(), CmdExecutor.class);
        return annotation == null ? input.executionLabel() : annotation.alias()[0].toLowerCase(Locale.ROOT);
    }
}
