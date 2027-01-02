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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Internal entry point of the generated test-server plugin; not a test-kit API. */
@ApiStatus.Internal
public final class ProbePlugin extends JavaPlugin implements BasicCommand {
    private final Map<String, ProbeClient> testPlayers = new HashMap<>();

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
                getServer().getScheduler().runTask(this, () -> guarded(id, () -> reply(id, "OK", executeWithFeedback(value))));
                return;
            }
            if (args[1].startsWith("player-")) {
                // Scheduler tasks run early in a tick, before the phase that removes disconnected players.
                getServer().getScheduler().runTask(this, () -> guarded(id, () -> runPlayerOperation(id, args[1], value)));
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

    private void runPlayerOperation(String id, String operation, String value) {
        // The operand after the name may itself contain anything but a line break.
        String[] parts = value.split("\n", 2);
        String name = parts[0];
        switch (operation) {
            case "player-join" -> {
                if (getServer().getPlayerExact(name) != null) {
                    throw new IllegalStateException(name + " is already online");
                }
                testPlayers.put(name, new ProbeClient(getServer(), name));
                reply(id, "OK", "");
            }
            case "player-status" -> reply(id, "OK", testPlayer(name).status(getServer().getPlayerExact(name) != null));
            case "player-offers" -> reply(id, "OK", Boolean.toString(testPlayer(name).offers(parts[1])));
            case "player-dialogs" -> reply(id, "OK", Integer.toString(testPlayer(name).dialogs()));
            case "player-complete" -> {
                testPlayer(name).askSuggestions(parts[1]);
                reply(id, "OK", "");
            }
            case "player-suggestions" -> reply(id, "OK", testPlayer(name).suggestions());
            case "player-command" -> testPlayer(name).command(parts[1], () -> reply(id, "OK", ""));
            case "player-click" -> {
                testPlayer(name).click(Integer.parseInt(parts[1]));
                reply(id, "OK", "");
            }
            // Tasks the click schedules must not run in this tick's scheduler phase, before the player is removed.
            case "player-click-leave" -> testPlayer(name).afterScheduler(() -> guarded(id, () -> {
                testPlayer(name).click(Integer.parseInt(parts[1]));
                leave(id, name);
            }));
            case "player-leave" -> leave(id, name);
            default -> throw new IllegalArgumentException("Unknown probe operation " + operation);
        }
    }

    private ProbeClient testPlayer(String name) {
        ProbeClient client = testPlayers.get(name);
        if (client == null) {
            throw new IllegalStateException(name + " has not joined or was disconnected by the test");
        }
        return client;
    }

    private void leave(String id, String name) {
        ProbeClient client = testPlayers.remove(name);
        if (client != null) {
            client.leave();
        }
        // Paper removes the player later in this tick. A task without a delay could still run before that.
        getServer().getScheduler().runTaskLater(this, () -> reply(id, "OK", ""), 1);
    }

    private void guarded(String id, Runnable operation) {
        try {
            operation.run();
        } catch (RuntimeException | LinkageError failure) {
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
