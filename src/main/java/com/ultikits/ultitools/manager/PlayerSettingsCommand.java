package com.ultikits.ultitools.manager;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.ultikits.ultitools.FrameworkConfigFile;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
    private static final Map<String, Object> DEFAULTS = Map.of(ENABLED, true, COMMAND, DEFAULT_NAME);
    private static final Pattern NAME = Pattern.compile("[^\\s:/]+");

    private final PlayerToggleManager toggles;
    private final PlayerSettingsPage page;
    /** What the running server uses, and the file had at start-up. */
    private Settings settings = new Settings(false, "false", DEFAULT_NAME, DEFAULT_NAME);
    /** The entries of {@code fixed} as they are written, or {@code null} if it is no section. */
    private @Nullable Map<String, Object> fixed = Map.of();
    private boolean started;
    private boolean registered;
    /** Whether there was a toggle when the players were last told their commands. */
    private boolean offered;
    /** Whether a first toggle would come too late for the command. */
    private boolean tooLate;
    /** The IDs that the log has named. */
    private final Set<String> listed = new HashSet<>();

    /** Both as written, and {@code enabled} and {@code name} are {@code null} if that cannot be used. */
    private record Settings(@Nullable Boolean enabled, String enabledText, @Nullable String name, String nameText) {
        static Settings of(ConfigurationSection config) {
            Map<String, String> written = FrameworkConfigFile.written(file(), "player-settings");
            Object enabled = value(config, ENABLED, written.get("enabled"));
            Object command = value(config, COMMAND, written.get("command"));
            String name = String.valueOf(command).strip().toLowerCase(Locale.ROOT);
            if (name.startsWith("/")) { name = name.substring(1); }
            return new Settings(state(enabled).orElse(null), written.getOrDefault("enabled", String.valueOf(enabled)),
                    command instanceof Boolean || !NAME.matcher(name).matches() ? null : name,
                    written.getOrDefault("command", String.valueOf(command)));
        }

        /** Bukkit gives a key without a value its default, so that is only noticed in the file. */
        private static @Nullable Object value(ConfigurationSection config, String path, @Nullable String written) {
            return written != null && !config.isSet(path) ? written : config.get(path, DEFAULTS.get(path));
        }

        boolean hasPage() { return enabled == null || enabled; }

        String nameOrDefault() { return name == null ? DEFAULT_NAME : name; }

        ReloadLines problems() {
            var lines = new ReloadLines();
            if (enabled == null) { lines.say(ManagerKeys.SETTINGS_ENABLED_INVALID, Arg.string("value", enabledText), fileArg()); }
            if (hasPage() && name == null) {
                lines.say(ManagerKeys.SETTINGS_COMMAND_INVALID, Arg.string("value", nameText),
                        Arg.string("command", DEFAULT_NAME), fileArg());
            }
            return lines;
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
        ReloadLines lines = fixedProblems();
        Settings written = Settings.of(config);
        lines.append(written.problems());
        if (!written.equals(settings)) { lines.say(ManagerKeys.SETTINGS_AFTER_RESTART, fileArg()); }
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
            FrameworkConfigFile.written(file(), "player-settings", "fixed").forEach((id, text) -> {
                // Bukkit leaves out an entry without a value.
                if (!section.isSet(id)) {
                    fixed.put(id, text);
                    usable.put(id, Optional.empty());
                }
            });
        } else {
            fixed = value == null ? Map.of() : null;
        }
        toggles.fix(usable);
    }

    /** YAML reads the unquoted words as booleans, and leaves them text in quotes. */
    private static Optional<Boolean> state(@Nullable Object value) {
        return switch (String.valueOf(value).strip().toLowerCase(Locale.ROOT)) {
            case "true", "on" -> Optional.of(true);
            case "false", "off" -> Optional.of(false);
            default -> Optional.empty();
        };
    }

    private ReloadLines fixedProblems() {
        var lines = new ReloadLines();
        if (fixed == null) {
            lines.say(ManagerKeys.SETTINGS_FIXED_FORMAT, fileArg());
            return lines;
        }
        Map<String, Toggle> current = toggles.current();
        fixed.forEach((id, value) -> {
            Toggle toggle = current.get(id);
            if (toggle == null) {
                lines.say(ManagerKeys.SETTINGS_FIXED_UNKNOWN, Arg.string("id", id), fileArg());
            } else if (state(value).isEmpty()) {
                Boolean answer = toggle.whenUnavailable();
                lines.say(ManagerKeys.SETTINGS_FIXED_INVALID, fileArg(), Arg.string("id", id), Arg.string("value", String.valueOf(value)),
                        Arg.text("answer", Text.of(answer == null ? ManagerKeys.SETTINGS_STATE_DEFAULT
                                : answer ? ManagerKeys.SETTINGS_STATE_ON : ManagerKeys.SETTINGS_STATE_OFF)));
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
        tooLate = settings.hasPage() && !offered;
        if (!offered) { return; }
        if (first) { settings.problems().forEach(line -> log(Level.WARNING, line)); }
        if (settings.hasPage()) { register(commands, first); }
        listIds();
    }

    private void register(Commands commands, boolean first) {
        String name = settings.nameOrDefault();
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
                    Arg.number("count", toggles.current().size())));
        }
    }

    /** Names the IDs that the administrator can write under {@code fixed}, each once, also if there is no page. */
    private synchronized void listIds() {
        List<String> ids = toggles.current().keySet().stream().filter(listed::add).toList();
        if (!ids.isEmpty()) {
            log(Level.INFO, line(ManagerKeys.SETTINGS_IDS, Arg.string("example", ids.getFirst()),
                    Arg.string("ids", String.join(", ", ids))));
        }
    }

    /** Offers the command to players, or takes it from them, when the first toggle comes or the last one goes. */
    private synchronized void registrationChanged() {
        if (!started) { return; }
        // On the next tick, because an owner registers its toggles one after another.
        if (!listed.containsAll(toggles.current().keySet())) { onNextTick(this::listIds); }
        boolean any = !toggles.registered().isEmpty();
        if (any == offered) { return; }
        offered = any;
        if (registered) {
            onNextTick(() -> Bukkit.getOnlinePlayers().forEach(Player::updateCommands));
        } else if (tooLate) {
            tooLate = false;
            log(Level.INFO, line(ManagerKeys.SETTINGS_LATE, Arg.string("command", settings.nameOrDefault())));
        }
    }

    private static void onNextTick(Runnable work) {
        try {
            FrameworkScheduling.scheduler().global().run(work);
        } catch (RejectedExecutionException | IllegalPluginAccessException stopping) {
            Bukkit.getLogger().log(Level.FINE, "Nobody needs this while the server stops", stopping);
        }
    }

    private static File file() { return new File(UltiTools.getInstance().getDataFolder(), "config.yml"); }

    private static Arg fileArg() { return Arg.string("file", file().getPath()); }

    private static String line(MessageKey key, Arg... args) {
        List<Arg> all = new ArrayList<>(List.of(args));
        all.add(fileArg());
        return FrameworkMessages.plain(key, all.toArray(Arg[]::new));
    }

    private static void log(Level level, String line) { Bukkit.getLogger().log(level, "[UltiTools-API] " + line); }
}
