package com.ultikits.ultitools.manager;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.manager.PlayerToggleManager.Toggle;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.RejectedExecutionException;
import java.util.logging.Level;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * {@code player-settings} of the framework's {@code config.yml}, and the command that opens the page. The command
 * does not use the command engine, because Paper lets a command of the engine replace one of the same name.
 */
final class PlayerSettingsCommand {
    private static final String ENABLED = "player-settings.enabled";
    private static final String COMMAND = "player-settings.command";
    private static final String FIXED = "player-settings.fixed";
    private static final String DEFAULT_NAME = "settings";
    private static final Pattern NAME = Pattern.compile("[^\\s:/]+");

    private final PlayerToggleManager toggles;
    private final PlayerSettingsPage page;
    /** What the running server uses, and the file had at start-up. */
    private Settings settings = new Settings(false, DEFAULT_NAME);
    /** The entries of {@code fixed} as they are written, or {@code null} if it is no section. */
    private @Nullable Map<String, Object> fixed = Map.of();
    private boolean started;
    private boolean registered;
    /** Whether there was a toggle when the players were last told their commands. */
    private boolean offered;
    /** Whether a first toggle would come too late for the command. */
    private boolean tooLate;

    private record Settings(boolean enabled, @Nullable Object command) {
        static Settings of(ConfigurationSection config) {
            return new Settings(config.getBoolean(ENABLED, true), config.get(COMMAND, DEFAULT_NAME));
        }

        /** Returns {@code null} if the value cannot be a command name. An unquoted {@code off} is a boolean. */
        @Nullable String name() {
            String name = String.valueOf(command).strip().toLowerCase(Locale.ROOT);
            if (name.startsWith("/")) { name = name.substring(1); }
            return command instanceof Boolean || !NAME.matcher(name).matches() ? null : name;
        }

        String nameOrDefault() {
            String name = name();
            return name == null ? DEFAULT_NAME : name;
        }
    }

    PlayerSettingsCommand(PlayerToggleManager toggles, PlayerSettingsPage page) {
        this.toggles = toggles;
        this.page = page;
    }

    synchronized void start(LifecycleEventManager<Plugin> lifecycle, ConfigurationSection config) {
        settings = Settings.of(config);
        fix(config);
        toggles.onRegistration(this::registrationChanged);
        // Last of all handlers, so that everybody else's command is already there.
        lifecycle.registerEventHandler(LifecycleEvents.COMMANDS.newHandler(event -> onCommands(event.registrar())).monitor());
    }

    synchronized List<String> reload(ConfigurationSection config) {
        fix(config);
        List<String> lines = fixedProblems();
        if (!Settings.of(config).equals(settings)) { lines.add(line(ManagerKeys.SETTINGS_AFTER_RESTART)); }
        lines.forEach(line -> log(Level.WARNING, line));
        return lines;
    }

    private void fix(ConfigurationSection config) {
        // Not getConfigurationSection, which would add a missing section to the administrator's settings.
        Object value = config.get(FIXED);
        Map<String, Optional<Boolean>> usable = new LinkedHashMap<>();
        if (value instanceof ConfigurationSection section) {
            fixed = new LinkedHashMap<>();
            // Deep, because a dot in the name of a module or plugin divides the key into sections.
            section.getValues(true).forEach((id, entry) -> {
                if (!(entry instanceof ConfigurationSection)) {
                    fixed.put(id, entry);
                    usable.put(id, state(entry));
                }
            });
        } else {
            fixed = value == null ? Map.of() : null;
        }
        toggles.fix(usable);
    }

    /** YAML reads an unquoted {@code on} or {@code off} as a boolean. */
    private static Optional<Boolean> state(Object value) {
        if (value instanceof Boolean on) { return Optional.of(on); }
        String text = String.valueOf(value).strip().toLowerCase(Locale.ROOT);
        return "on".equals(text) ? Optional.of(true) : "off".equals(text) ? Optional.of(false) : Optional.empty();
    }

