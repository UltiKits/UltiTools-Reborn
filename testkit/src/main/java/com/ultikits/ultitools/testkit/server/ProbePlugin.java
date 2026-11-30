package com.ultikits.ultitools.testkit.server;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;
import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;

import java.util.ArrayList;
import java.util.List;

/** Internal entry point of the generated test-server plugin; not a test-kit API. */
@ApiStatus.Internal
public final class ProbePlugin extends JavaPlugin implements BasicCommand {
    @Override
    public void onEnable() {
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> event.registrar().register(ProbeProtocol.LABEL, this));
    }

    @Override
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    public boolean canUse(CommandSender sender) {
        // Only the server's actual console sender may invoke the probe.
        return sender == getServer().getConsoleSender();
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        if (!canUse(source.getSender()) || args.length != 3 || !args[0].matches(ProbeProtocol.ID_PATTERN)) {
            return;
        }
        String id = args[0];
        try {
            String value = ProbeProtocol.decode(args[2]);
            if (args[1].equals("console")) {
                // Paper queues nested Brigadier dispatches. Leave that context before collecting feedback.
                getServer().getScheduler().runTask(this, () -> replyToConsole(id, value));
                return;
            }
            String result = switch (args[1]) {
                case "module" -> Boolean.toString(isModuleLoaded(value));
                case "external-plugin" -> Boolean.toString(isExternalPluginConnected(value));
                case "command" -> Boolean.toString(getServer().getCommandMap().getKnownCommands().containsKey(value));
                case "barrier" -> "";
                default -> throw new IllegalArgumentException("Unknown probe operation " + args[1]);
            };
            reply(id, "OK", result);
        } catch (RuntimeException failure) {
            reply(id, "FAIL", failure.toString());
        }
    }

    private boolean isModuleLoaded(String name) {
        var framework = getServer().getPluginManager().getPlugin("UltiTools");
        return framework instanceof UltiTools ultiTools && ultiTools.isEnabled()
                && ultiTools.getPluginManager().getPluginList().stream()
                .anyMatch(module -> name.equals(module.getPluginName()));
    }

    private boolean isExternalPluginConnected(String name) {
        var plugin = getServer().getPluginManager().getPlugin(name);
        // Bukkit normalizes spaces to underscores; do not accept a different plugin that merely provides this name.
        return plugin instanceof JavaPlugin external && external.getName().equals(name.replace(' ', '_'))
                && external.isEnabled() && UltiToolsAPI.isConnected(external);
    }

    private void replyToConsole(String id, String command) {
        try {
            reply(id, "OK", executeWithFeedback(command));
        } catch (RuntimeException failure) {
            reply(id, "FAIL", failure.toString());
        }
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private String executeWithFeedback(String command) {
        List<String> feedback = new ArrayList<>();
        Thread commandThread = Thread.currentThread();
        var plainText = PlainTextComponentSerializer.plainText();
        var sender = getServer().createCommandSender(message -> {
            // Only collect feedback on the same thread that dispatched the command.
            if (Thread.currentThread() == commandThread) {
                feedback.add(plainText.serialize(message));
            }
        });
        if (!getServer().dispatchCommand(sender, command)) {
            throw new IllegalArgumentException("No registered command accepted: " + command);
        }
        return String.join("\n", feedback);
    }

    private void reply(String id, String status, String payload) {
        getLogger().info(ProbeProtocol.TAG + " " + id + " " + status + " " + ProbeProtocol.encode(payload));
    }
}
