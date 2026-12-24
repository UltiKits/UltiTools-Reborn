package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.utils.PayloadReader;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudLimits;
import com.ultikits.ultitools.websocket.CloudRequest;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/**
 * What one connection that accepted {@code on-demand} uploads: nothing until {@code watch.set} asks for it, then only
 * the named kinds, until the watch is stopped, runs out or the connection ends.
 *
 * <p><b>Rates.</b> {@code live} sends status every ten seconds, changed snapshots at most every ten seconds, lines
 * every second or when a batch is full, and player events at once. {@code minute} combines a minute: one status,
 * the changed snapshots, the newest {@value #MINUTE_LINES} lines and every player event.</p>
 *
 * <p><b>Lines and player events</b> are read from the {@link LocalHistory} after the last one sent, so nothing is
 * buffered here. Lines that were not sent, because of the upload limit or the minute rate, are named in
 * {@code skipped} of the next frame; the panel can read them from the history.</p>
 *
 * <p><b>Threads.</b> {@link #watch} and {@link #run} run on the agent thread. The other methods only read.</p>
 */
final class OnDemandFeed {

    static final int MINUTE_LINES = 100;

    private static final long MINUTE_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final String STATUS = "status";
    private static final String LOGS = "logs";
    private static final String PLAYER_EVENTS = "player_events";
    private static final String RATE_MINUTE = "minute";
    private static final int MIN_TTL_SECONDS = 60;
    private static final int MAX_TTL_SECONDS = 600;
    /** More than the envelope and {@code skipped} can take. */
    private static final int FRAME_RESERVE_BYTES = 512;

    private final CloudChannel channel;
    private final AgentOutboundFeeds.TimedSender timed;
    private final LocalHistory history;
    private final BooleanSupplier logsEnabled;
    private final AgentTelemetry telemetry;
    private final LongSupplier nanos;

    /** The last {@code start}, or {@code null} after a {@code stop}. Written on the agent thread. */
    private volatile Watch watch;
    /**
     * The newest line sent or left to the history; negative when the watch started before the history was read.
     * Written on the agent thread.
     */
    private volatile long lineCursor;
    /** Before this moment the upload limit has no room for a full batch. Written on the agent thread. */
    private volatile long fullBatchAt;
    /** Set with each combined minute; the main thread then sends the changed snapshots. */
    private volatile boolean snapshotsDue;

    // Agent thread only.
    private long eventCursor;
    private long nextMinuteAt;
    private double tokens;
    private long refilledAt;

    /**
     * @param channel   the connection
     * @param timed     sends a frame with the time of its event on that connection
     * @param history   where lines and player events come from
     * @param logsEnabled the log capability switch
     * @param telemetry sends status and snapshots, or {@code null} without a server monitor
     * @param nanos     a clock that never goes back
     */
    OnDemandFeed(CloudChannel channel, AgentOutboundFeeds.TimedSender timed, LocalHistory history,
                 BooleanSupplier logsEnabled, AgentTelemetry telemetry, LongSupplier nanos) {
        this.channel = channel;
        this.timed = timed;
        this.history = history;
        this.logsEnabled = logsEnabled;
        this.telemetry = telemetry;
        this.nanos = nanos;
        this.tokens = channel.limits().logBurst();
        this.refilledAt = nanos.getAsLong();
        this.fullBatchAt = refilledAt;
    }

    /** One {@code start}: the kinds it named, its rate, and when it ends. */
    private record Watch(Set<String> data, boolean minute, long expiresAt) {

        static Watch read(String requestId, PayloadReader payload, long now) {
            payload.keys(new String[]{"action", "data", "rate", "ttlSeconds", "snapshots"});
            Set<String> data = new HashSet<>();
            for (JsonElement kind : payload.array("data", 1, 3)) {
                data.add(HistoryRequests.member(requestId, kind, STATUS, LOGS, PLAYER_EVENTS));
            }
            boolean minute = RATE_MINUTE.equals(payload.enumValue("rate", "live", RATE_MINUTE));
            return new Watch(data, minute, now + TimeUnit.SECONDS.toNanos(
                    payload.integer("ttlSeconds", MIN_TTL_SECONDS, MAX_TTL_SECONDS)));
        }
    }

    /** Applies one {@code watch.set}: a start replaces the whole previous watch. */
    void watch(CloudRequest request) {
        PayloadReader payload = new PayloadReader(request.id(), request.payload());
        if ("stop".equals(payload.enumValue("action", "start", "stop"))) {
            payload.keys(new String[]{"action"});
            watch = null;
            return;
        }
        long now = nanos.getAsLong();
        Watch next = Watch.read(request.id(), payload, now);
        boolean snapshots = payload.bool("snapshots");
        Watch before = current();
        startKinds(before, next);
        boolean wasMinute = before != null && before.minute();
        if (next.minute() && !wasMinute) {
            nextMinuteAt = now + MINUTE_NANOS;
        }
        watch = next;
        if (telemetry != null && (snapshots || starts(before, next, STATUS))) {
            telemetry.onWelcome(channel);
        }
        if (wasMinute && !next.minute()) {
            run(true);
        }
    }

    /** A kind that was not being sent starts with what is numbered from now on; the history has the rest. */
    private void startKinds(Watch before, Watch next) {
        if (starts(before, next, LOGS)) {
            lineCursor = history.lastLineSeq();
        }
        if (starts(before, next, PLAYER_EVENTS)) {
            eventCursor = history.lastEventSeq();
        }
    }

    private static boolean starts(Watch before, Watch next, String kind) {
        return sends(next, kind) && !sends(before, kind);
    }

