package com.ultikits.ultitools.command.engine;

import com.ultikits.ultitools.compat.Platform;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.command.UnknownCommandEvent;

/**
 * Recovers unavailable literals rejected before a framework fallback can run.
 * Vanilla {@code /execute run} keeps its syntax error because Paper's API hides the child nodes
 * needed to diagnose the missing permission.
 */
final class HiddenCommandListener implements Listener {
    private final CommandBindings bindings;

    HiddenCommandListener(CommandBindings bindings) {
        this.bindings = bindings;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUnknownCommand(UnknownCommandEvent event) throws CommandSyntaxException {
        var source = Platform.source(event);
        var target = bindings.replyTarget(event.getCommandLine(), source);
        if (target == null || !target.replies().unavailableLiteral(target.input(), source)) return;
        event.message(null);
        target.replies().reply(target.input(), source);
    }
}
