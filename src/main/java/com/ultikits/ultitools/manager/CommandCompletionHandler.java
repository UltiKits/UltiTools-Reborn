package com.ultikits.ultitools.manager;

import com.destroystokyo.paper.event.server.AsyncTabCompleteEvent;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.utils.PayloadReader;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.event.server.TabCompleteEvent;
import org.bukkit.plugin.RegisteredListener;
import org.jetbrains.annotations.ApiStatus;

/**
 * Answers {@code command.complete}: what the server console would suggest for an unfinished command line.
 * <p>
 * <b>The input is a secret.</b> It may hold a password, so it is never logged, recorded or reported. Completers and
 * tab-completion listeners of other plugins are therefore called directly instead of through the server's event and
 * command dispatch, which log a failure together with its text; a failure is reported here by type only.
 * <p>
 * <b>Policy.</b> A line the panel may not run gets no suggestions, and no suggestion leads to such a line. Both ask
 * {@link CommandExecutionManager#refuses}, the check of {@code command.execute}, about the text that would run.
 * <p>
 * <b>Threads.</b> One daemon thread answers one request at a time: first the asynchronous tab-completion event, then
 * one short task on the server thread. At most one such task is queued, however many requests arrive, and a task
 * whose request has run out of time does nothing. {@value #MAX_WAITING} requests may wait; a newer one drops the
 * oldest. Every request is answered within {@value #DEADLINE_MS} ms, even while another plugin blocks.
 *
 * @since 7.11.0
 */
@ApiStatus.Internal
public final class CommandCompletionHandler implements CloudRequestHandler {

    /** The request type. */
    public static final String TYPE = "command.complete";
    static final String RESULT = "command.complete.result";
    static final String THREAD = "UltiTools-CommandCompletion";
    /** The gateway stops waiting after 3000 ms. */
    static final long DEADLINE_MS = 2500L;
    static final int MAX_WAITING = 8;
    static final int MAX_SUGGESTIONS = 100;
    static final int MAX_SUGGESTION_CHARS = 256;

    private static final int MAX_INPUT = 1000;
    private static final long WARNING_INTERVAL_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final Pattern INPUT = Pattern.compile("[^\\r\\n]*");

    private final Supplier<CommandExecutionManager> commands;
    private final BooleanSupplier enabled;
    private final Executor mainThread;
    private final ScheduledExecutorService timers;
    private final ThreadPoolExecutor worker;
    private final AtomicReference<Runnable> serverTask = new AtomicReference<>();
    private final AtomicBoolean serverTaskQueued = new AtomicBoolean();
    /** The plugin whose asynchronous listener is running; it alone can hold up every later request. */
    private volatile String asking;
    private Long lastWarning;