    private List<String> fixedProblems() {
        List<String> lines = new ArrayList<>();
        if (fixed == null) {
            lines.add(line(ManagerKeys.SETTINGS_FIXED_FORMAT));
            return lines;
        }
        Map<String, Toggle> current = toggles.current();
        fixed.forEach((id, value) -> {
            Toggle toggle = current.get(id);
            if (toggle == null) {
                lines.add(line(ManagerKeys.SETTINGS_FIXED_UNKNOWN, Arg.string("id", id)));
            } else if (state(value).isEmpty()) {
                Boolean answer = toggle.whenUnavailable();
                lines.add(line(ManagerKeys.SETTINGS_FIXED_INVALID, Arg.string("id", id), Arg.string("value", String.valueOf(value)),
                        Arg.text("answer", Text.of(answer == null ? ManagerKeys.SETTINGS_STATE_DEFAULT
                                : answer ? ManagerKeys.SETTINGS_STATE_ON : ManagerKeys.SETTINGS_STATE_OFF))));
            }
        });
        return lines;
    }

    /** Paper calls this once every plugin is enabled, before anybody can join, and again when data packs are reloaded. */
    synchronized void onCommands(Commands commands) {
        boolean first = !started;
        started = true;
        registered = false;
        offered = !toggles.registered().isEmpty();
        if (first) { fixedProblems().forEach(line -> log(Level.WARNING, line)); }
        tooLate = settings.enabled && !offered;
        if (!settings.enabled || !offered) { return; }
        String name = settings.nameOrDefault();
        if (first && settings.name() == null) {
            log(Level.WARNING, line(ManagerKeys.SETTINGS_COMMAND_INVALID, Arg.string("value", String.valueOf(settings.command)),
                    Arg.string("command", name)));
        }
        var root = commands.getDispatcher().getRoot();
        if (root.getChild(name) != null) {
            String holders = root.getChildren().stream().map(CommandNode::getName).filter(label -> label.endsWith(":" + name))
                    .sorted().collect(Collectors.joining(", "));
            log(Level.WARNING, line(ManagerKeys.SETTINGS_COMMAND_TAKEN, Arg.string("command", name),
                    Arg.string("holders", holders.isEmpty() ? name : holders)));
            return;
        }
        // Paper also asks this on other threads, so it must not check a permission.
        commands.register(LiteralArgumentBuilder.<CommandSourceStack>literal(name)
                .requires(source -> source.getSender() instanceof Player && !toggles.registered().isEmpty())
                .executes(context -> {
                    page.open((Player) context.getSource().getSender());
                    return Command.SINGLE_SUCCESS;
                }).build(), line(ManagerKeys.SETTINGS_TITLE));
        registered = true;
        if (first) {
            log(Level.INFO, line(ManagerKeys.SETTINGS_READY, Arg.string("command", name),
                    Arg.number("count", toggles.current().size()), Arg.string("ids", String.join(", ", toggles.current().keySet()))));
        }
    }

    /** Offers the command to players, or takes it from them, when the first toggle comes or the last one goes. */
    private synchronized void registrationChanged() {
        boolean any = !toggles.registered().isEmpty();
        if (!started || any == offered) { return; }
        offered = any;
        if (registered) {
            try {
                FrameworkScheduling.scheduler().global().run(() -> Bukkit.getOnlinePlayers().forEach(Player::updateCommands));
            } catch (RejectedExecutionException | IllegalPluginAccessException stopping) {
                Bukkit.getLogger().log(Level.FINE, "Players keep their commands while the server stops", stopping);
            }
        } else if (tooLate) {
            tooLate = false;
            log(Level.INFO, line(ManagerKeys.SETTINGS_LATE, Arg.string("command", settings.nameOrDefault())));
        }
    }

    private static String line(MessageKey key, Arg... args) {
        List<Arg> all = new ArrayList<>(List.of(args));
        all.add(Arg.string("file", new File(UltiTools.getInstance().getDataFolder(), "config.yml").getPath()));
        return FrameworkMessages.plain(key, all.toArray(Arg[]::new));
    }

    private static void log(Level level, String line) { Bukkit.getLogger().log(level, "[UltiTools-API] " + line); }
}
