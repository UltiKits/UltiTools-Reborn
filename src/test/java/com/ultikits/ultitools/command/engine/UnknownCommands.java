package com.ultikits.ultitools.command.engine;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.event.command.UnknownCommandEvent;

/** Creates the event for input no command matches. Its constructor took the sender before Paper 1.21.11 and takes the source since. */
final class UnknownCommands {
    private UnknownCommands() { }

    static UnknownCommandEvent event(CommandSourceStack source, String input, Component message) {
        try {
            var created = UnknownCommandEvent.class.getConstructors()[0];
            boolean bySender = created.getParameterTypes()[0] == CommandSender.class;
            return (UnknownCommandEvent) created.newInstance(bySender ? source.getSender() : source, input, message);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
