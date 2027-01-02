package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.UiSession;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Paper main thread only. Status and deadline wake the viewer lane, which owns rendering. */
final class PackPrompts {
    private final Map<Player, Prompt> prompts = new IdentityHashMap<>();

    private static final class Prompt {
        final UUID id;
        boolean answered;
        Frame frame;

        Prompt(UUID id) { this.id = id; }
    }

    private record Frame(UiSession<?> session, Consumer<Runnable> dispatch, Runnable render,
                         Consumer<CloseCause> interrupt) {}

    void offered(Player player, UUID id, Plugin plugin) {
        if (plugin == null) return;
        var prompt = new Prompt(id);
        // Vanilla remembers acceptance. Images and controls after a panel load need no second answer.
        if (prompts.putIfAbsent(player, prompt) != null) return;
        try {
            // Paper retires the task instead of running it if the player is on the death screen.
            if (player.getScheduler().runDelayed(plugin, ignored -> release(prompt), () -> release(prompt), 200L) == null)
                prompt.answered = true;
        } catch (RuntimeException | LinkageError unavailable) {
            prompt.answered = true; // Never wait without a deadline.
        }
    }

    boolean defer(UiSession<?> session, Consumer<Runnable> dispatch, Runnable render, Consumer<CloseCause> interrupt) {
        var prompt = prompts.get(session.viewer());
        if (prompt == null || prompt.answered || session.viewer().isDead()) return false;
        prompt.frame = new Frame(session, dispatch, render, interrupt);
        return true;
    }

    void answer(Player player, UUID id) {
        var prompt = prompts.get(player);
        if (prompt != null && prompt.id.equals(id)) release(prompt);
    }

    private static void release(Prompt prompt) {
        if (prompt.answered) return;
        prompt.answered = true;
        var frame = prompt.frame;
        if (frame != null) frame.dispatch.accept(() -> {
            if (prompt.frame != frame) return;
            prompt.frame = null;
            if (frame.session.isOpen()) frame.render.run();
        });
    }

    void forget(UiSession<?> session) {
        var prompt = prompts.get(session.viewer());
        if (prompt != null && prompt.frame != null && prompt.frame.session == session) prompt.frame = null;
    }

    void interrupt(Player player, CloseCause cause) {
        var prompt = prompts.get(player);
        if (prompt == null) return;
        // Vanilla replaces the pack question when opening a container, without sending a reply.
        if (cause == CloseCause.OTHER_SCREEN) prompt.answered = true;
        if (prompt.frame != null) {
            var frame = prompt.frame;
            prompt.frame = null;
            frame.interrupt.accept(cause);
        }
    }

    void reload() { prompts.keySet().forEach(player -> interrupt(player, CloseCause.OTHER)); }
    void quit(Player player) {
        var prompt = prompts.remove(player);
        if (prompt != null) prompt.frame = null; // UiRuntime owns DISCONNECTED.
    }
    void clear() {
        prompts.values().forEach(prompt -> prompt.frame = null);
        prompts.clear();
    }
}
