package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.scheduling.TaskContext;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * What other threads get for the placeholders of one host that only the server thread may compute: the text of the
 * request before. Each request has the server thread compute the text again on the next tick.
 */
@ApiStatus.Internal
final class PlaceholderTexts {
    /** @param player null for a method that does not take a player, so that all players share its text */
    record Request(PlaceholderMethod method, @Nullable UUID player, List<Object> arguments) { }

    private final TaskContext serverThread;
    private final int limit;
    /** Least recently used first. Guarded by this, like {@link #due}. */
    private final Map<Request, String> texts = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Request, Supplier<String>> due = new LinkedHashMap<>();
    private boolean closed;

    PlaceholderTexts(TaskContext serverThread, int limit) {
        this.serverThread = serverThread;
        this.limit = limit;
    }

    /**
     * Returns the last text at once, or empty text if there is none.
     *
     * @param compute runs on the server thread; null keeps the last text
     */
    synchronized String lastAndRefresh(Request request, Supplier<@Nullable String> compute) {
        if (!closed && due.size() < limit) {
            due.put(request, compute);
            if (due.size() == 1) {
                try {
                    serverThread.run(this::refresh);
                } catch (RejectedExecutionException | IllegalPluginAccessException unloading) {
                    // Paper refuses the tasks of a disabled UltiTools before the framework closes its schedulers.
                    due.clear();
                }
            }
        }
        return texts.getOrDefault(request, "");
    }

    /** Keeps the text that the server thread computed for a request of its own, if another thread asks for it too. */
    synchronized void update(Request request, String text) {
        texts.computeIfPresent(request, (same, last) -> text);
    }

    private void refresh() {
        Map<Request, Supplier<String>> requests;
        synchronized (this) {
            requests = new LinkedHashMap<>(due);
            due.clear();
        }
        // Not while holding the lock: the methods run author code, and other threads must not wait for it.
        requests.forEach((request, compute) -> store(request, compute.get()));
    }

    private synchronized void store(Request request, @Nullable String text) {
        if (closed || text == null) {
            return;
        }
        texts.put(request, text);
        if (texts.size() > limit) {
            texts.remove(texts.keySet().iterator().next());
        }
    }

    /** Releases the beans that the requests refer to. */
    synchronized void close() {
        closed = true;
        texts.clear();
        due.clear();
    }
}
