package io.papermc.paper.command.brigadier;

import java.util.function.UnaryOperator;
import org.bukkit.command.CommandSender;

/**
 * Stands in for the class with which Paper, from 26.4, makes the source that its argument types complete for. Until a
 * test sets {@link #conversion}, they complete for the command source, as on older servers.
 */
public final class CommandSourceStackSuggestionContext {

    public static UnaryOperator<Object> conversion = UnaryOperator.identity();

    private CommandSourceStackSuggestionContext() { }

    public static Object from(CommandSender sender, CommandSourceStack source) {
        return conversion.apply(source);
    }
}
