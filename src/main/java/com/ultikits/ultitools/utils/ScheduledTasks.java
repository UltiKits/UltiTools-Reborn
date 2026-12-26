package com.ultikits.ultitools.utils;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ScheduledTask.Action;
import com.ultikits.ultitools.utils.ScheduledTask.LastRun;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;

/**
 * The scheduled tasks of this server ({@code schedule-tasks}, {@code schedule-times} and {@code schedule-runs} in the
 * panel contract). They are kept in {@code <server root>/.ultikits/schedule.json} and run without a panel connection.
 *
 * <p><b>Threads.</b> One daemon thread, {@code UltiTools-Schedule}, is the only one that changes {@link #state} or
 * writes the file, so changes need no lock. It looks at the wall clock once a second. Checks, commands, announcements
 * and the restart itself run on the server thread.</p>
 *
 * <p><b>The file</b> belongs to the framework; no operator is asked to edit it, and the panel's file manager refuses
 * its directory. A file that cannot be read is never treated as an empty list and never written over: no task runs and
 * every operation is refused until the next start.</p>
 */
@ApiStatus.Internal
public final class ScheduledTasks implements AutoCloseable {
    static final int MAX_TASKS = 50;
    /** A run that would start later than this after its time is missed, not made up. */
    static final long MAX_LATE_MS = 60_000L;
    private static final long MAX_FILE_BYTES = 4L * 1024 * 1024;
    private static final long CLOSE_WAIT_MS = 3_000L;
    private static final long MAX_REVISION = (1L << 53) - 1;
    private static final String FILE_NAME = "schedule.json";
    /** The seconds before a restart at which the players are reminded. */
    private static final int[] REMINDERS = {10, 30, 60, 120, 180, 300, 600};
    private static final MessageKey RESTART_IN = MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule.restart_in");
    private static final MessageKey RESTART_CANCELLED =
            MessageKey.of(MessageKey.FRAMEWORK_NAMESPACE, "schedule.restart_cancelled");
    // A stored null is a value ("no reason"), so nulls are written.
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private static final Logger LOGGER = Logger.getLogger(ScheduledTasks.class.getName());

    private final Path file;
    private final Clock clock;
    private final LongSupplier nanos;
    private final Executor server;
    private final CommandExecutionManager commands;
    private final BukkitPowerExecutor power;
    private final Consumer<RemoteActionLog.Entry> actionLog;
    private final ScheduledThreadPoolExecutor worker;
    private final Map<String, Run> running = new ConcurrentHashMap<>();
    /** Raised by {@link #disableAll()} on the caller's thread, so that a stop never waits for the disk. */
    private final AtomicInteger stopsAsked = new AtomicInteger();
    /** Written by the task thread, as are the fields below; null in {@link #state} means an unreadable file. */
    private volatile State state;
    private int stopsApplied;
    private boolean unsaved;
    private long lastSeen;

    /** All tasks in the order they were created; {@code revision} counts the changes, not the runs. */
    public record State(long revision, List<ScheduledTask> tasks) { }

    /** The answer to a save. */
    record Saved(long revision, String id) { }

    /** Why a run may not start; {@code detail} is the setting or blocklist entry responsible, if any. */
    private record Problem(String reason, String detail) { }

    /** An operation that was refused and changed nothing. */
    public static final class Refusal extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String code;
        private final String detail;

        Refusal(String code, String detail, String message) {
            super(message);
            this.code = code;
            this.detail = detail;
        }

        /** @return the contract's error code */
        public String code() {
            return code;
        }

