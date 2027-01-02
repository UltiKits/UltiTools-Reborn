package com.ultikits.ultitools.compat;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.ParseResults;
import com.mojang.brigadier.context.CommandContext;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** What the framework reads from the server itself because Paper has no API for it, or dropped it. */
@ApiStatus.Internal
public final class ServerInternals {

    /** Makes the source for completions of a sender and its command source; {@code null} before 26.4. */
    private static final @Nullable Method COMPLETION_SOURCE = completionSource();

    private ServerInternals() { }

    /**
     * The file {@code /restart} runs: {@code settings.restart-script} in {@code spigot.yml}, and from 26.4
     * {@code watchdog.restart-script} in {@code config/paper-global.yml}.
     *
     * @throws ReflectiveOperationException if the server has neither
     */
    public static String restartScript(String fallback) throws ReflectiveOperationException {
        return restartScript(Server.Spigot.class, Bukkit.spigot(), fallback);
    }

    static String restartScript(Class<?> type, Object spigot, String fallback) throws ReflectiveOperationException {
        Method settings;
        try {
            settings = type.getMethod("getConfig");
        } catch (NoSuchMethodException moved) {
            Object global = Class.forName("io.papermc.paper.configuration.GlobalConfiguration").getMethod("get").invoke(null);
            Object watchdog = global.getClass().getField("watchdog").get(global);
            return (String) watchdog.getClass().getField("restartScript").get(watchdog);
        }
        return ((YamlConfiguration) settings.invoke(spigot)).getString("settings.restart-script", fallback);
    }

    /**
     * Brigadier's view of a command line, for completion. Until 26.3 the server has one command tree; from 26.4 it
     * keeps a second one that only completes, which its own console uses too.
     *
     * @param source the sender as the server's own command source
     */
    public static Function<String, ParseResults<Object>> commandParser(CommandSender sender, Object source)
            throws ReflectiveOperationException {
        Object server = call(Bukkit.getServer(), "getServer");
        return commandParser(call(server, "getCommands"), sender, source);
    }

    @SuppressWarnings("unchecked")
    static Function<String, ParseResults<Object>> commandParser(Object commands, CommandSender sender, Object source)
            throws ReflectiveOperationException {
        Object tree;
        try {
            tree = call(commands, "getDispatcher");
        } catch (NoSuchMethodException separated) {
            return completionParser(call(commands, "suggestionBox"), sender, source);
        }
        var dispatcher = (CommandDispatcher<Object>) tree;
        return line -> dispatcher.parse(line, source);
    }

    /**
     * The context to ask an argument type of the server for completions with. From 26.4 those types refuse the command
     * source and want the one the server makes for completions.
     */
    @SuppressWarnings("unchecked")
    public static CommandContext<Object> completing(CommandContext<CommandSourceStack> context) {
        var same = (CommandContext<Object>) (CommandContext<?>) context;
        CommandSourceStack source = context.getSource();
        if (COMPLETION_SOURCE == null || !COMPLETION_SOURCE.getParameterTypes()[1].isInstance(source)) {
            return same;
        }
        try {
            return same.copyFor(COMPLETION_SOURCE.invoke(null, source.getSender(), source));
        } catch (ReflectiveOperationException changed) {
            throw new IllegalStateException(changed);
        }
    }

    private static @Nullable Method completionSource() {
        try {
            return two(Class.forName("io.papermc.paper.command.brigadier.CommandSourceStackSuggestionContext"), "from",
                    CommandSender.class);
        } catch (ReflectiveOperationException older) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Function<String, ParseResults<Object>> completionParser(Object tree, CommandSender sender,
            Object source) throws ReflectiveOperationException {
        if (COMPLETION_SOURCE == null) {
            throw new NoSuchMethodException("CommandSourceStackSuggestionContext.from");
        }
        Object context = COMPLETION_SOURCE.invoke(null, sender, source);
        Method parse = two(tree.getClass(), "parse", String.class);
        return line -> {
            try {
                return (ParseResults<Object>) call(parse.invoke(tree, line, context), "parseResults");
            } catch (InvocationTargetException failure) {
                throw new IllegalStateException(failure.getCause());
            } catch (ReflectiveOperationException changed) {
                throw new IllegalStateException(changed);
            }
        };
    }

    /** A method with two parameters, the second of a type only the server has. */
    private static Method two(Class<?> type, String name, Class<?> first) throws NoSuchMethodException {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == 2
                    && method.getParameterTypes()[0] == first) {
                return method;
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private static Object call(Object target, String method) throws ReflectiveOperationException {
        return target.getClass().getMethod(method).invoke(target);
    }
}
