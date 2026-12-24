package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.websocket.CloudChannel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * How long the server ran and how many players were on it, per UTC hour. The hours are kept in {@link LocalHistory},
 * the running one included, and an ended hour is uploaded once: a random delay after it ended, or after the next
 * welcome, on a connection that accepted {@code on-demand}. An hour counts as uploaded when the gateway acknowledged
 * its frame; hours without an acknowledgement are sent again, all in one frame, with the next hour or welcome.
 *
 * <p><b>Threads.</b> Every method runs on the history thread.</p>
 */
final class HourlyStats {

    static final long HOUR_MS = TimeUnit.HOURS.toMillis(1);
    static final long MIN_DELAY_MS = 60_000L;
    static final long MAX_DELAY_MS = 600_000L;

    private static final long SAVE_PERIOD_NANOS = TimeUnit.MINUTES.toNanos(1);
    static final int MAX_PLAYERS = 100_000;

    private final LocalHistory history;
    private final LongSupplier clock;
    private final LongSupplier nanos;
    private final LongSupplier delayMs;

    /** The running hour, or {@code null} before the first reading; its server is {@link #server}. */
    private Hour running;
    private String server;
    private long lastReading;
    private long savedAt;

    /** The newest hour that ended in this run, while its delay lasts; otherwise -1. */
    private long delayedHour = -1L;
    private long delayedUntil;
    /** Whether hours without an acknowledgement should be sent on the current connection. */
    private boolean due;
    /** The hours of each frame sent on the current connection and not acknowledged yet, by envelope id. */
    private final Map<String, List<HistoryJournal.Entry>> awaitingAck = new HashMap<>();

    private static final class Hour {
        private final long start;
        private long onlineMs;
        private int peak;
        private long playerMs;

        private Hour(long start) {
            this.start = start;
        }
    }

    /**
     * @param history where the hours are kept
     * @param clock   milliseconds since the epoch
     * @param nanos   a clock that never goes back
     * @param delayMs the delay after an hour, between {@value #MIN_DELAY_MS} and {@value #MAX_DELAY_MS}
     */
    HourlyStats(LocalHistory history, LongSupplier clock, LongSupplier nanos, LongSupplier delayMs) {
        this.history = history;
        this.clock = clock;
        this.nanos = nanos;
        this.delayMs = delayMs;
    }

    /**
     * Counts the time since the previous reading. The time comes from the clock that never goes back; the hour it
     * belongs to comes from the wall clock.
     *
     * @param players the players online now
     */
    void reading(int players) {
        String linked = history.server();
        if (linked == null || !history.recording()) {
            return;
        }
        long now = clock.getAsLong();
        long start = Math.floorDiv(now, HOUR_MS) * HOUR_MS;
        long reading = nanos.getAsLong();
        if (running == null || !linked.equals(server)) {
            server = linked;
            running = stored(start);
            lastReading = reading;
            savedAt = reading;
        }
        long elapsed = TimeUnit.NANOSECONDS.toMillis(reading - lastReading);
        lastReading += TimeUnit.MILLISECONDS.toNanos(elapsed);
        if (running.start != start) {
            long inNewHour = Math.min(elapsed, now - start);
            count(elapsed - inNewHour, players);
            save();
            if (start > running.start) {
                delayedHour = running.start;
                delayedUntil = reading + TimeUnit.MILLISECONDS.toNanos(delayMs.getAsLong());
            }
            running = stored(start);
            elapsed = inNewHour;
        }
        count(elapsed, players);
        running.peak = Math.max(running.peak, Math.min(players, MAX_PLAYERS));
        if (reading - savedAt >= SAVE_PERIOD_NANOS) {
            save();
        }
    }

    /** Stops counting until the next reading: the server was unlinked or monitoring was switched off. */
    void pause() {
        save();
        running = null;
    }

    private void count(long elapsedMs, int players) {
        long counted = Math.min(elapsedMs, HOUR_MS - running.onlineMs);
        running.onlineMs += counted;
        running.playerMs += counted * Math.min(players, MAX_PLAYERS);
    }

    /** @return the stored hour to go on counting, or a new one */
    private Hour stored(long start) {
        Hour hour = new Hour(start);
        for (HistoryJournal.Entry entry : history.hours()) {
            if (entry.key() == start) {
                JsonObject json = JsonParser.parseString(entry.json()).getAsJsonObject();
                hour.onlineMs = json.get("onlineMs").getAsLong();
                hour.peak = json.get("playerPeak").getAsInt();
                hour.playerMs = json.get("playerMs").getAsLong();
            }
        }
        return hour;
    }

    /** Hands the running hour to the history, which writes it with its next flush. */
    void save() {
        if (running != null && history.recording() && server.equals(history.server())) {
            history.hour(hourJson(running.start, running.onlineMs, running.peak, running.playerMs), false);
            savedAt = nanos.getAsLong();
        }
    }

    private static JsonObject hourJson(long start, long onlineMs, int peak, long playerMs) {
        JsonObject json = new JsonObject();
        json.addProperty("hourStart", start);
        json.addProperty("onlineMs", onlineMs);
        json.addProperty("playerPeak", peak);
        json.addProperty("playerMs", playerMs);
        return json;
    }

    /** A connection that accepted {@code on-demand} was established. */
    void connected() {
        awaitingAck.clear();
        due = true;
    }

    /**
     * Sends the ended hours that were not acknowledged, when they are due.
     *
     * @param channel the current connection
     */
    void send(CloudChannel channel) {
        if (delayedHour >= 0L && nanos.getAsLong() - delayedUntil >= 0L) {
            delayedHour = -1L;
            due = true;
        }
        if (!due || !history.recording()) {
            return;
        }
        long now = clock.getAsLong();
        JsonArray hours = new JsonArray();
        List<HistoryJournal.Entry> ended = history.hours().stream().filter(entry -> !LocalHistory.HOUR_SENT.equals(entry.tag())
                && entry.key() + HOUR_MS <= now && entry.key() != delayedHour
                && (running == null || entry.key() != running.start)).toList();
        for (HistoryJournal.Entry entry : ended) {
            JsonObject json = JsonParser.parseString(entry.json()).getAsJsonObject();
            JsonObject hour = new JsonObject();
            hour.addProperty("hourStart", entry.key());
            hour.addProperty("onlineSeconds", TimeUnit.MILLISECONDS.toSeconds(json.get("onlineMs").getAsLong()));
            hour.addProperty("playerPeak", json.get("playerPeak").getAsInt());
            hour.addProperty("playerSeconds", TimeUnit.MILLISECONDS.toSeconds(json.get("playerMs").getAsLong()));
            hours.add(hour);
        }
        if (hours.isEmpty()) {
            due = false;
            return;
        }
        JsonObject payload = new JsonObject();
        payload.add("hours", hours);
        String id = channel.sendTracked("stats.hourly", payload);
        if (id != null) {
            due = false;
            awaitingAck.put(id, ended);
        }
    }

    /**
     * The gateway stored these frames. An hour that was counted further since then is sent again.
     *
     * @param ids envelope ids; those of other frames are ignored
     */
    void acknowledged(List<String> ids) {
        for (String id : ids) {
            List<HistoryJournal.Entry> sent = awaitingAck.remove(id);
            if (sent != null) {
                List<HistoryJournal.Entry> kept = history.hours();
                sent.stream().filter(kept::contains).forEach(entry -> history.hour(
                        JsonParser.parseString(entry.json()).getAsJsonObject(), true));
            }
        }
    }
}