        /** @return the switch of {@code disabled_by_config} or the entry of {@code command_blocked}, else null */
        String detail() {
            return detail;
        }
    }

    /** One run from its trigger until its result is stored. */
    private static final class Run {
        private final String id;
        private final String name;
        private final long at;
        private final boolean manual;
        /** The value of {@link #stopsApplied} at the trigger; a different {@link #stopsAsked} means stopped. */
        private final int stops;
        /** Completed with null when a manual run starts, or with the reason it did not. */
        private final CompletableFuture<String> started = new CompletableFuture<>();
        private volatile boolean cancelled;
        private volatile boolean begun;
        private volatile boolean restarting;
        // The countdown; task thread only.
        private boolean counting;
        private long deadline;
        private long told;

        private Run(String id, String name, long at, boolean manual, int stops) {
            this.id = id;
            this.name = name + " (" + id + ")";
            this.at = at;
            this.manual = manual;
            this.stops = stops;
        }
    }

    ScheduledTasks(Path file, Clock clock, LongSupplier nanos, Executor server, CommandExecutionManager commands,
                   BukkitPowerExecutor power, Consumer<RemoteActionLog.Entry> actionLog) {
        this.file = file;
        this.clock = clock;
        this.nanos = nanos;
        this.server = server;
        this.commands = commands;
        this.power = power;
        this.actionLog = actionLog;
        worker = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "UltiTools-Schedule");
            thread.setDaemon(true);
            return thread;
        });
        try {
            state = read();
        } catch (IOException | RuntimeException failure) {
            LOGGER.log(Level.WARNING, "The scheduled tasks in " + file + " cannot be read (" + failure + "). No task "
                    + "runs and none can be changed. The file is left as it is: repair or remove it, then restart.");
        }
    }

    /**
     * Reads the tasks and starts the clock. The server thread is reached through Bukkit's scheduler: while an empty
     * server is paused, Paper 26.3 still runs that one but not the global region scheduler the framework uses.
     */
    public static ScheduledTasks start(UltiTools plugin) {
        ScheduledTasks tasks = new ScheduledTasks(CredentialStore.stateDirectory().resolve(FILE_NAME),
                Clock.systemDefaultZone(), System::nanoTime,
                task -> PluginInitiationUtils.scheduleUnlessDisabling("scheduled task", () -> {
                    Bukkit.getScheduler().runTask(plugin, task);
                    return null;
                }), plugin.getCommandExecutionManager(), BukkitPowerExecutor.create(),
                entry -> plugin.getRemoteActionLog().record(entry));
        tasks.worker.scheduleWithFixedDelay(tasks::tick, 1, 1, TimeUnit.SECONDS);
        return tasks;
    }

    // ---- operations, from any thread ----

    /**
     * @return the current tasks
     * @throws Refusal {@code internal_error} when the file could not be read
     */
    public State snapshot() {
        State now = state;
        if (now == null) {
            throw new Refusal("internal_error", null, "The scheduled tasks could not be read when the server started.");
        }
        return now;
    }

    /** @return the present moment by the clock and in the time zone the tasks run by */
    ZonedDateTime now() {
        return ZonedDateTime.now(clock);
    }

    /** @return the next three runs, earliest first; empty while the task is disabled */
    public List<Long> nextRuns(ScheduledTask task) {
        return task.nextRuns(clock.getZone());
    }

    /**
     * Creates (null {@code id}) or replaces a task. Completes once the change is on disk. A disabled task is saved
     * without looking at the switches or the blocklist, so that a task can always be turned off. The blocklist check
     * covers the name as typed; other names of the same command are resolved on the server thread, before each run.
     */
    CompletableFuture<Saved> save(long revision, JsonObject definition) {
        return submit(() -> {
            // First what is due by now: the new time is counted from this moment, which would lose that run.
            long time = clock.millis();
            tick(time);
            State now = snapshot();
            ScheduledTask task = parsed(definition);
            requireRevision(now, revision);
            boolean created = task.id() == null;
            ScheduledTask old = created ? null : require(now, task.id());
            if (created && now.tasks().size() >= MAX_TASKS) {
                throw new Refusal("schedule_limit", null, "This server already has " + MAX_TASKS + " scheduled tasks.");
            }
            if (task.enabled()) {
                requireSwitchedOn(task);
            }
            List<ScheduledTask> tasks = new ArrayList<>(now.tasks());
            ScheduledTask saved = created ? created(task, time) : replacing(old, task, time);
            if (created) {
                tasks.add(saved);
            } else {
                tasks.set(tasks.indexOf(old), saved);
            }
            return new Saved(commit(now, tasks), saved.id());
        });
    }

    private void requireSwitchedOn(ScheduledTask task) {
        Problem problem = switchedOff(task);
        if (problem != null && "command_blocked".equals(problem.reason())) {
            throw new Refusal(problem.reason(), problem.detail(), "The command '" + problem.detail() + "' is blocked.");
        }
        if (problem != null) {
            throw new Refusal("disabled_by_config", problem.detail(), Capability.configurableRefusal(problem.detail()));
        }
    }

    private ScheduledTask created(ScheduledTask task, long time) {
        return task.saved(UUID.randomUUID().toString(), time, null, 0L).scheduled(time, clock.getZone());
    }

    /** An interval keeps its rhythm unless the task was disabled or its time changed. */
    private ScheduledTask replacing(ScheduledTask old, ScheduledTask task, long time) {
        boolean sameRhythm = old.enabled() && old.when().equals(task.when());
        return task.saved(old.id(), sameRhythm ? old.anchor() : time, old.lastRun(), old.fired())
                .scheduled(time, clock.getZone());
    }

    /** Deletes a task. Completes with the new revision once the change is on disk. */
    CompletableFuture<Long> delete(long revision, String id) {
        return submit(() -> {
            State now = snapshot();
            requireRevision(now, revision);
            List<ScheduledTask> tasks = new ArrayList<>(now.tasks());
            tasks.remove(require(now, id));
            return commit(now, tasks);
        });
    }

    /** Starts a task now, even a disabled one. Completes with null when it started, or with the contract's reason. */
    CompletableFuture<String> run(String id) {
        return submit(() -> {
            ScheduledTask task = require(snapshot(), id);
            return running.containsKey(id) ? CompletableFuture.completedFuture("still_running")
                    : trigger(task, clock.millis(), true).started;
        }).thenCompose(started -> started);
    }

    /**
     * Disables every task and cancels every countdown. The stop takes effect before this method returns, whatever the
     * disk does; it also cancels a restart that somebody started by hand from a disabled task. Completes with the
     * number of tasks disabled, or with {@code write_denied} when they are only disabled until the next start.
     */
    public CompletableFuture<Integer> disableAll() {
        stopsAsked.incrementAndGet();
        return submit(() -> {
            stopsApplied++;
            State now = snapshot();
            int enabled = (int) now.tasks().stream().filter(ScheduledTask::enabled).count();
            if (enabled > 0) {
                state = new State(now.revision() + 1, now.tasks().stream().map(ScheduledTask::disabled).toList());
            }
            if ((enabled > 0 || unsaved) && !store()) {
                throw new Refusal("write_denied", null, "The scheduled tasks are disabled only until the next start: "
                        + file + " could not be written.");
            }
            return enabled;
        });
    }

    /** Ends the thread. A countdown is recorded as cancelled, and saves accepted before are still written. */
    @Override
    public void close() {
        onWorker(() -> {
            for (Run run : running.values()) {
                if (run.begun && !run.restarting) {
                    finish(run, failed(run, "cancelled", "The server stopped before the restart."));
                } else {
                    run.cancelled = true;
                    run.started.completeExceptionally(stopping());
                }
            }
        });
        worker.shutdown();
        try {
            if (!worker.awaitTermination(CLOSE_WAIT_MS, TimeUnit.MILLISECONDS)) {
                LOGGER.warning("The scheduled tasks were still being written to " + file + " when the server stopped.");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    // ---- the task thread ----

    <T> CompletableFuture<T> submit(Supplier<T> work) {
        try {
            return CompletableFuture.supplyAsync(work, worker);
        } catch (RejectedExecutionException closed) {
            return CompletableFuture.failedFuture(stopping());
        }
    }

    private void onWorker(Runnable work) {
        try {
            worker.execute(work);
        } catch (RejectedExecutionException closed) {
            LOGGER.fine("The scheduled tasks have stopped.");
        }
    }

    private static Refusal stopping() {
        return new Refusal("internal_error", null, "The server is stopping.");
    }

    /** One look at the clocks. Never throws: that would end the repetition. */
    void tick() {
        tick(clock.millis());
    }

    private void tick(long time) {
        try {
            if (state == null) {
                return;
            }
            if (time < lastSeen) {
                // The clock was set back: a run it only passed by mistake is due again, one it started is not.
                update(task -> task.scheduled(time, clock.getZone()));
            }
            lastSeen = time;
            for (ScheduledTask task : state.tasks()) {
                if (task.next() <= time) {
                    due(task, time);
                }
            }
            for (Run run : running.values()) {
                if (run.counting) {
                    countDown(run);
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.log(Level.WARNING, "The scheduled tasks could not be checked.", failure);
        }
    }

    private void due(ScheduledTask task, long time) {
        long at = task.next();
        boolean missed = time - at > MAX_LATE_MS;
        update(one -> one.id().equals(task.id())
                ? one.startedFor(missed ? one.fired() : at).scheduled(time, clock.getZone()) : one);
        if (missed) {
            logMissed(task, at);
        } else if (running.containsKey(task.id())) {
            record(new Run(task.id(), task.name(), at, false, stopsApplied),
                    new LastRun(at, LastRun.SKIPPED, "still_running", null));
        } else {
            trigger(task, at, false);
        }
    }

    private static void logMissed(ScheduledTask task, long at) {
        LOGGER.info("The scheduled task '" + task.name() + "' missed its run at " + Instant.ofEpochMilli(at)
                + ": the server could not start it within " + MAX_LATE_MS / 1000 + " seconds.");
    }

    private Run trigger(ScheduledTask task, long at, boolean manual) {
        Run run = new Run(task.id(), task.name(), at, manual, stopsApplied);
        running.put(run.id, run);
        try {
            server.execute(() -> begin(run));
        } catch (RuntimeException failure) {
            // It will never begin, so it must not count as running.
            running.remove(run.id, run);
            throw failure;
        }
        return run;
    }

    private void countDown(Run run) {
        long left = run.deadline - nanos.getAsLong();
        ScheduledTask task = find(state, run.id);
        if (stopped(run) || task == null || !task.restarts()) {
            finish(run, failed(run, "cancelled", null));
        } else if (left <= 0) {
            endCountdown(run);
        } else {
            long seconds = TimeUnit.NANOSECONDS.toSeconds(left + TimeUnit.SECONDS.toNanos(1) - 1);
            for (int mark : REMINDERS) {
                if (seconds <= mark) {
                    remind(run, mark, seconds);
                    break;
                }
            }
        }
    }

    /** Hands the restart to the server thread, or ends the run: whatever fails here, the task can run again. */
    private void endCountdown(Run run) {
        run.counting = false;
        String problem = "The server was not restarted, because the result could not be saved to "
                + ".ultikits/schedule.json first. Check the disk space and the file permissions.";
        try {
            // On disk before the restart: afterwards nobody is left to write it. Without it there is no restart.
            put(run.id, new LastRun(run.at, LastRun.SUCCEEDED, null, null));
            if (store()) {
                server.execute(() -> restart(run));
                return;
            }
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.log(Level.WARNING, "The scheduled task '" + run.name + "' could not restart the server.", failure);
            problem = "The restart could not be started; see the server log.";
        }
        finish(run, failed(run, "error", problem));
    }

    private void remind(Run run, int mark, long seconds) {
        if (mark < run.told) {
            run.told = mark;
            tell(RESTART_IN, Arg.duration("time", Duration.ofSeconds(seconds)));
        }
    }

    private void tell(MessageKey key, Arg... arguments) {
        server.execute(() -> {
            Bukkit.getOnlinePlayers().forEach(player -> FrameworkMessages.messages().send(player, key, arguments));
            FrameworkMessages.messages().send(Bukkit.getConsoleSender(), key, arguments);
        });
    }

    /** The one end of a run that began: makes room for the next, then records the result. */
    private void finish(Run run, LastRun result) {
        if (running.remove(run.id, run)) {
            boolean announced = run.told > 0;
            run.counting = false;
            record(run, result);
            if (announced && !LastRun.SUCCEEDED.equals(result.outcome())) {
                tell(RESTART_CANCELLED);
            }
        }
    }

    /** Stores and logs a result; a task deleted meanwhile has only the log. */
    private void record(Run run, LastRun result) {
        if (find(state, run.id) != null) {
            put(run.id, result);
            store();
        }
        if (LastRun.FAILED.equals(result.outcome())) {
            LOGGER.warning("The scheduled task '" + run.name + "' failed: " + result.reason()
                    + (result.message() == null ? "." : ". " + result.message()));
        }
        audit(run, result);
    }

    /** One entry per run, without command text: each command has its own entry. */
    private void audit(Run run, LastRun result) {
        String actor = run.manual ? "panel" : "schedule";
        actionLog.accept(LastRun.SUCCEEDED.equals(result.outcome())
                ? RemoteActionLog.Entry.allowed(Capability.NONE, "schedule.run", run.name, actor)
                : RemoteActionLog.Entry.denied(Capability.NONE, "schedule.run", run.name, actor,
                        result.outcome() + ": " + result.reason()));
    }

    private void put(String id, LastRun result) {
        update(task -> task.id().equals(id) ? task.withLastRun(result) : task);
    }

    private void update(UnaryOperator<ScheduledTask> change) {
        state = new State(state.revision(), state.tasks().stream().map(change).toList());
    }

    /** Writes first and changes the memory only after that, so a refused change has changed nothing. */
    private long commit(State old, List<ScheduledTask> tasks) {
        State next = new State(old.revision() + 1, List.copyOf(tasks));
        try {
            write(next);
        } catch (IOException failure) {
            LOGGER.log(Level.WARNING, "The scheduled tasks could not be written to " + file + ".", failure);
            throw new Refusal("write_denied", null, "The scheduled tasks could not be written.");
        }
        state = next;
        for (Run run : running.values()) {
            ScheduledTask before = find(old, run.id);
            ScheduledTask after = find(next, run.id);
            if (after == null || before != null && before.enabled() && !after.enabled()) {
                // Kept in the run, so enabling the task again does not bring the restart back.
                run.cancelled = true;
            }
        }
        return next.revision();
    }

    /** Writes what is in memory; on failure the memory stays ahead of the file until the next write. */
    private boolean store() {
        try {
            write(state);
            return true;
        } catch (IOException failure) {
            unsaved = true;
            LOGGER.log(Level.WARNING, "The scheduled tasks could not be written to " + file + ".", failure);
            return false;
        }
    }

    private void write(State next) throws IOException {
        JsonObject root = new JsonObject();
        root.addProperty("version", 1);
        root.addProperty("revision", next.revision());
        JsonArray tasks = new JsonArray();
        next.tasks().forEach(task -> tasks.add(task.toStored()));
        root.add("tasks", tasks);
        try {
            OwnerOnlyAtomicFile.write(file, FILE_NAME + ".tmp", out -> GSON.toJson(root, out));
        } catch (RuntimeException failure) {
            // Gson wraps the IOException of a full disk when the content is larger than the writer's buffer.
            throw new IOException(failure);
        }
        unsaved = false;
    }

    private State read() throws IOException {
        byte[] bytes;
        try (InputStream in = Files.newInputStream(file)) {
            bytes = in.readNBytes((int) MAX_FILE_BYTES + 1);
        } catch (NoSuchFileException none) {
            return new State(0, List.of());
        }
        if (bytes.length > MAX_FILE_BYTES) {
            throw new IOException("it is larger than " + MAX_FILE_BYTES + " bytes");
        }
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        PayloadReader in = new PayloadReader(null, ScheduledTask.object(JsonParser.parseString(text)));
        // Before the names of the fields: a newer version may have added some.
        if (in.integer("version", 1, Integer.MAX_VALUE) != 1) {
            throw new IOException("it was written by a newer version of UltiTools");
        }
        in.keys(new String[] {"version", "revision", "tasks"});
        long time = clock.millis();
        List<ScheduledTask> tasks = new ArrayList<>();
        for (JsonElement element : in.array("tasks", 0, MAX_TASKS)) {
            tasks.add(ScheduledTask.parseStored(ScheduledTask.object(element)).scheduled(time, clock.getZone()));
        }
        if (tasks.stream().map(ScheduledTask::id).distinct().count() != tasks.size()) {
            throw new IOException("two tasks have the same id");
        }
        return new State(in.integer("revision", 0, MAX_REVISION), List.copyOf(tasks));
    }

    private static ScheduledTask parsed(JsonObject definition) {
        try {
            return ScheduledTask.parse(definition);
        } catch (InvalidFrameException invalid) {
            throw new Refusal(invalid.code(), null, invalid.getMessage());
        }
    }

    private static void requireRevision(State now, long revision) {
        if (now.revision() != revision) {
            throw new Refusal("schedule_changed", null, "The scheduled tasks were changed after they were read.");
        }
    }

    private static ScheduledTask require(State now, String id) {
        ScheduledTask task = find(now, id);
        if (task == null) {
            throw new Refusal("schedule_not_found", null, "There is no scheduled task with this id.");
        }
        return task;
    }

    private static ScheduledTask find(State now, String id) {
        return now.tasks().stream().filter(task -> task.id().equals(id)).findFirst().orElse(null);
    }

    private static LastRun failed(Run run, String reason, String message) {
        return new LastRun(run.at, LastRun.FAILED, reason, message);
    }

    // ---- the server thread ----

    private boolean stopped(Run run) {
        return run.cancelled || run.stops != stopsAsked.get();
    }

    private void begin(Run run) {
        ScheduledTask task = find(state, run.id);
        boolean late = !run.manual && clock.millis() - run.at > MAX_LATE_MS;
        if (stopped(run) || task == null || late) {
            if (late && task != null) {
                logMissed(task, run.at);
            }
            running.remove(run.id, run);
            run.started.complete("error");
            return;
        }
        LastRun result = failed(run, "error", "The task ended unexpectedly; see the server log.");
        try {
            result = perform(run, task);
        } catch (RuntimeException | LinkageError failure) {
            LOGGER.log(Level.WARNING, "The scheduled task '" + task.name() + "' could not run.", failure);
        } finally {
            // Also after an Error, or the task would count as running for ever.
            if (result != null) {
                LastRun ended = result;
                onWorker(() -> finish(run, ended));
                run.started.complete(null);
            }
        }
    }

    /** @return the result, or null when the run goes on with a countdown or a manual run did not start */
    private LastRun perform(Run run, ScheduledTask task) {
        Problem problem = problem(task);
        if (problem != null) {
            if (!run.manual) {
                return new LastRun(run.at, LastRun.SKIPPED, problem.reason(), null);
            }
            running.remove(run.id, run);
            run.started.complete(problem.reason());
            return null;
        }
        run.begun = true;
        run.started.complete(null);
        for (int i = 0; i < task.actions().size(); i++) {
            Action action = task.actions().get(i);
            if (ScheduledTask.RESTART.equals(action.kind())) {
                onWorker(() -> startCountdown(run, action.warnMinutes()));
                return null;
            }
            if (ScheduledTask.ANNOUNCE.equals(action.kind())) {
                Bukkit.broadcast(Component.text(action.text()));
                continue;
            }
            LastRun refused = dispatch(run, task, action.text(), i + 1);
            if (refused != null) {
                return refused;
            }
        }
        return new LastRun(run.at, LastRun.SUCCEEDED, null, null);
    }

    /** Every check of the contract, before the first action. */
    private Problem problem(ScheduledTask task) {
        Problem problem = switchedOff(task);
        if (problem == null && task.restarts() && !power.restartSupported()) {
            return new Problem("power_unsupported", null);
        }
        if (problem == null && task.onlyWhenEmpty() && !Bukkit.getOnlinePlayers().isEmpty()) {
            return new Problem("players_online", null);
        }
        return problem;
    }

    private void startCountdown(Run run, int minutes) {
        run.deadline = nanos.getAsLong() + TimeUnit.MINUTES.toNanos(minutes);
        run.counting = true;
        if (minutes > 0) {
            run.told = TimeUnit.MINUTES.toSeconds(minutes);
            tell(RESTART_IN, Arg.duration("time", Duration.ofMinutes(minutes)));
        }
        countDown(run);
    }

    /** Dispatches as a panel command, with every check of {@code command.execute}; null when it was accepted. */
    private LastRun dispatch(Run run, ScheduledTask task, String command, int number) {
        LastRun[] refused = new LastRun[1];
        commands.execute(command, "schedule:" + task.name(), Runnable::run,
                new CommandExecutionManager.CommandResultSink() {
                    @Override
                    public void blocked(String matched, String message) {
                        refused[0] = ScheduledTasks.failed(run, "command_blocked", "Action " + number + ": " + message);
                    }

                    @Override
                    public void completed(List<String> lines, boolean truncated, long executionMs) {
                        // The output is not kept: success only means that the command was dispatched.
                    }

                    @Override
                    public void failed(String message) {
                        boolean secret = !CommandExecutionManager.loggedCommandLine(command,
                                CommandExecutionManager.canonicalCommandLine(command)).equals(command);
                        refused[0] = ScheduledTasks.failed(run, "error", "Action " + number
                                + (secret ? " failed." : ": " + message));
                    }
                });
        return refused[0];
    }

    /** The switches and the blocklist, for the actions the task has; also asked before an enabled task is saved. */
    private Problem switchedOff(ScheduledTask task) {
        if (task.runsCommands() && !Capability.COMMANDS.isEnabled()) {
            return new Problem("commands_disabled", Capability.COMMANDS.getConfigPath());
        }
        for (Action action : task.actions()) {
            String blocked = ScheduledTask.COMMAND.equals(action.kind()) ? commands.blockedCommand(action.text()) : null;
            if (blocked != null) {
                return new Problem("command_blocked", blocked);
            }
        }
        return task.restarts() && !Capability.POWER_ACTIONS.isEnabled()
                ? new Problem("power_disabled", Capability.POWER_ACTIONS.getConfigPath()) : null;
    }

    /** The last check, after the result was stored. On the server thread nothing can disable the tasks in between. */
    private void restart(Run run) {
        ScheduledTask task = find(state, run.id);
        String reason = null;
        if (stopped(run) || task == null || !task.restarts()) {
            reason = "cancelled";
        } else if (!Capability.POWER_ACTIONS.isEnabled()) {
            reason = "power_disabled";
        } else if (!power.restartSupported()) {
            reason = "power_unsupported";
        }
        if (reason == null) {
            run.restarting = true;
            audit(run, new LastRun(run.at, LastRun.SUCCEEDED, null, null));
            LOGGER.info("The scheduled task '" + task.name() + "' restarts the server.");
            try {
                power.restartNow();
                return;
            } catch (RuntimeException | LinkageError failure) {
                LOGGER.log(Level.WARNING, "The server could not be restarted.", failure);
                run.restarting = false;
                reason = "error";
            }
        }
        LastRun result = failed(run, reason, null);
        onWorker(() -> finish(run, result));
    }
}