    /**
     * @param commands   the manager whose policy {@code command.execute} applies
     * @param enabled    whether the operator's {@code commands} switch is on now
     * @param mainThread runs work on the server thread
     * @param timers     runs the deadline of each request
     */
    public CommandCompletionHandler(Supplier<CommandExecutionManager> commands, BooleanSupplier enabled,
                                    Executor mainThread, ScheduledExecutorService timers) {
        this.commands = commands;
        this.enabled = enabled;
        this.mainThread = mainThread;
        this.timers = timers;
        this.worker = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(MAX_WAITING), task -> {
            Thread thread = new Thread(task, THREAD);
            thread.setDaemon(true);
            return thread;
        }, (task, pool) -> {
            if (!pool.isShutdown()) {
                if (pool.getQueue().poll() instanceof Question oldest) {
                    oldest.fail("Newer completion requests took its place.");
                }
                pool.execute(task);
            }
        });
        this.worker.allowCoreThreadTimeOut(true);
    }

    /** Drops the waiting requests; never waits. */
    public void shutdown() {
        worker.shutdownNow();
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        String input = new PayloadReader(request.id(), request.payload()).keys(new String[]{"input"})
                .string("input", 0, MAX_INPUT, INPUT);
        if (!enabled.getAsBoolean()) {
            JsonObject details = new JsonObject();
            details.addProperty("setting", Capability.COMMANDS.getConfigPath());
            channel.replyError(request.id(), RESULT, "disabled_by_config", Capability.COMMANDS.refusalMessage(),
                    details);
            return;
        }
        Question question = new Question(request.id(), channel, new TypedLine(input));
        try {
            timers.schedule(question::expire, DEADLINE_MS, TimeUnit.MILLISECONDS);
            worker.execute(question);
        } catch (RejectedExecutionException stopping) {
            // The framework is being disabled; the connection closes with it.
        }
    }

    /**
     * The typed text in the one form both the policy and the completers see, which is the form that would run:
     * without the optional slash and with single spaces. {@link #position} leads back to the typed text.
     */
    static final class TypedLine {
        final String text;
        private final String input;

        TypedLine(String input) {
            this.input = input;
            String canonical = CommandExecutionManager.canonicalCommandLine(input);
            boolean nextWord = !canonical.isEmpty() && !input.endsWith(canonical.substring(canonical.length() - 1));
            this.text = nextWord ? canonical + " " : canonical;
        }

        /** Where position {@code start} of {@link #text} is in the input. Both end alike, so it counts from there. */
        int position(int start) {
            int typed = input.length();
            for (int index = text.length(); index > start; index--) {
                char wanted = text.charAt(index - 1);
                if (wanted == ' ') {
                    continue;
                }
                do {
                    typed--;
                } while (input.charAt(typed) != wanted);
            }
            return typed;
        }
    }

    /** One request; it is answered exactly once, by its answer or by its deadline. */
    private final class Question implements Runnable {
        private final String id;
        private final CloudChannel channel;
        private final TypedLine line;
        private final AtomicBoolean answered = new AtomicBoolean();
        private final long expires = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(DEADLINE_MS);

        private Question(String id, CloudChannel channel, TypedLine line) {
            this.id = id;
            this.channel = channel;
            this.line = line;
        }

        private boolean isOver() {
            return answered.get() || !channel.isOpen();
        }

        private void answer(JsonObject data) {
            if (answered.compareAndSet(false, true)) {
                channel.replyOk(id, RESULT, data);
            }
        }

        private boolean fail(String message) {
            if (!answered.compareAndSet(false, true)) {
                return false;
            }
            channel.replyError(id, RESULT, "internal_error", message, null);
            return true;
        }

        private void expire() {
            String plugin = asking;
            if (channel.isOpen() && fail("The server did not answer in time.")) {
                warn("the panel got no command suggestions within " + DEADLINE_MS + " ms" + (plugin == null ? ""
                        : ", waiting for a tab-completion listener of " + plugin));
            }
        }

        @Override
        public void run() {
            if (isOver()) {
                return;
            }
            try {
                answer(ask());
            } catch (InterruptedException stopping) {
                Thread.currentThread().interrupt();
            } catch (TimeoutException late) {
                expire();
            } catch (Exception | Error failure) {
                warn("a command completer", failure);
                fail("The suggestions could not be computed.");
            }
        }

        private JsonObject ask() throws InterruptedException, ExecutionException, TimeoutException {
            CommandExecutionManager policy = commands.get();
            CommandSender sender = Bukkit.getServer().createCommandSender(ignored -> { });
            AsyncTabCompleteEvent event = new AsyncTabCompleteEvent(sender, "/" + line.text, true, null);
            CommandExecutionManager.duringPanelCompletion(() -> call(event, AsyncTabCompleteEvent.getHandlerList()));
            if (event.isCancelled()) {
                return data(CommandCompleter.Found.none(line.text), null);
            }
            List<String> handled = event.isHandled() ? new ArrayList<>(event.getCompletions()) : null;
            CompletableFuture<JsonObject> result = new CompletableFuture<>();
            onServerThread(result, () -> complete(new CommandCompleter(policy, sender), sender, handled, result));
            try {
                return result.get(Math.max(0L, expires - System.nanoTime()), TimeUnit.NANOSECONDS);
            } finally {
                result.cancel(false);
            }
        }

        private void complete(CommandCompleter completer, CommandSender sender, List<String> handled,
                              CompletableFuture<JsonObject> result) throws ReflectiveOperationException {
            // Without arguments the last word is a command name being typed, and only the names offered are checked.
            if (line.text.indexOf(' ') >= 0 && completer.refuses(line.text)) {
                result.complete(data(CommandCompleter.Found.none(line.text), completer));
                return;
            }
            if (handled != null) {
                finish(completer, sender, CommandCompleter.lastWord(line.text, fromEvent(handled)), result);
                return;
            }
            CompletableFuture<CommandCompleter.Found> found = completer.complete(line.text);
            if (found.isDone()) {
                finish(completer, sender, found.join(), result);
                return;
            }
            found.whenComplete((late, failure) -> {
                if (failure != null) {
                    result.completeExceptionally(failure);
                } else {
                    onServerThread(result, () -> finish(completer, sender, late, result));
                }
            });
        }

        /** The last step on the server thread: other plugins' synchronous event, then the policy and the limits. */
        private void finish(CommandCompleter completer, CommandSender sender, CommandCompleter.Found found,
                            CompletableFuture<JsonObject> result) {
            CommandCompleter.Found kept = found;
            if (TabCompleteEvent.getHandlerList().getRegisteredListeners().length > 0) {
                TabCompleteEvent event = new TabCompleteEvent(sender, "/" + line.text, new ArrayList<>(found.texts()));
                call(event, TabCompleteEvent.getHandlerList());
                kept = new CommandCompleter.Found(found.start(), found.before(),
                        event.isCancelled() ? List.of() : fromEvent(event.getCompletions()));
            }
            result.complete(data(kept, completer));
        }

        private List<String> fromEvent(List<String> texts) {
            return line.text.indexOf(' ') < 0 ? CommandCompleter.namesFromEvent(texts) : texts;
        }

        /** Narrows the suggestions to what the panel may run and the contract carries. */
        private JsonObject data(CommandCompleter.Found found, CommandCompleter completer) {
            JsonArray suggestions = new JsonArray();
            int start = line.position(found.start());
            boolean truncated = false;
            for (String text : new LinkedHashSet<>(found.texts())) {
                if (text == null || text.isEmpty() || text.length() > MAX_SUGGESTION_CHARS || start > MAX_INPUT) {
                    truncated = true;
                } else if (!completer.refuses(found.before() + text)) {
                    if (suggestions.size() == MAX_SUGGESTIONS) {
                        truncated = true;
                        break;
                    }
                    suggestions.add(text);
                }
            }
            JsonObject data = new JsonObject();
            data.addProperty("start", Math.min(start, MAX_INPUT));
            data.add("suggestions", suggestions);
            data.addProperty("truncated", truncated);
            return data;
        }

        /** Hands one step to the server thread, unless the request is already over when its turn comes. */
        private void onServerThread(CompletableFuture<JsonObject> result, ServerStep step) {
            if (result.isDone() || isOver()) {
                return;
            }
            serverTask.set(() -> {
                if (result.isDone() || isOver()) {
                    return;
                }
                CommandExecutionManager.duringPanelCompletion(() -> {
                    try {
                        step.run();
                    } catch (Exception | Error failure) {
                        result.completeExceptionally(failure);
                    }
                });
            });
            if (serverTaskQueued.compareAndSet(false, true)) {
                try {
                    mainThread.execute(() -> {
                        serverTaskQueued.set(false);
                        Runnable task = serverTask.getAndSet(null);
                        if (task != null) {
                            task.run();
                        }
                    });
                } catch (RuntimeException refused) {
                    serverTaskQueued.set(false);
                    result.completeExceptionally(refused);
                }
            }
        }
    }

    private interface ServerStep {
        void run() throws ReflectiveOperationException;
    }

    /** Calls an event's listeners as the server does, but keeps a failing listener's text out of the log. */
    private void call(Event event, HandlerList handlers) {
        for (RegisteredListener listener : handlers.getRegisteredListeners()) {
            if (listener.getPlugin().isEnabled()) {
                String plugin = listener.getPlugin().getName();
                if (event.isAsynchronous()) {
                    asking = plugin;
                }
                try {
                    listener.callEvent(event);
                } catch (Exception | Error failure) {
                    warn("a tab-completion listener of " + plugin, failure);
                } finally {
                    if (event.isAsynchronous()) {
                        asking = null;
                    }
                }
            }
        }
    }

    private void warn(String what, Throwable failure) {
        String failed = what;
        Throwable root = failure;
        while (root.getCause() != null) {
            if (root instanceof CommandCompleter.CompleterFailure) {
                failed = root.getMessage();
            }
            root = root.getCause();
        }
        warn(failed + " failed while the panel asked for suggestions (" + root.getClass().getName() + ")");
    }

    /** At most once a minute: a broken completer fails again on every key press. */
    private void warn(String what) {
        synchronized (this) {
            long now = System.nanoTime();
            if (lastWarning != null && now - lastWarning < WARNING_INTERVAL_NANOS) {
                return;
            }
            lastWarning = now;
        }
        PanelConnectionLog.log(Level.WARNING, "UltiCloud: " + what + ". What was typed is not logged.");
    }
}
