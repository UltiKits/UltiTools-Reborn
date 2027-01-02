package com.ultikits.ultitools.manager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * The recent history of a linked server, kept on the server itself: the last {@value #MAX_LINES} console lines, and
 * seven days of per-minute readings, of player joins and leaves and of the hourly totals of {@link HourlyStats}. It
 * survives a restart.
 *
 * <p><b>What it holds.</b> Console lines arrive only from {@link UltiPanelLogTransmitter}, already redacted: the
 * arguments of registered sensitive commands are {@code ***} here too. The server's own log files are never read.
 * The files are created for their owner only, in the framework's state directory, which the panel's file manager
 * refuses. {@code /ulticloud logout} and a link to another server delete them. When UltiCloud rejects the credential,
 * they stay for a new link to the same server. An unlinked server records nothing.</p>
 *
 * <p><b>Numbers.</b> Console lines and player events each have their own numbers. The first number of a run is the
 * last one saved plus one, or the start time in milliseconds times 1000 when that is larger, so numbers rise across
 * restarts and when the clock goes back.</p>
 *
 * <p><b>Threads.</b> One daemon thread, {@code UltiTools-CloudHistory}, does all disk work and renders stack traces.
 * It starts with the first {@link #open}. Every other method only touches memory, except {@link #shutdown()}, which
 * waits a bounded time for the last write.</p>
 */
final class LocalHistory {

    static final int MAX_LINES = 5_000;
    static final int MAX_PLAYER_EVENTS = 20_000;
    static final long KEEP_MS = TimeUnit.DAYS.toMillis(7);
    static final long MINUTE_MS = 60_000L;
    /** The level of a line that records a panel command. */
    static final String LEVEL_COMMAND = "CMD";
    static final String EVENT_JOIN = "join";
    static final String EVENT_LEAVE = "leave";
    /** The tag of an hour the gateway has acknowledged; other hours are tagged {@code open}. */
    static final String HOUR_SENT = "sent";
    /** The load of a stored minute; a minute stored before 7.11 has none. */
    static final String PERFORMANCE = "performance";

    private static final Set<String> LEVELS = Set.of("DEBUG", "INFO", "WARN", "ERROR", LEVEL_COMMAND);
    private static final int MAX_POINTS = (int) (KEEP_MS / MINUTE_MS);
    private static final int MAX_HOURS = (int) (KEEP_MS / HourlyStats.HOUR_MS);
    private static final long FLUSH_PERIOD_MS = 1_000L;
    private static final long SHUTDOWN_WAIT_MS = 3_000L;

    private final long startSeq;
    private final HistoryJournal lines;
    private final HistoryJournal events;
    private final HistoryJournal points;
    private final HistoryJournal hours;

    /** Guarded by {@code this}. */
    private ScheduledThreadPoolExecutor worker;
    /** The linked server's id, or {@code null}. Written under {@code this}, or by the last task. */
    private volatile String server;
    /** The id whose entries are in memory; equal to {@link #server} while recording. Written by tasks only. */
    private volatile String loaded;

    /** @param clock milliseconds since the epoch */
    LocalHistory(LongSupplier clock) {
        startSeq = clock.getAsLong() * 1000L;
        lines = new HistoryJournal("logs.jsonl", MAX_LINES, Long.MAX_VALUE, clock, LocalHistory::readLine);
        events = new HistoryJournal("players.jsonl", MAX_PLAYER_EVENTS, KEEP_MS, clock, LocalHistory::readEvent);
        points = new HistoryJournal("metrics.jsonl", MAX_POINTS, KEEP_MS, clock, LocalHistory::readPoint);
        hours = new HistoryJournal("hourly.jsonl", MAX_HOURS, KEEP_MS, clock, LocalHistory::readHour);
    }

    /**
     * Starts recording for a linked server. The files are read on the history thread; work given to {@link #run}
     * afterwards finds them loaded. Does nothing when this server is already open. After {@link #stop} the same
     * server goes on with the entries in memory, and another server starts empty.
     *
     * @param directory where the files live, or {@code null} to keep the history in memory only
     * @param serverId  the linked server's id
     */
    synchronized void open(Path directory, String serverId) {
        if (serverId.equals(server)) {
            return;
        }
        if (server != null) {
            discard(directory);
        }
        startWorker();
        server = serverId;
        run(() -> {
            if (serverId.equals(loaded)) {
                return;
            }
            if (loaded != null) {
                delete(directory);
            }
            for (HistoryJournal journal : List.of(lines, events, points, hours)) {
                journal.load(directory, serverId, startSeq);
            }
            loaded = serverId;
        });
    }

    private void startWorker() {
        if (worker == null) {
            worker = new ScheduledThreadPoolExecutor(1, task -> {
                Thread thread = new Thread(task, "UltiTools-CloudHistory");
                thread.setDaemon(true);
                return thread;
            });
            worker.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
            worker.scheduleWithFixedDelay(guarded(this::flush), FLUSH_PERIOD_MS, FLUSH_PERIOD_MS,
                    TimeUnit.MILLISECONDS);
        }
    }

    /** Records nothing until the next {@link #open}. What was recorded stays in memory and is still written. */
    synchronized void stop() {
        server = null;
    }

    /**
     * Forgets everything and deletes the files, also those that an earlier run left for a server that is no longer
     * linked.
     *
     * @param directory where the files live, or {@code null} for the directory of the last {@link #open}
     */
    synchronized void discard(Path directory) {
        server = null;
        startWorker();
        run(() -> delete(directory));
    }

    private void delete(Path directory) {
        loaded = null;
        for (HistoryJournal journal : List.of(lines, events, points, hours)) {
            journal.delete(directory);
        }
    }

    /** @return whether a server is linked; its files may still be loading */
    boolean opened() {
        return server != null;
    }

    /** @return the linked server's id, or {@code null} */
    String server() {
        return server;
    }

    /** @return whether new entries are kept */
    boolean recording() {
        String current = server;
        return current != null && current.equals(loaded);
    }

    /** Runs {@code task} on the history thread after everything handed over before; dropped before the first open. */
    synchronized void run(Runnable task) {
        if (worker == null) {
            return;
        }
        try {
            worker.execute(guarded(task));
        } catch (RejectedExecutionException stopped) {
            PanelConnectionLog.log(Level.FINE, "UltiCloud: the local history has stopped.");
        }
    }

    /**
     * Stores one redacted console line.
     *
     * @param ts        when it was logged
     * @param level     its level; ignored when {@code commandId} is given
     * @param message   the redacted text
     * @param stack     renders the redacted stack trace, or {@code null}; called on the history thread
     * @param commandId the request id when the line records a panel command, otherwise {@code null}
     * @return the line's number, or 0 when nothing is recorded
     */
    long line(long ts, Level level, String message, Supplier<String> stack, String commandId) {
        if (!recording()) {
            return 0L;
        }
        String name = commandId == null ? AgentLogBatcher.levelName(level) : LEVEL_COMMAND;
        String text = AgentLogBatcher.bounded(message);
        long at = AgentEventEncoders.seenAt(ts);
        return lines.append(seq -> new HistoryJournal.Entry(seq, at, name, () -> lineJson(seq, at, name,
                stack == null ? text : AgentLogBatcher.bounded(text + "\n" + stack.get()), commandId,
                AgentLogBatcher.MAX_LINE_MAX_BYTES)));
    }

    /**
     * Stores one join or leave.
     *
     * @param event  {@link #EVENT_JOIN} or {@link #EVENT_LEAVE}
     * @param player the contract's {@code playerUuid} and {@code playerName}
     * @param ts     when it happened
     */
    void player(String event, JsonObject player, long ts) {
        if (opened()) {
            run(() -> events.append(seq -> eventEntry(seq, ts, event, player)));
        }
    }

    /**
     * Stores the reading of one minute and replaces an earlier reading of the same minute.
     *
     * @param point the contract's metrics point
     */
    void point(JsonObject point) {
        if (opened()) {
            run(() -> points.put(readPoint(point)));
        }
    }

    /**
     * Stores the totals of one hour and replaces its earlier totals. History thread only.
     *
     * @param totals {@code hourStart}, {@code onlineMs}, {@code playerPeak} and {@code playerMs}
     * @param sent   whether the gateway has acknowledged them
     */
    void hour(JsonObject totals, boolean sent) {
        totals.addProperty(HOUR_SENT, sent);
        hours.put(readHour(totals));
    }

    /** @return the stored hours, oldest first */
    List<HistoryJournal.Entry> hours() {
        return hours.entries();
    }

    /** @return the stored console lines, oldest first */
    List<HistoryJournal.Entry> lines() {
        return lines.entries();
    }

    /** @return the stored joins and leaves, oldest first */
    List<HistoryJournal.Entry> events() {
        return events.entries();
    }

    /** @return the stored minutes, oldest first */
    List<HistoryJournal.Entry> points() {
        return points.entries();
    }

    /** @return the stored console lines and the highest number given to one */
    HistoryJournal.Contents lineContents() {
        return lines.contents();
    }

    /** @return the stored joins and leaves and the highest number given to one */
    HistoryJournal.Contents eventContents() {
        return events.contents();
    }

    /** @return the stored minutes */
    HistoryJournal.Contents pointContents() {
        return points.contents();
    }

    /** @return the newest {@code max} lines numbered above {@code seq}, oldest first */
    List<HistoryJournal.Entry> newestLinesAfter(long seq, int max) {
        return lines.after(seq, max);
    }

    /** @return the joins and leaves numbered above {@code seq}, oldest first */
    List<HistoryJournal.Entry> eventsAfter(long seq) {
        return events.after(seq, MAX_PLAYER_EVENTS);
    }

    /** @return a number that every later console line exceeds, or -1 while the files are still being read */
    long lastLineSeq() {
        return lines.lastSeq();
    }

    /** @return a number that every later join or leave exceeds, or -1 while the files are still being read */
    long lastEventSeq() {
        return events.lastSeq();
    }

    /** @return the number every line since the files were read exceeds, or -1 while they are still being read */
    long loadedLineSeq() {
        return lines.loadedSeq();
    }

    /** @return as {@link #loadedLineSeq()}, for joins and leaves */
    long loadedEventSeq() {
        return events.loadedSeq();
    }

    /** @return the lowest number a line of this run can have */
    long startSeq() {
        return startSeq;
    }

    /** Writes what is not on disk yet. History thread only. */
    void flush() {
        flush(false);
    }

    private void flush(boolean last) {
        lines.flush(last);
        events.flush(last);
        points.flush(last);
        hours.flush(last);
    }

    /** Writes the rest and stops the history thread, waiting at most {@value #SHUTDOWN_WAIT_MS} ms. */
    void shutdown() {
        ScheduledThreadPoolExecutor stopping;
        synchronized (this) {
            stopping = worker;
            // Recording ends with the last write: work handed over before still has to be stored.
            run(() -> {
                flush(true);
                server = null;
            });
            if (stopping != null) {
                stopping.shutdown();
            }
        }
        try {
            if (stopping != null && !stopping.awaitTermination(SHUTDOWN_WAIT_MS, TimeUnit.MILLISECONDS)) {
                PanelConnectionLog.log(Level.WARNING,
                        "UltiCloud: the local history was not completely written before the server stopped.");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** A failure must not end the periodic flush. */
    @SuppressWarnings("PMD.AvoidCatchingThrowable") // A stack trace is rendered by code of other plugins.
    private static Runnable guarded(Runnable task) {
        return () -> {
            try {
                task.run();
            } catch (Throwable failure) {
                UltiPanelLogTransmitter.rethrowIfFatal(failure);
                PanelConnectionLog.log(Level.WARNING, "UltiCloud: the local history failed ("
                        + failure.getClass().getName() + ").");
            }
        };
    }

    /**
     * Builds the contract's numbered line and cuts the message so the whole object fits {@code maxBytes}.
     *
     * @return the line as JSON
     */
    static String lineJson(long seq, long ts, String level, String message, String commandId, int maxBytes) {
        JsonObject line = new JsonObject();
        line.addProperty("seq", seq);
        line.addProperty("ts", ts);
        line.addProperty("level", level);
        JsonObject extra = new JsonObject();
        extra.addProperty("seq", seq);
        if (commandId != null) {
            extra.addProperty("commandId", commandId);
        }
        int extraBytes = extra.toString().getBytes(StandardCharsets.UTF_8).length;
        line.addProperty("message", AgentLogBatcher.truncate(ts, level, message, maxBytes - extraBytes).message());
        if (commandId != null) {
            line.addProperty("commandId", commandId);
        }
        return line.toString();
    }

    /** @return the line's JSON, its message cut again when a connection allows fewer than {@code maxBytes} bytes */
    static String fitLine(HistoryJournal.Entry entry, int maxBytes) {
        String json = entry.json();
        if (json.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
            return json;
        }
        JsonObject line = JsonParser.parseString(json).getAsJsonObject();
        return lineJson(entry.key(), entry.time(), entry.tag(), text(line, "message"),
                line.has("commandId") ? text(line, "commandId") : null, maxBytes);
    }

    private static HistoryJournal.Entry readLine(JsonObject stored) {
        long seq = seq(stored);
        long ts = whole(stored, "ts");
        String level = text(stored, "level");
        String message = text(stored, "message");
        String commandId = stored.has("commandId") ? text(stored, "commandId") : null;
        if (!LEVELS.contains(level)) {
            throw new IllegalArgumentException("level");
        }
        String json = lineJson(seq, ts, level, message, commandId, AgentLogBatcher.MAX_LINE_MAX_BYTES);
        return new HistoryJournal.Entry(seq, ts, level, () -> json);
    }

    private static HistoryJournal.Entry readEvent(JsonObject stored) {
        return eventEntry(seq(stored), whole(stored, "ts"), text(stored, "event"), stored);
    }

    private static HistoryJournal.Entry eventEntry(long seq, long ts, String event, JsonObject player) {
        JsonObject ref = AgentEventEncoders.playerRef(text(player, "playerUuid"), text(player, "playerName"));
        if (ref == null || !(EVENT_JOIN.equals(event) || EVENT_LEAVE.equals(event))) {
            throw new IllegalArgumentException("player event");
        }
        JsonObject item = new JsonObject();
        item.addProperty("seq", seq);
        item.addProperty("ts", ts);
        item.addProperty("event", event);
        item.add("playerUuid", ref.get("playerUuid"));
        item.add("playerName", ref.get("playerName"));
        String json = item.toString();
        return new HistoryJournal.Entry(seq, ts, event, () -> json);
    }

    private static HistoryJournal.Entry readPoint(JsonObject stored) {
        long at = whole(stored, "at");
        if (at % MINUTE_MS != 0) {
            throw new IllegalArgumentException("at");
        }
        JsonObject point = new JsonObject();
        point.addProperty("at", at);
        point.addProperty("playerCount", whole(stored, "playerCount"));
        point.addProperty("tps", stored.get("tps").getAsDouble());
        point.addProperty("cpuPercent", stored.get("cpuPercent").getAsDouble());
        point.addProperty("memUsedMb", whole(stored, "memUsedMb"));
        if (stored.has(PERFORMANCE)) {
            point.add(PERFORMANCE, PerformanceSampler.restored(stored.getAsJsonObject(PERFORMANCE)));
        }
        String json = point.toString();
        return new HistoryJournal.Entry(at, at, "point", () -> json);
    }

    private static HistoryJournal.Entry readHour(JsonObject stored) {
        long start = whole(stored, "hourStart");
        long onlineMs = whole(stored, "onlineMs");
        if (start % HourlyStats.HOUR_MS != 0 || onlineMs > HourlyStats.HOUR_MS) {
            throw new IllegalArgumentException("hour");
        }
        JsonObject hour = new JsonObject();
        hour.addProperty("hourStart", start);
        hour.addProperty("onlineMs", onlineMs);
        hour.addProperty("playerPeak", Math.min(whole(stored, "playerPeak"), HourlyStats.MAX_PLAYERS));
        hour.addProperty("playerMs", Math.min(whole(stored, "playerMs"), onlineMs * HourlyStats.MAX_PLAYERS));
        boolean sent = stored.get(HOUR_SENT).getAsBoolean();
        hour.addProperty(HOUR_SENT, sent);
        String json = hour.toString();
        return new HistoryJournal.Entry(start, start, sent ? HOUR_SENT : "open", () -> json);
    }

    private static long seq(JsonObject stored) {
        long seq = whole(stored, "seq");
        if (seq == 0L) {
            throw new IllegalArgumentException("seq");
        }
        return seq;
    }

    private static long whole(JsonObject stored, String field) {
        long value = stored.get(field).getAsBigDecimal().longValueExact();
        if (value < 0L || value != AgentEventEncoders.seenAt(value)) {
            throw new IllegalArgumentException(field);
        }
        return value;
    }

    private static String text(JsonObject stored, String field) {
        JsonElement value = stored.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException(field);
        }
        return value.getAsString();
    }
}
