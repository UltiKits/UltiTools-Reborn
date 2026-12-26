package com.ultikits.ultitools.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Everyone who ever played on this server, by UUID: answers {@code players.search} and {@code players.get}.
 * <p>
 * <b>Index.</b> The first request starts it, so a server whose panel never asks pays nothing. The server thread only
 * registers the join and quit listener and notes who is online; {@link #INDEX_THREAD} then reads each player file
 * once. Joins and quits keep the entries current, and an entry they wrote is never replaced by an older file. Until
 * the last file is read, answers carry {@code indexing: true} and no total.
 * <p>
 * <b>Pages.</b> A first page that does not hold every match stores the order of all matching ids; the cursor names
 * that stored order and a position in it. People who join, quit or are renamed between two pages therefore neither
 * repeat nor push anyone else off a page; each page shows their current values, and someone new appears after a
 * reload. The {@value #MAX_LISTINGS} most recently used orders are kept; a cursor to another one, one from before a
 * restart and one sent with another query, filter or sort is {@code invalid_cursor}.
 * <p>
 * <b>Threads.</b> Requests are answered one at a time on {@link #ANSWER_THREAD}. Operators and bans are read from the
 * server's concurrent lists per request. Only the statistics and ping of an online player are read on the server
 * thread. Package-private framework plumbing; not for module use.
 */
final class PlayerDirectory implements CloudRequestHandler, Listener {

    static final String SEARCH = "players.search";
    static final String GET = "players.get";
    static final String INDEX_THREAD = "UltiTools-PlayerIndex";
    static final String ANSWER_THREAD = "UltiTools-PlayerDirectory";
    static final int MAX_LISTINGS = 16;

    private static final int MAX_WAITING = 64;
    private static final int MAX_PAGE = 50;
    private static final long MAX_COUNT = Integer.MAX_VALUE;
    private static final long MAX_PLAY_SECONDS = 10_000_000_000L;
    private static final long MAX_PING = 1_000_000L;
    private static final String LAST_SEEN = "last_seen";
    private static final Pattern CURSOR = Pattern.compile("([0-9a-f-]{36})\\.([0-9]{1,9})");
    private static final Comparator<Known> BY_NAME = Comparator.comparing(Known::name,
            Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)).thenComparing(Known::uuid);
    private static final Comparator<Known> BY_LAST_SEEN = Comparator.comparing(Known::online).reversed()
            .thenComparing(Known::lastSeen, Comparator.nullsLast(Comparator.reverseOrder())).thenComparing(BY_NAME);

    private enum State { INDEXING, COMPLETE, FAILED }

    /** One player, narrowed to what the contract carries; {@code lastSeen} is {@code null} while online. */
    private record Known(UUID uuid, String name, Long firstSeen, Long lastSeen, boolean online) { }

    /** The question a stored order answers. */
    private record Query(String text, String filter, String sort) { }

    /** One stored order; {@code complete} is false when it was made while the index was being built. */
    private record Listing(Query query, List<UUID> ids, boolean complete) { }

    /** Where a page starts in a stored order; {@code id} is {@code null} while the order is not stored yet. */
    private record Page(String id, int from, Listing listing) { }

    /** What only the server thread can read about an online player. */
    private record Live(PlayerFiles.Statistics statistics, Long ping) { }

    private final PlayerFiles files;
    private final Executor mainThread;
    private final Consumer<Listener> listeners;
    private final BooleanSupplier monitoring;
    private final ThreadPoolExecutor answers;
    private final Map<UUID, Known> players = new ConcurrentHashMap<>();
    /** Least recently used first. Only used on the answer thread. */
    private final Map<String, Listing> listings = new LinkedHashMap<>(MAX_LISTINGS, 0.75f, true);
    private volatile State state = State.INDEXING;
    private volatile boolean closed;
    /** Completes once the listener is registered and the online players are noted. Guarded by {@code this}. */
    private CompletableFuture<Void> started;

    /**
     * @param files      reads the player files
     * @param mainThread runs work on the server thread
     * @param listeners  registers a listener with the server
     * @param monitoring whether the operator's {@code monitoring} switch is on now
     */
    PlayerDirectory(PlayerFiles files, Executor mainThread, Consumer<Listener> listeners, BooleanSupplier monitoring) {
        this.files = files;
        this.mainThread = mainThread;
        this.listeners = listeners;
        this.monitoring = monitoring;
        this.answers = new ThreadPoolExecutor(1, 1, 30L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(MAX_WAITING),
                task -> daemon(task, ANSWER_THREAD));
        this.answers.allowCoreThreadTimeOut(true);
    }

    /** Stops the listener and the index and drops the waiting requests; never waits. */
    void shutdown() {
        closed = true;
        answers.shutdown();
        answers.getQueue().clear();
        HandlerList.unregisterAll(this);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        joined(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        players.put(event.getPlayer().getUniqueId(), known(event.getPlayer(), System.currentTimeMillis(), false));
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        PayloadReader payload = new PayloadReader(request.id(), request.payload());
        Runnable answer;
        if (GET.equals(request.type())) {
            payload.keys(new String[]{"uuid"});
            UUID uuid = UUID.fromString(payload.string("uuid", 36, 36, ContractPrimitives.MC_UUID));
            answer = () -> get(uuid, request, channel);
        } else {
            payload.keys(new String[]{"query", "filter", "sort", "cursor", "limit"});
            String text = payload.required("query").isJsonNull() ? "" : payload.string("query", 0, 32, null);
            Query query = new Query(text.toLowerCase(Locale.ROOT),
                    payload.enumValue("filter", "all", "online", "op", "banned"),
                    payload.enumValue("sort", LAST_SEEN, "name"));
            String cursor = payload.required("cursor").isJsonNull() ? null : payload.string("cursor", 1, 128, null);
            int limit = (int) payload.integer("limit", 1, MAX_PAGE);
            answer = () -> search(query, cursor, limit, request, channel);
        }
        if (!monitoring.getAsBoolean()) {
            JsonObject details = new JsonObject();
            details.addProperty("setting", Capability.MONITORING.getConfigPath());
            channel.replyError(request.id(), result(request), "disabled_by_config",
                    Capability.MONITORING.refusalMessage(), details);
            return;
        }
        start().whenComplete((ignored, failure) -> submit(request, channel, failure == null ? answer
                : () -> failed(request, channel, failure)));
    }

    /** Queues one answer; a request whose connection has closed meanwhile is dropped. */
    private void submit(CloudRequest request, CloudChannel channel, Runnable answer) {
        try {
            answers.execute(() -> {
                if (!channel.isOpen()) {
                    return;
                }
                try {
                    answer.run();
                } catch (Throwable failure) { // NOPMD - the panel gets an answer whatever goes wrong
                    failed(request, channel, failure);
                }
            });
        } catch (RejectedExecutionException refused) {
            if (!closed) {
                channel.replyError(request.id(), "error", "rate_limited",
                        "Too many player requests are waiting on this server; try again shortly.", null);
            }
        }
    }

    private static void failed(CloudRequest request, CloudChannel channel, Throwable failure) {
        PanelConnectionLog.log(Level.WARNING, "UltiCloud: a player directory request failed ("
                + failure.getClass().getName() + ").");
        channel.replyError(request.id(), result(request), "internal_error", "The player directory could not be read.",
                null);
    }

    // ------------------------------------------------------------------ index

    private synchronized CompletableFuture<Void> start() {
        if (started == null || started.isCompletedExceptionally()) {
            CompletableFuture<Void> starting = new CompletableFuture<>();
            mainThread.execute(() -> {
                if (closed) {
                    return;
                }
                try {
                    HandlerList.unregisterAll(this);
                    listeners.accept(this);
                    Bukkit.getOnlinePlayers().forEach(this::joined);
                    startIndex();
                    starting.complete(null);
                } catch (Throwable failure) { // NOPMD - otherwise every later request would wait for ever
                    starting.completeExceptionally(failure);
                }
            });
            started = starting;
        }
        return started;
    }

    private void startIndex() {
        state = State.INDEXING;
        try {
            daemon(this::index, INDEX_THREAD).start();
        } catch (OutOfMemoryError noThread) {
            state = State.FAILED;
            throw noThread;
        }
    }

    private void index() {
        int unreadable = 0;
        try {
            for (UUID id : files.ids()) {
                if (closed) {
                    return;
                }
                if (!players.containsKey(id) && !load(id)) {
                    unreadable++;
                }
            }
            state = State.COMPLETE;
        } catch (Throwable failure) { // NOPMD - otherwise the index would stay unfinished until a restart
            state = State.FAILED;
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: the player files could not be read ("
                    + failure.getClass().getName() + "); the next request tries again.");
        }
        if (unreadable > 0) {
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: " + unreadable + " player file(s) could not be read; "
                    + "these players are listed without a name and dates.");
        }
    }

    /** Adds one player from their file, unless a join or quit was faster. @return whether the file was readable */
    private boolean load(UUID id) {
        PlayerFiles.Saved saved = null;
        try {
            saved = files.read(id);
        } catch (IOException | RuntimeException damaged) {
            // Still listed: the player did play here.
        }
        players.putIfAbsent(id, saved == null ? new Known(id, null, null, null, false)
                : new Known(id, ServerBan.playerName(saved.name()), time(saved.firstSeen()), time(saved.lastSeen()),
                false));
        return saved != null;
    }

    private void joined(Player player) {
        players.put(player.getUniqueId(), known(player, null, true));
    }

    private static Known known(Player player, Long lastSeen, boolean online) {
        long first = player.getFirstPlayed();
        return new Known(player.getUniqueId(), ServerBan.playerName(player.getName()),
                first > 0 ? ServerBan.time(first) : null, lastSeen, online);
    }

    private static Long time(Long value) {
        return value == null ? null : ServerBan.time(value);
    }

    // ------------------------------------------------------------------ players.search

    private void search(Query query, String cursor, int limit, CloudRequest request, CloudChannel channel) {
        State now = state;
        if (now == State.FAILED) {
            startIndex();
            channel.replyError(request.id(), result(request), "internal_error",
                    "The player files could not be listed.", null);
            return;
        }
        Set<UUID> operators = Bukkit.getOperators().stream().map(OfflinePlayer::getUniqueId)
                .collect(Collectors.toSet());
        Set<UUID> banned = ServerBan.active(System.currentTimeMillis()).keySet();
        Page page = cursor == null
                ? new Page(null, 0, new Listing(query, matching(query, operators, banned), now == State.COMPLETE))
                : resume(query, cursor);
        if (page == null) {
            channel.replyError(request.id(), result(request), "invalid_cursor",
                    "This page is no longer available; start again from the first one.", null);
            return;
        }
        channel.replyOk(request.id(), result(request), listed(page, limit, operators, banned));
    }

    /** @return the rows of one page; the order is stored when another page follows */
    private JsonObject listed(Page page, int limit, Set<UUID> operators, Set<UUID> banned) {
        Listing listing = page.listing();
        int to = Math.min(page.from() + limit, listing.ids().size());
        JsonArray rows = new JsonArray();
        for (UUID uuid : listing.ids().subList(page.from(), to)) {
            rows.add(row(players.get(uuid), operators.contains(uuid), banned.contains(uuid)));
        }
        String next = null;
        if (to < listing.ids().size()) {
            next = (page.id() == null ? store(listing) : page.id()) + "." + to;
        }
        JsonObject data = new JsonObject();
        data.add("players", rows);
        data.addProperty("nextCursor", next);
        data.addProperty("total", listing.complete() ? Integer.valueOf(listing.ids().size()) : null);
        data.addProperty("indexing", !listing.complete());
        return data;
    }

    /** @return the page a cursor names, or {@code null} when its order is gone or answers another question */
    private Page resume(Query query, String cursor) {
        Matcher parts = CURSOR.matcher(cursor);
        Listing listing = parts.matches() ? listings.get(parts.group(1)) : null;
        if (listing == null || !listing.query().equals(query)) {
            return null;
        }
        int from = Integer.parseInt(parts.group(2));
        return from < listing.ids().size() ? new Page(parts.group(1), from, listing) : null;
    }

    private List<UUID> matching(Query query, Set<UUID> operators, Set<UUID> banned) {
        List<Known> found = new ArrayList<>();
        for (Known player : players.values()) {
            boolean included = switch (query.filter()) {
                case "online" -> player.online();
                case "op" -> operators.contains(player.uuid());
                case "banned" -> banned.contains(player.uuid());
                default -> true;
            };
            if (included && (query.text().isEmpty() || (player.name() != null
                    && player.name().toLowerCase(Locale.ROOT).contains(query.text())))) {
                found.add(player);
            }
        }
        found.sort(LAST_SEEN.equals(query.sort()) ? BY_LAST_SEEN : BY_NAME);
        return found.stream().map(Known::uuid).toList();
    }

    private String store(Listing listing) {
        if (listings.size() >= MAX_LISTINGS) {
            listings.remove(listings.keySet().iterator().next());
        }
        String id = UUID.randomUUID().toString();
        listings.put(id, listing);
        return id;
    }

    private static JsonObject row(Known player, boolean operator, boolean banned) {
        JsonObject row = new JsonObject();
        row.addProperty("uuid", player.uuid().toString());
        row.addProperty("name", player.name());
        row.addProperty("online", player.online());
        row.addProperty("firstSeenAt", player.firstSeen());
        row.addProperty("lastSeenAt", player.online() ? Long.valueOf(System.currentTimeMillis()) : player.lastSeen());
        row.addProperty("op", operator);
        row.addProperty("banned", banned);
        return row;
    }

    // ------------------------------------------------------------------ players.get

    private void get(UUID uuid, CloudRequest request, CloudChannel channel) {
        if (!players.containsKey(uuid) && files.exists(uuid)) {
            load(uuid);
        }
        Known player = players.get(uuid);
        if (player == null) {
            channel.replyError(request.id(), result(request), "player_not_found",
                    "This player has never joined this server.", null);
        } else if (player.online()) {
            mainThread.execute(() -> {
                try {
                    Live live = live(Bukkit.getPlayer(uuid));
                    submit(request, channel, () -> details(uuid, live, request, channel));
                } catch (RuntimeException failure) {
                    failed(request, channel, failure);
                }
            });
        } else {
            details(uuid, null, request, channel);
        }
    }

    private static Live live(Player player) {
        if (player == null) {
            return null;
        }
        // LEAVE_GAME counts finished visits; the current one is added.
        return new Live(new PlayerFiles.Statistics(player.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20L,
                (long) player.getStatistic(Statistic.DEATHS), (long) player.getStatistic(Statistic.PLAYER_KILLS),
                (long) player.getStatistic(Statistic.MOB_KILLS), player.getStatistic(Statistic.LEAVE_GAME) + 1L),
                (long) player.getPing());
    }

    private void details(UUID uuid, Live live, CloudRequest request, CloudChannel channel) {
        ServerBan ban = ServerBan.active(System.currentTimeMillis()).get(uuid);
        boolean operator = Bukkit.getOperators().stream().anyMatch(player -> uuid.equals(player.getUniqueId()));
        Known player = players.get(uuid);
        JsonObject data = row(player, operator, ban != null);
        PlayerFiles.Statistics statistics = live == null ? files.statistics(uuid) : live.statistics();
        data.addProperty("playSeconds", bounded(statistics.playSeconds(), MAX_PLAY_SECONDS));
        data.addProperty("deaths", bounded(statistics.deaths(), MAX_COUNT));
        data.addProperty("playerKills", bounded(statistics.playerKills(), MAX_COUNT));
        data.addProperty("mobKills", bounded(statistics.mobKills(), MAX_COUNT));
        data.addProperty("sessions", bounded(statistics.sessions(), MAX_COUNT));
        data.addProperty("pingMs", live == null || !player.online() ? null : bounded(live.ping(), MAX_PING));
        data.add("ban", ban == null ? null : ban.toJson());
        channel.replyOk(request.id(), result(request), data);
    }

    private static Long bounded(Long value, long max) {
        return value == null ? null : Long.valueOf(Math.clamp(value, 0L, max));
    }

    private static String result(CloudRequest request) {
        return request.type() + ".result";
    }

    private static Thread daemon(Runnable task, String name) {
        Thread thread = new Thread(task, name);
        thread.setDaemon(true);
        return thread;
    }
}
