package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.utils.PayloadReader;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.logging.Level;

/**
 * Answers {@code history.request} with one page of the {@link LocalHistory}. Requests are checked on the agent thread
 * and answered one at a time on the history thread; more than {@value #MAX_WAITING} waiting requests are refused with
 * {@code rate_limited}. The caller has already checked that the kind's capability is accepted and switched on.
 */
final class HistoryRequests implements CloudRequestHandler {

    static final int MAX_WAITING = 8;

    private static final String RESULT = "history.request.result";
    private static final String LOGS = "logs";
    private static final String METRICS = "metrics";
    private static final String PLAYER_EVENTS = "player_events";
    private static final String[] LEVELS = {"DEBUG", "INFO", "WARN", "ERROR", LocalHistory.LEVEL_COMMAND};
    private static final int MAX_ITEMS = 500;
    private static final int MAX_POINTS = 5040;
    private static final long MAX_SEQ = 9_007_199_254_740_991L;
    private static final long MAX_TIME = 8_640_000_000_000_000L;
    /** More than the envelope and the fields around the entries can take. */
    private static final int FRAME_RESERVE_BYTES = 1024;

    private final LocalHistory history;
    private final Predicate<CloudChannel> performanceAccepted;
    private final AtomicInteger waiting = new AtomicInteger();

    /**
     * @param history             the history the pages come from
     * @param performanceAccepted whether the gateway behind a channel accepted {@code performance}; asked for every
     *                            page
     */
    HistoryRequests(LocalHistory history, Predicate<CloudChannel> performanceAccepted) {
        this.history = history;
        this.performanceAccepted = performanceAccepted;
    }

    /**
     * One checked request. The bounds are exclusive; {@code backwards} takes the newest entries of the range instead
     * of the oldest.
     */
    private record Query(String kind, long above, long below, boolean backwards, Set<String> levels, int limit) {

        static Query read(CloudRequest request) {
            PayloadReader payload = new PayloadReader(request.id(), request.payload());
            String kind = requestedKind(request);
            if (METRICS.equals(kind)) {
                payload.keys(new String[]{"kind", "from", "to", "limit"});
                return new Query(kind, payload.integer("from", 0, MAX_TIME) - 1, payload.integer("to", 0, MAX_TIME) + 1,
                        false, Set.of(), (int) payload.integer("limit", 1, MAX_POINTS));
            }
            if (LOGS.equals(kind)) {
                payload.keys(new String[]{"kind", "limit"}, "after", "before", "levels");
            } else {
                payload.keys(new String[]{"kind", "limit"}, "after", "before");
            }
            boolean after = payload.optional("after") != null;
            boolean before = payload.optional("before") != null;
            return new Query(kind, after ? payload.integer("after", 0, MAX_SEQ) : -1L,
                    before ? payload.integer("before", 0, MAX_SEQ) : Long.MAX_VALUE, before && !after,
                    levels(request.id(), payload), (int) payload.integer("limit", 1, MAX_ITEMS));
        }

        private static Set<String> levels(String id, PayloadReader payload) {
            Set<String> levels = new HashSet<>();
            if (payload.optional("levels") != null) {
                for (JsonElement level : payload.array("levels", 1, LEVELS.length)) {
                    levels.add(member(id, level, LEVELS));
                }
            }
            return levels;
        }

        private boolean matches(HistoryJournal.Entry entry) {
            return entry.key() > above && entry.key() < below && (levels.isEmpty() || levels.contains(entry.tag()));
        }
    }

    /** Checks one element of an array of names. */
    static String member(String requestId, JsonElement element, String... allowed) {
        JsonObject single = new JsonObject();
        single.add("value", element);
        return new PayloadReader(requestId, single).keys(new String[]{"value"}).enumValue("value", allowed);
    }

    private static String requestedKind(CloudRequest request) {
        return new PayloadReader(request.id(), request.payload()).enumValue("kind", LOGS, METRICS, PLAYER_EVENTS);
    }

    /** @return the capability the requested kind needs besides {@code on-demand} */
    static String capability(CloudRequest request) {
        return switch (requestedKind(request)) {
            case LOGS -> "logs";
            case METRICS -> "telemetry";
            default -> "events:players";
        };
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        Query query = Query.read(request);
        if (waiting.incrementAndGet() > MAX_WAITING) {
            waiting.decrementAndGet();
            channel.replyError(request.id(), RESULT, "rate_limited", "Too many history requests are waiting.", null);
            return;
        }
        history.run(() -> {
            waiting.decrementAndGet();
            answer(request.id(), query, channel);
        });
    }

    private void answer(String id, Query query, CloudChannel channel) {
        try {
            UnaryOperator<String> form = METRICS.equals(query.kind()) && !performanceAccepted.test(channel)
                    ? HistoryRequests::withoutPerformance : UnaryOperator.identity();
            channel.replyOk(id, RESULT, page(query, channel.limits().maxFrameBytes() - FRAME_RESERVE_BYTES, form));
        } catch (RuntimeException failure) {
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: a history request failed ("
                    + failure.getClass().getName() + ").");
            channel.replyError(id, RESULT, "internal_error", "The history could not be read.", null);
        }
    }

    /** A gateway that did not accept the field refuses the whole page when one point has it. */
    private static String withoutPerformance(String point) {
        JsonObject known = JsonParser.parseString(point).getAsJsonObject();
        return known.remove(LocalHistory.PERFORMANCE) == null ? point : known.toString();
    }

    private JsonObject page(Query query, int maxBytes, UnaryOperator<String> form) {
        HistoryJournal.Contents stored = switch (query.kind()) {
            case LOGS -> history.lineContents();
            case METRICS -> history.pointContents();
            default -> history.eventContents();
        };
        List<HistoryJournal.Entry> matching = stored.entries().stream().filter(query::matches).toList();
        List<String> taken = take(query.backwards() ? matching.reversed() : matching, query.limit(), maxBytes,
                form);
        if (query.backwards()) {
            Collections.reverse(taken);
        }
        JsonArray items = new JsonArray();
        taken.forEach(item -> items.add(JsonParser.parseString(item)));

        JsonObject data = new JsonObject();
        data.addProperty("kind", query.kind());
        if (METRICS.equals(query.kind())) {
            data.add("points", items);
        } else {
            data.add(LOGS.equals(query.kind()) ? "lines" : "events", items);
            if (LOGS.equals(query.kind())) {
                data.add("counts", counts(stored.entries()));
            }
            data.addProperty("earliestSeq", stored.entries().isEmpty() ? 0L : stored.entries().getFirst().key());
            data.addProperty("latestSeq", stored.newest());
        }
        data.addProperty("hasMore", taken.size() < matching.size());
        return data;
    }

    /** Takes entries from the cursor on until the page or the frame is full; always at least one. */
    private static List<String> take(List<HistoryJournal.Entry> entries, int limit, int maxBytes,
                                     UnaryOperator<String> form) {
        List<String> taken = new ArrayList<>();
        int left = maxBytes;
        for (HistoryJournal.Entry entry : entries) {
            String json = form.apply(entry.json());
            left -= json.getBytes(StandardCharsets.UTF_8).length + 1;
            if (taken.size() == limit || (left < 0 && !taken.isEmpty())) {
                break;
            }
            taken.add(json);
        }
        return taken;
    }

    private static JsonObject counts(List<HistoryJournal.Entry> lines) {
        JsonObject counts = new JsonObject();
        for (String level : LEVELS) {
            counts.addProperty(level, lines.stream().filter(line -> level.equals(line.tag())).count());
        }
        return counts;
    }
}
