package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudLimits;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Buffers console log lines and releases them as protocol 2 {@code log.lines} frames, within the
 * contract's per-line, per-frame and rate limits.
 *
 * <p><b>Redaction.</b> This class never redacts. Its only producer must be the redacting builders
 * of this phase ({@code UltiPanelLogTransmitter#offerToAgent}, the error-report collector's
 * serialisation and the player-event builders): they hand over text in which a sensitive command's
 * arguments are already replaced by {@code ***} (D-20). Two producers with two redaction paths
 * would let one of them miss, so the batcher takes already-redacted text and states that contract
 * here instead of repeating the work.</p>
 *
 * <p><b>Limits.</b> Every limit comes from {@link CloudChannel#limits()} on each flush, because a
 * reconnect negotiates a fresh welcome. {@link #offer} has no channel, so it applies the limits of
 * the last flush or welcome, falling back to the contract defaults before negotiation.
 * Nothing about a local drop is ever reported to the gateway:
 * the contract has no such message (S-56), so the gateway tells the browser about gaps itself. Only
 * a local FINE line summarises what was dropped, at most once a minute.</p>
 *
 * <p><b>Threading.</b> {@link #offer} may be called from any thread, {@link #flush} from the
 * connection's scheduler and from the caller that saw {@link #offer} report a full batch, and
 * {@link #reset} from the session's close path; every method is safe to call concurrently and
 * nothing blocks on I/O beyond the channel's own send.</p>
 *
 * <p>Package-private: wired by the session plan (22-22), not part of the public API.</p>
 */
final class AgentLogBatcher {

    /** Appended to a message that had to be cut, so a reader knows the line is incomplete. */
    static final String TRUNCATION_SUFFIX = "…[truncated]";

    /** The protocol level names. */
    private static final String LEVEL_ERROR = "ERROR";
    private static final String LEVEL_WARN = "WARN";
    private static final String LEVEL_INFO = "INFO";
    private static final String LEVEL_DEBUG = "DEBUG";

    /** Runs the network call and the socket's state machine; never re-enters this batcher. */
    private static final Logger LOGGER = Logger.getLogger(AgentLogBatcher.class.getName());

    /**
     * The contract's upper bound for {@code limits.log.lineMaxBytes} (256..8192, see {@code CloudLimits}).
     * A buffered message is kept to at most one code point more than this: every UTF-16 unit is at least
     * one UTF-8 byte, so a longer message can never fit any negotiated line limit and the flush cuts it to
     * the same text either way, while the buffer no longer holds an arbitrarily long string (#753).
     */
    static final int MAX_LINE_MAX_BYTES = 8192;

    /** Local diagnostics only: how often the drop summary may be written. */
    private static final long DROP_REPORT_INTERVAL_MS = 60_000L;

    /**
     * UTF-8 bytes the channel's envelope adds around {@code payload.lines}: {@code v}, a 26-character
     * id, the type, a 16-digit timestamp and the {@code {"lines":[]}} wrapper. The real id is 26
     * characters and a real timestamp 13 digits, so this is an upper bound.
     */
    private static final int FRAME_OVERHEAD_BYTES = frameOverheadBytes();
    private static final int EMPTY_LINE_BYTES = utf8Bytes(lineObject(1, "", "").toString()) - 1;
    private static final int SUFFIX_BYTES = utf8Bytes(TRUNCATION_SUFFIX);

    private final LongSupplier clock;
    private final ArrayDeque<Line> buffered = new ArrayDeque<>();
    private final ArrayDeque<Line> replay = new ArrayDeque<>();
    // A reset can also happen while a flush reads the channel's limits outside the lock.
    private volatile long generation;
    // Detached during a send. A reset invalidates its identity, including any eventual retry.
    private List<Line> sending;
    private CloudLimits limits = CloudLimits.defaults();
    // Live admission stays independent so a replay flush cannot silence the next warning.
    private double liveTokens = limits.logBurst();
    // The gateway sees frames at send time, after any tokens spent on admission may have refilled.
    private double sendTokens = limits.logBurst();
    private long lastRefillAt = Long.MIN_VALUE;
    private long dropped;
    private long dropsSinceReport;
    private long lastDropReportAt = -1L;

    /** A buffered line, kept unformatted so limits are applied when the flush reads them. */
    private static final class Line {
        private final long timestamp;
        private final Level level;
        private String message;
        private Supplier<String> stack;

        private Line(long timestamp, Level level, String message, Supplier<String> stack) {
            this.timestamp = timestamp;
            this.level = level;
            this.message = message;
            this.stack = stack;
        }

        // Only the flushing thread owns a detached line. Reuse its redacted text on retry.
        private String render() {
            if (stack != null) {
                message = bounded(message + "\n" + stack.get());
                stack = null;
            }
            return message;
        }
    }

    /**
     * Creates a batcher.
     *
     * @param clock the clock whose milliseconds drive the rate bucket; the same unit as the
     *              {@code ts} values passed to {@link #offer}, so a test can fake it
     */
    AgentLogBatcher(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Offers one console line. Never throws.
     *
     * <p>A line over the token bucket's limit is dropped and counted; so is the oldest buffered
     * line when the buffer would exceed one burst (a closed channel that keeps receiving lines must
     * not grow the heap).</p>
     *
     * <p><b>The full-batch signal.</b> The contract asks for a flush every second <em>and</em>
     * whenever a batch is full, so the caller must flush as soon as this method reports one:
     * a gateway that admits more than {@code log.batchMaxLines} lines a second would otherwise
     * fill the burst-sized buffer within one tick and lose lines the token bucket had accepted.
     * The signal describes the buffer, not this line, so it also stays {@code true} for a line the
     * token bucket dropped while a full batch was already waiting.</p>
     *
     * @param ts              the line's timestamp in milliseconds
     * @param level           the JUL level; {@code null} counts as {@link Level#INFO}
     * @param redactedMessage the text with sensitive command arguments already replaced by
     *                        {@code ***}; {@code null} counts as an empty message
     * @return {@code true} while at least {@code log.batchMaxLines} lines are buffered, so the
     *         caller can flush now instead of waiting for the next tick; a flush that sends (or
     *         drops) them clears it
     */
    boolean offer(long ts, Level level, String redactedMessage) {
        return admit() ? enqueue(ts, level, redactedMessage, null) : full();
    }

    synchronized boolean admit() {
        refill(clock.getAsLong());
        if (liveTokens < 1.0) {
            countDrop();
            return false;
        }
        liveTokens -= 1.0;
        return true;
    }

    synchronized boolean full() {
        return buffered.size() >= limits.logBatchMaxLines();
    }

    boolean enqueue(long ts, Level level, String message, Supplier<String> redactedStack) {
        String text = bounded(message == null ? "" : message);
        var line = new Line(ts, level == null ? Level.INFO : level, text,
                text.length() > MAX_LINE_MAX_BYTES ? null : redactedStack);
        synchronized (this) {
            buffered.addLast(line);
            trimToCapacity();
            return full();
        }
    }

    /**
     * Keep the oldest startup lines until a flush has spare tokens after live traffic.
     * Concurrent arrivals during handoff can exceed the original capture bound.
     */
    boolean offerReplay(long ts, Level level, String redactedMessage) {
        var line = new Line(ts, level, bounded(redactedMessage), null);
        synchronized (this) {
            if (replay.size() >= EarlyLogCapture.MAX_RECORDS) {
                countDrop();
                return false;
            }
            replay.addLast(line);
            return replay.size() == limits.logBatchMaxLines();
        }
    }

    /**
     * Sends the buffered lines as one {@code log.lines} frame, if the channel can take it.
     *
     * <p>Limits are read from {@code channel.limits()} on every flush, because a reconnect's new
     * welcome may negotiate different ones. Nothing is sent while the channel is closed; the lines
     * stay buffered for the next open channel, and a frame the socket refuses is put back for the
     * next attempt.</p>
     *
     * @param channel the connection to send on; {@code null} is ignored
     * @return whether a successful send left another full batch with enough tokens to send now
     */
    boolean flush(CloudChannel channel) {
        if (channel == null) {
            return false;
        }
        long session = generation;
        long now = clock.getAsLong();
        CloudLimits negotiated = channel.limits();
        boolean open = channel.isOpen();
        List<Line> batch;
        int liveCount;
        synchronized (this) {
            if (session != generation || sending != null) {
                return false;
            }
            refill(now);
            applyLimits(negotiated);
            negotiated = limits;
            int size = open ? Math.min(limits.logBatchMaxLines(), availableLines()) : 0;
            size = Math.min(size, buffered.size() + replay.size());
            liveCount = Math.min(size, buffered.size());
            batch = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                batch.add((i < liveCount ? buffered : replay).removeFirst());
            }
            sending = batch;
        }
        int sent = 0;
        boolean more;
        try {
            if (!batch.isEmpty()) {
                JsonArray lines = buildFrameLines(batch, negotiated);
                JsonObject payload = new JsonObject();
                payload.add("lines", lines);
                if (channel.send("log.lines", payload)) {
                    sent = lines.size();
                }
            }
        } finally {
            more = finish(batch, liveCount, sent);
        }
        reportDrops(now);
        return more;
    }

    // Only the original detached batch can restore unsent lines after a reset, even if the contents match.
    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private synchronized boolean finish(List<Line> batch, int liveCount, int sent) {
        if (sending != batch) {
            return false;
        }
        sending = null;
        sendTokens -= sent;
        // Restore a refused frame or its unsent suffix ahead of concurrent arrivals.
        for (int i = batch.size() - 1; i >= sent; i--) {
            (i < liveCount ? buffered : replay).addFirst(batch.get(i));
        }
        trimToCapacity();
        while (replay.size() > EarlyLogCapture.MAX_RECORDS) {
            replay.removeLast();
            countDrop();
        }
        int size = limits.logBatchMaxLines();
        return sent > 0 && availableLines() >= size && buffered.size() + replay.size() >= size;
    }

    private void applyLimits(CloudLimits next) {
        if (next != null) {
            limits = next;
            liveTokens = Math.min(liveTokens, limits.logBurst());
            sendTokens = Math.min(sendTokens, limits.logBurst());
        }
    }

    /**
     * Reserve the excess over one second of traffic for live lines and variations in transit time.
     * Spending the full burst on replay can overrun the gateway when later frames arrive sooner.
     * Live and replayed lines still draw from the same send bucket.
     */
    private int availableLines() {
        int tokens = (int) sendTokens;
        int reserve = Math.max(0, limits.logBurst() - limits.logRatePerSec());
        return Math.min(tokens, Math.max(buffered.size(), tokens - reserve));
    }

    private static JsonArray buildFrameLines(List<Line> batch, CloudLimits limits) {
        JsonArray lines = new JsonArray();
        // CloudLimits guarantees that a single line (<=8192 bytes) fits a frame (>=65536).
        int remaining = limits.maxFrameBytes() - FRAME_OVERHEAD_BYTES;
        for (Line line : batch) {
            String level = levelName(line.level);
            var text = truncate(line.timestamp, level, line.render(), limits.logLineMaxBytes());
            if (text.bytes() > remaining) {
                break;
            }
            lines.add(lineObject(line.timestamp, level, text.message()));
            remaining -= text.bytes() + 1; // comma before the next line
        }
        return lines;
    }

    /**
     * Forgets every buffered line, refills the rate bucket and zeroes the local drop counters.
     * Called when the session closes: the next session starts clean.
     */
    void reset() {
        reset(null);
    }

    void reset(CloudLimits negotiated) {
        long now = clock.getAsLong();
        synchronized (this) {
            generation++;
            sending = null;
            buffered.clear();
            replay.clear();
            if (negotiated != null) {
                limits = negotiated;
            }
            liveTokens = limits.logBurst();
            sendTokens = limits.logBurst();
            lastRefillAt = now;
            dropped = 0;
            dropsSinceReport = 0;
            lastDropReportAt = -1L;
        }
    }

    /**
     * Reports how many lines were dropped locally, by the rate bucket or by the bounded buffer.
     * Nothing of this reaches the gateway.
     *
     * @return the count since the last {@link #reset()}
     */
    long droppedByRateLimit() {
        synchronized (this) {
            return dropped;
        }
    }

    /**
     * Adds the tokens earned since the last call, capped at the burst the current limits allow.
     *
     * @param now the current clock value in milliseconds
     */
    private void refill(long now) {
        if (lastRefillAt == Long.MIN_VALUE) {
            lastRefillAt = now;
            return;
        }
        if (now <= lastRefillAt) {
            return;
        }
        long elapsed = now - lastRefillAt;
        lastRefillAt = now;
        double earned = (elapsed * (double) limits.logRatePerSec()) / 1000.0;
        liveTokens = Math.min(limits.logBurst(), liveTokens + earned);
        sendTokens = Math.min(limits.logBurst(), sendTokens + earned);
    }

    /** Drops the oldest buffered lines until the buffer fits one burst. */
    private void trimToCapacity() {
        int capacity = limits.logBurst();
        while (buffered.size() > capacity) {
            buffered.removeFirst();
            countDrop();
        }
    }

    private void countDrop() {
        dropped++;
        dropsSinceReport++;
    }

    /**
     * Writes the local drop summary, at most once per interval and only when something was dropped
     * since the last one. Called from {@link #flush}, the once-a-second tick, so a burst is
     * summarised by its total rather than by its first line. The count is the cumulative number
     * dropped since the last {@link #reset()}, the same figure {@link #droppedByRateLimit()}
     * reports. FINE on the batcher's own logger: it is a diagnostic for the operator and must not
     * depend on the connection it describes.
     *
     * @param now the current clock value in milliseconds
     */
    private void reportDrops(long now) {
        long total;
        CloudLimits current;
        synchronized (this) {
            if (dropsSinceReport == 0 || (lastDropReportAt >= 0 && now - lastDropReportAt < DROP_REPORT_INTERVAL_MS)) {
                return;
            }
            dropsSinceReport = 0;
            lastDropReportAt = now;
            total = dropped;
            current = limits;
        }
        LOGGER.fine(String.format(Locale.ROOT,
                "UltiCloud: dropped %d log line(s) locally: log rate limit %d/s with a burst of %d.",
                total, current.logRatePerSec(), current.logBurst()));
    }

    /**
     * Maps a JUL level onto the contract's four names by thresholds, so custom levels map the same
     * way the built-in ones do: {@code >= 1000} ERROR ({@link Level#SEVERE}), {@code >= 900} WARN
     * ({@link Level#WARNING}), {@code >= 700} INFO ({@link Level#INFO} and {@link Level#CONFIG}),
     * anything lower DEBUG ({@link Level#FINE} and below).
     *
     * @param level the JUL level, never {@code null}
     * @return the contract level name
     */
    static String levelName(Level level) {
        int value = level.intValue();
        if (value >= 1000) {
            return LEVEL_ERROR;
        }
        if (value >= 900) {
            return LEVEL_WARN;
        }
        if (value >= 700) {
            return LEVEL_INFO;
        }
        return LEVEL_DEBUG;
    }

    /** @return a JUL level that {@link #levelName} maps back to {@code name} */
    static Level levelOf(String name) {
        return switch (name) {
            case LEVEL_ERROR -> Level.SEVERE;
            case LEVEL_WARN -> Level.WARNING;
            case LEVEL_DEBUG -> Level.FINE;
            default -> Level.INFO;
        };
    }

    record SizedLine(String message, int bytes) { }

    /** Track both the exact size and the last boundary with room for the suffix in one pass. */
    static SizedLine truncate(long ts, String level, String message, int limit) {
        int bytes = EMPTY_LINE_BYTES + Long.toString(AgentEventEncoders.seenAt(ts)).length() + level.length();
        int cut = 0;
        int cutBytes = bytes;
        for (int i = 0; i < message.length();) {
            int cp = message.codePointAt(i);
            i += Character.charCount(cp);
            bytes += escapedBytes(cp);
            if (bytes > limit) {
                return new SizedLine(message.substring(0, cut) + TRUNCATION_SUFFIX, cutBytes + SUFFIX_BYTES);
            }
            if (bytes + SUFFIX_BYTES <= limit) {
                cut = i;
                cutBytes = bytes;
            }
        }
        return new SizedLine(message, bytes);
    }

    // Gson without HTML escaping. The JDK UTF-8 encoder replaces an unpaired surrogate with '?'.
    private static int escapedBytes(int cp) {
        return switch (cp) {
            case '"', '\\', '\b', '\t', '\n', '\f', '\r' -> 2;
            case 0x2028, 0x2029 -> 6;
            default -> {
                if (cp < 0x20) yield 6;
                if (cp < 0x80 || (cp >= 0xd800 && cp <= 0xdfff)) yield 1;
                if (cp < 0x800) yield 2;
                yield cp < 0x10000 ? 3 : 4;
            }
        };
    }

    /** @return the UTF-16 length of every buffered message added together; tests read it */
    synchronized long bufferedMessageChars() {
        long total = 0L;
        for (Line line : buffered) {
            total += line.message.length();
        }
        return total;
    }

    /**
     * Keeps a buffered message to at most {@value #MAX_LINE_MAX_BYTES} + 1 code points. The kept prefix is
     * still longer than any negotiated line limit, so {@link #truncate} cuts it at the flush and appends
     * {@link #TRUNCATION_SUFFIX} exactly as it would for the whole message.
     */
    static String bounded(String message) {
        int keep = MAX_LINE_MAX_BYTES + 1;
        if (message.length() <= keep
                || (message.length() <= keep * 2 && message.codePointCount(0, message.length()) <= keep)) {
            return message;
        }
        return prefix(message, keep);
    }

    /**
     * Returns the first {@code codePoints} characters of {@code text}, counted in code points so a
     * surrogate pair is either fully in or fully out.
     *
     * @param text       the text
     * @param codePoints how many code points to keep
     * @return the prefix
     */
    private static String prefix(String text, int codePoints) {
        if (codePoints <= 0) {
            return "";
        }
        return text.substring(0, text.offsetByCodePoints(0, codePoints));
    }

    /**
     * Builds one {@code log.lines} line object: exactly {@code ts}, {@code level} and
     * {@code message}, which is all the schema allows.
     *
     * @param ts      the line's timestamp
     * @param level   the contract level name
     * @param message the redacted text
     * @return the line object
     */
    private static JsonObject lineObject(long ts, String level, String message) {
        JsonObject object = new JsonObject();
        object.addProperty("ts", AgentEventEncoders.seenAt(ts));
        object.addProperty("level", level);
        object.addProperty("message", message);
        return object;
    }

    /**
     * Measures the envelope the channel adds around the payload, so a frame is never built larger
     * than {@code maxFrameBytes} before the channel sees it.
     *
     * @return the upper-bound UTF-8 size of the frame without its lines
     */
    private static int frameOverheadBytes() {
        JsonObject skeleton = new JsonObject();
        skeleton.addProperty("v", 2);
        // The contract's id is a 26-character ULID; digits keep this a valid-length placeholder.
        skeleton.addProperty("id", "00000000000000000000000000");
        skeleton.addProperty("type", "log.lines");
        // The widest timestamp the schema admits, so the measured size is an upper bound.
        skeleton.addProperty("ts", 8640000000000000L);
        JsonObject payload = new JsonObject();
        payload.add("lines", new JsonArray());
        skeleton.add("payload", payload);
        return utf8Bytes(skeleton.toString());
    }

    private static int utf8Bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