    private static boolean sends(Watch watch, String kind) {
        return watch != null && watch.data().contains(kind);
    }

    private Watch current() {
        Watch last = watch;
        return last != null && nanos.getAsLong() - last.expiresAt() < 0 ? last : null;
    }

    /** @return whether the server state is being watched, so it must be sampled */
    boolean watchesStatus() {
        return sends(current(), STATUS);
    }

    /** @return whether joins and leaves are being watched */
    boolean watchesPlayerEvents() {
        return sends(current(), PLAYER_EVENTS);
    }

    /** @return whether line {@code seq} completes a batch that may leave now */
    boolean completesBatch(long seq) {
        Watch now = current();
        return sends(now, LOGS) && !now.minute() && lineCursor >= 0 && seq - lineCursor >= channel.limits().logBatchMaxLines()
                && nanos.getAsLong() - fullBatchAt >= 0;
    }

    /**
     * Sends what is due.
     *
     * @param periodic whether this is the once-a-second run, not a full batch or a player event
     */
    void run(boolean periodic) {
        Watch now = current();
        if (now == null || (now.minute() && !(periodic && minuteIsOver()))) {
            return;
        }
        if (periodic && sends(now, STATUS)) {
            sendStatus(now);
        }
        if (sends(now, PLAYER_EVENTS)) {
            sendEvents();
        }
        if (sends(now, LOGS) && logsEnabled.getAsBoolean() && (periodic || completesBatch(history.lastLineSeq()))) {
            sendLines(now.minute() ? MINUTE_LINES : channel.limits().logBurst());
        }
    }

    /** @return whether the minute being combined has ended; if so, the next one starts */
    private boolean minuteIsOver() {
        long time = nanos.getAsLong();
        if (time - nextMinuteAt < 0) {
            return false;
        }
        nextMinuteAt += MINUTE_NANOS;
        if (time - nextMinuteAt >= 0) {
            nextMinuteAt = time + MINUTE_NANOS;
        }
        return true;
    }

    private void sendStatus(Watch now) {
        if (telemetry == null) {
            return;
        }
        if (now.minute()) {
            telemetry.sendStatusNow(channel);
            snapshotsDue = true;
        } else {
            telemetry.tickStatus(channel);
        }
    }

    /** The main thread's part: the snapshots read Bukkit state. */
    void runOnMainThread() {
        Watch now = current();
        if (telemetry == null || !sends(now, STATUS)) {
            return;
        }
        if (!now.minute()) {
            telemetry.tick(channel);
        } else if (snapshotsDue) {
            snapshotsDue = false;
            telemetry.tickSnapshots(channel);
        }
    }

    private void sendEvents() {
        if (eventCursor < 0) {
            eventCursor = history.loadedEventSeq();
        }
        if (eventCursor < 0) {
            return;
        }
        for (HistoryJournal.Entry event : history.eventsAfter(eventCursor)) {
            JsonObject payload = JsonParser.parseString(event.json()).getAsJsonObject();
            payload.remove("ts");
            payload.remove("event");
            if (!timed.send("player." + event.tag(), payload, event.time())) {
                return;
            }
            eventCursor = event.key();
        }
    }

    private void sendLines(int newest) {
        if (lineCursor < 0) {
            lineCursor = history.loadedLineSeq();
        }
        if (lineCursor < 0) {
            return;
        }
        CloudLimits limits = channel.limits();
        refill(limits);
        List<HistoryJournal.Entry> pending = history.newestLinesAfter(lineCursor, newest);
        while (!pending.isEmpty()) {
            int count = Math.min(pending.size(), Math.min(limits.logBatchMaxLines(), (int) tokens));
            if (count == 0) {
                break;
            }
            JsonArray lines = frameLines(pending.subList(0, count), limits);
            JsonObject payload = new JsonObject();
            payload.add("lines", lines);
            long missing = pending.getFirst().key() - lineCursor - 1;
            if (missing > 0) {
                JsonObject skipped = new JsonObject();
                skipped.addProperty("fromSeq", lineCursor + 1);
                skipped.addProperty("toSeq", lineCursor + missing);
                skipped.addProperty("count", missing);
                payload.add("skipped", skipped);
            }
            if (!channel.send("log.lines", payload)) {
                break;
            }
            tokens -= lines.size();
            lineCursor = pending.get(lines.size() - 1).key();
            pending = pending.subList(lines.size(), pending.size());
        }
        double missingTokens = Math.max(0.0, limits.logBatchMaxLines() - tokens);
        fullBatchAt = refilledAt + (long) (missingTokens / limits.logRatePerSec() * TimeUnit.SECONDS.toNanos(1));
    }

    private static JsonArray frameLines(List<HistoryJournal.Entry> entries, CloudLimits limits) {
        JsonArray lines = new JsonArray();
        int left = limits.maxFrameBytes() - FRAME_RESERVE_BYTES;
        for (HistoryJournal.Entry entry : entries) {
            String json = LocalHistory.fitLine(entry, limits.logLineMaxBytes());
            left -= json.getBytes(StandardCharsets.UTF_8).length + 1;
            if (left < 0 && !lines.isEmpty()) {
                break;
            }
            lines.add(JsonParser.parseString(json));
        }
        return lines;
    }

    private void refill(CloudLimits limits) {
        long now = nanos.getAsLong();
        double earned = (now - refilledAt) / (double) TimeUnit.SECONDS.toNanos(1) * limits.logRatePerSec();
        tokens = Math.min(limits.logBurst(), tokens + earned);
        refilledAt = now;
    }
}
