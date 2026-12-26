package com.ultikits.ultitools.manager;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.utils.ContractPrimitives;
import com.ultikits.ultitools.utils.PayloadReader;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import org.bukkit.Bukkit;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Encodes and paces the UltiCloud protocol v2 telemetry frames; internal, not for module use.
 *
 * <p>The class is passive: the session wiring (plan 22-22) calls {@link #onWelcome(CloudChannel)}
 * when a connection is accepted, {@link #tick(CloudChannel)} roughly once a second, and
 * {@link #onClose()} when the connection ends. All timing goes through the injected clock, so the
 * cadence is testable without a socket and without sleeping. {@code onWelcome} and {@code onClose}
 * may be called from any thread and hand their work to the injected main-thread executor;
 * {@code tick} runs on the main thread. The independent agent timer also calls
 * {@link #tickStatus(CloudChannel)} so a stalled main thread cannot suppress a due status.</p>
 *
 * <p>Cadence follows the frozen contract's SEMANTICS item 6: {@code status} every
 * {@value #STATUS_INTERVAL_MS} ms; {@code players.snapshot}, {@code plugins.snapshot} and
 * {@code worlds.snapshot} once after the welcome and afterwards only when their mapped payload
 * changed, at most once per {@value #SNAPSHOT_MIN_INTERVAL_MS} ms each. Change detection compares
 * what would be sent, so a change in a field the contract does not carry never triggers a frame.</p>
 *
 * <p>Every value is mapped into the contract's field set and bounds, and no field the contract
 * does not define is sent (no addresses). The authors, dependencies and unloaded files of
 * {@code plugins.snapshot} come from {@link PluginInventory}, and only for a gateway that accepted them. Bukkit state is read only through
 * {@link ServerMonitorManager}'s published sample, apart from Paper's pause flag for live TPS.</p>
 *
 * @since 6.3.1
 */
final class AgentTelemetry implements CloudRequestHandler {
    private static final Logger LOGGER = Logger.getLogger(AgentTelemetry.class.getName());

    /** Contract {@code timing.statusIntervalMs}; {@code status} is sent once per interval. */
    static final long STATUS_INTERVAL_MS = 10000L;

    /** Contract {@code timing.playersSnapshotMinIntervalMs}; also the coalescing window of the other snapshots. */
    static final long SNAPSHOT_MIN_INTERVAL_MS = 10000L;

    /** Status payload bound from the frozen {@code status} schema. */
    private static final int MAX_PLAYERS_COUNT = 100000;
    /** Status payload bound from the frozen {@code status} schema. */
    private static final long MAX_MEMORY_MB = 10000000L;
    /** Status payload bound from the frozen {@code status} schema. */
    private static final long MAX_UPTIME_SECONDS = 10000000000L;
    /** Status payload bound from the frozen {@code status} schema. */
    private static final int MAX_WORLD_COUNT = 1000;

    /** Snapshot array bounds from the frozen {@code players.snapshot} schema. */
    private static final int MAX_PLAYER_ENTRIES = 1000;
    /** Snapshot array bounds from the frozen {@code plugins.snapshot} schema. */
    private static final int MAX_PLUGIN_ENTRIES = 1000;
    /** Snapshot array bounds from the frozen {@code worlds.snapshot} schema. */
    private static final int MAX_WORLD_ENTRIES = 200;
    /** World payload bound from the frozen {@code worlds.snapshot} schema. */
    private static final int MAX_LOADED_CHUNKS = 10000000;

    private static final int MAX_SOFTWARE_CODE_POINTS = 128;
    private static final int MAX_VERSION_CODE_POINTS = 64;
    private static final int MAX_PLUGIN_NAME_CODE_POINTS = 128;
    private static final int MAX_DESCRIPTION_CODE_POINTS = 500;
    private static final int MAX_WORLD_NAME_CODE_POINTS = 128;
    private static final double MAX_HEALTH = 10000.0;
    private static final int MAX_WORLD_COORDINATE = 30000000;

    private static final String STATUS = "status";
    private static final String PLAYERS_SNAPSHOT = "players.snapshot";
    private static final String PLUGINS_SNAPSHOT = "plugins.snapshot";
    private static final String WORLDS_SNAPSHOT = "worlds.snapshot";

    /** The refresh targets {@code snapshot.request} may name, in schema order (SEMANTICS item 4). */
    static final String[] TARGETS = {"status", "plugins", "worlds"};

    private static final String SNAPSHOT_REQUEST_RESULT = "snapshot.request.result";

    private static final String[] ENVIRONMENTS = {"normal", "nether", "the_end"};
    private static final String[] DIFFICULTIES = {"peaceful", "easy", "normal", "hard"};
    private static final String[] GAME_MODES = {"survival", "creative", "adventure", "spectator"};

    /** The one field a version string must contain to satisfy the contract's Semver pattern. */
    private static final Pattern EMBEDDED_SEMVER =
            Pattern.compile("(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(-[0-9A-Za-z.-]+)?");

    /** Used when neither the plugin description nor {@code env.yml} carries a usable version. */
    private static final String UNKNOWN_VERSION = "0.0.0";
    /** Used when the server reports neither a name nor a version. */
    private static final String UNKNOWN_SOFTWARE = "Unknown";
    /** Used for a plugin whose manifest carries no version; the schema requires a non-empty string. */
    private static final String UNKNOWN_PLUGIN_VERSION = "unknown";

    private final ServerMonitorManager monitor;
    private final BooleanSupplier telemetryEnabled;
    private final LongSupplier clock;
    private final Executor mainThread;
    private final Consumer<List<String>> snapshotRead;
    private final Function<CloudChannel, JsonObject> performance;
    private volatile PluginInventory inventory;
    private volatile Predicate<CloudChannel> detailsAccepted = channel -> false;

    // Only status crosses threads. Publish the server metadata from the main-thread welcome.
    private CloudChannel statusChannel;
    private String serverName;
    private String frameworkVersion;
    private long lastStatusAt;
    private final Tracked playerTrack = new Tracked();
    private final Tracked pluginTrack = new Tracked();
    private final Tracked worldTrack = new Tracked();

    /**
     * Creates the encoder with the served-read audit callback used by the connection wiring.
     *
     * @param monitor supplies the sampled server state, TPS and CPU load
     * @param telemetryEnabled the telemetry capability switch
     * @param clock supplies epoch milliseconds for the cadence
     * @param mainThread runs Bukkit sampling and request replies
     * @param snapshotRead records one served request's targets, unless reads are no longer audited
     * @param performance the {@code performance} object for a {@code status} on this channel, or {@code null} to leave
     *                    it out; asked for every frame
     */
    AgentTelemetry(ServerMonitorManager monitor, BooleanSupplier telemetryEnabled, LongSupplier clock,
            Executor mainThread, Consumer<List<String>> snapshotRead,
            Function<CloudChannel, JsonObject> performance) {
        this.monitor = monitor;
        this.telemetryEnabled = telemetryEnabled;
        this.clock = clock;
        this.mainThread = mainThread;
        this.snapshotRead = Objects.requireNonNull(snapshotRead, "snapshotRead");
        this.performance = Objects.requireNonNull(performance, "performance");
    }

    /**
     * Adds the optional fields of {@code plugins.snapshot}.
     *
     * @param plugins  reads them
     * @param accepted whether the gateway behind a channel accepted {@code telemetry:plugin-details}; asked for every
     *                 snapshot
     * @return this
     */
    AgentTelemetry describing(PluginInventory plugins, Predicate<CloudChannel> accepted) {
        inventory = plugins;
        detailsAccepted = accepted;
        return this;
    }

    private boolean describes(CloudChannel channel) {
        return inventory != null && detailsAccepted.test(channel);
    }

    /**
     * Sends the four snapshots a fresh connection starts from: {@code status},
     * {@code players.snapshot}, {@code plugins.snapshot} and {@code worlds.snapshot}, in that
     * order; with plugin details {@code plugins.snapshot} follows once the plugin folder was read. Nothing is sent while the telemetry capability is off or the channel is closed.
     *
     * <p><b>Thread rule:</b> a welcome arrives on the WebSocket thread, but the sample and the
     * snapshot bookkeeping belong to the Bukkit main thread, so the work is handed to the injected
     * main-thread executor and every {@link Tracked} is only touched there. Callers may invoke
     * this from any thread; a welcome that ran on the socket thread would send the empty sample
     * (before the first main-thread sample) and race {@link #tick(CloudChannel)}.</p>
     *
     * @param channel the accepted connection
     */
    void onWelcome(CloudChannel channel) {
        mainThread.execute(() -> sendWelcome(channel));
    }

    private void sendWelcome(CloudChannel channel) {
        if (!enabled(channel)) {
            return;
        }
        monitor.sampleAndPublishState();
        long now = clock.getAsLong();
        synchronized (this) {
            statusChannel = channel;
            lastStatusAt = 0;
            sendStatus(channel, now);
        }
        sendForced(channel, PLAYERS_SNAPSHOT, this::playersPayload, playerTrack, now);
        if (describes(channel)) {
            inventory.refresh(() -> {
                if (enabled(channel)) {
                    sendForced(channel, PLUGINS_SNAPSHOT, () -> pluginsPayload(channel), pluginTrack,
                            clock.getAsLong());
                }
            });
        } else {
            sendForced(channel, PLUGINS_SNAPSHOT, () -> pluginsPayload(channel), pluginTrack, now);
        }
        sendForced(channel, WORLDS_SNAPSHOT, this::worldsPayload, worldTrack, now);
    }

    /**
     * Forgets what was last sent, so the next welcome sends every snapshot again. The next
     * connection may well be a different gateway with a different view.
     *
     * <p><b>Thread rule:</b> snapshot bookkeeping belongs to the Bukkit main thread, so the
     * clear is handed to the injected main-thread executor, exactly like {@link
     * #onWelcome(CloudChannel)}. Callers may invoke this from any thread (a close arrives on the
     * WebSocket thread); going through the same executor keeps the clear ordered after any
     * welcome still queued ahead of it.</p>
     */
    void onClose() {
        mainThread.execute(this::forgetSentState);
    }

    private void forgetSentState() {
        synchronized (this) {
            statusChannel = null;
            lastStatusAt = 0;
        }
        playerTrack.clear();
        pluginTrack.clear();
        worldTrack.clear();
    }

    /**
     * Advances the cadence; the session wiring calls this about once a second.
     *
     * <p><b>Thread rule: the Bukkit main thread only.</b> Unlike {@link #onWelcome(CloudChannel)}
     * and {@link #onClose()}, which defer their work here, this method mutates the bookkeeping
     * directly and therefore must already be on that thread.</p>
     *
     * @param channel the accepted connection
     */
    void tick(CloudChannel channel) {
        if (!enabled(channel)) {
            return;
        }
        tickStatus(channel);
        tickSnapshots(channel);
    }

    /** Sends {@code status} now; for a watch that combines a minute. */
    synchronized void sendStatusNow(CloudChannel channel) {
        if (enabled(channel)) {
            sendStatus(channel, clock.getAsLong());
        }
    }

    /** Sends the snapshots that changed, each at most once per interval. Main thread only. */
    void tickSnapshots(CloudChannel channel) {
        if (!enabled(channel)) {
            return;
        }
        long now = clock.getAsLong();
        sendChanged(channel, PLAYERS_SNAPSHOT, this::playersPayload, playerTrack, now);
        if (pluginsRead(channel)) {
            sendChanged(channel, PLUGINS_SNAPSHOT, () -> pluginsPayload(channel), pluginTrack, now);
        }
        sendChanged(channel, WORLDS_SNAPSHOT, this::worldsPayload, worldTrack, now);
    }

    /** @return whether the plugin list can be built now; the folder is read again when a plugin came or went */
    private boolean pluginsRead(CloudChannel channel) {
        if (!describes(channel) || monitor.currentStateSnapshot() == pluginTrack.lastSample || inventory.current()) {
            return true;
        }
        inventory.refresh(() -> { });
        return false;
    }

    // Both timers may fire at the same deadline. Share one cadence with forced status sends.
    synchronized void tickStatus(CloudChannel channel) {
        long now = clock.getAsLong();
        if (channel == statusChannel && now - lastStatusAt >= STATUS_INTERVAL_MS && enabled(channel)) {
            sendStatus(channel, now);
        }
    }

    private synchronized boolean sendStatus(CloudChannel channel, long now) {
        // The first send is a welcome or an explicit request on the main thread.
        if (frameworkVersion == null) {
            serverName = Bukkit.getName();
            frameworkVersion = ultitoolsVersion();
        }
        JsonObject payload = statusPayload();
        JsonObject load = performance.apply(channel);
        if (load != null) {
            payload.add("performance", load);
        }
        if (!send(channel, STATUS, payload)) {
            return false;
        }
        lastStatusAt = now;
        return true;
    }

    /**
     * Sends one snapshot regardless of the coalescing window, because the panel asked for it, and
     * restarts that snapshot's window from now.
     */
    private static boolean sendForced(CloudChannel channel, String type, Supplier<JsonObject> payload,
            Tracked track, long now) {
        JsonObject built = payload.get();
        if (!send(channel, type, built)) {
            track.refused(built.toString());
            return false;
        }
        track.remember(built.toString(), now);
        return true;
    }

    /**
     * Handles {@code snapshot.request}: pushes the requested snapshots in request order and then
     * answers {@code snapshot.request.result} with what was sent (SEMANTICS item 4, checker B-W3).
     *
     * <p>The target list is validated here, on the dispatching thread, so a payload the schema
     * rejects fails exactly like any other invalid message. The push itself, including the fresh
     * sample it takes before encoding, runs on the injected main-thread executor, because
     * sampling reads Bukkit state. A served request is audited once as an allowed panel read with
     * its requested targets, unless the server is disabling; unsolicited telemetry is not audited.</p>
     *
     * @param request the parsed request
     * @param channel the reply channel
     */
    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        final List<String> targets = requestedTargets(request);
        final String replyTo = request.id();
        mainThread.execute(() -> {
            if (targets.contains("plugins") && describes(channel)) {
                inventory.refresh(() -> sendRequestedOrFail(replyTo, targets, channel));
            } else {
                sendRequestedOrFail(replyTo, targets, channel);
            }
        });
    }

    /**
     * Runs {@link #sendRequested} on the main thread. The router's catch covers only the
     * dispatching thread, so a failure here is answered once with {@code internal_error}; the
     * snapshots already pushed stay pushed. The exception text never reaches the wire.
     */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void sendRequestedOrFail(String replyTo, List<String> targets, CloudChannel channel) {
        try {
            sendRequested(replyTo, targets, channel);
        } catch (RuntimeException failure) {
            LOGGER.log(Level.WARNING, "UltiCloud: a snapshot request failed (exception={0}); answering "
                    + "internal_error.", failure.getClass().getName());
            try {
                channel.replyError(replyTo, SNAPSHOT_REQUEST_RESULT, "internal_error",
                        "The request could not be processed.", null);
            } catch (RuntimeException channelRefused) {
                LOGGER.log(Level.FINE, "UltiCloud: the connection refused the snapshot.request.result.");
            }
        }
    }

    /**
     * @return the requested targets with duplicates collapsed, which the schema cannot express
     *         and SEMANTICS item 9 makes the plugin's job
     */
    private static List<String> requestedTargets(CloudRequest request) {
        JsonArray requested = new PayloadReader(request.id(), request.payload())
                .keys(new String[]{"targets"})
                .array("targets", 1, TARGETS.length);
        List<String> targets = new ArrayList<>();
        for (JsonElement element : requested) {
            String target = snapshotTarget(request.id(), element);
            if (!targets.contains(target)) {
                targets.add(target);
            }
        }
        return targets;
    }

    /**
     * Validates one target through the shared payload reader, so an unknown or misspelled element
     * fails as {@code invalid_message} rather than being dropped silently.
     */
    private static String snapshotTarget(String id, JsonElement element) {
        JsonObject single = new JsonObject();
        single.add("target", element);
        return new PayloadReader(id, single).keys(new String[]{"target"}).enumValue("target", TARGETS);
    }

    /**
     * Takes a fresh main-thread sample, then pushes the requested snapshots whether or not their
     * content changed -- the panel asked for them -- and restarts each one's coalescing window
     * from now, then answers the request.
     *
     * <p>The sample is what makes a refresh useful: the encoders read the last published sample,
     * which may be up to one sampling period old, so without this a refresh would resend stale
     * values. A sample that fails (off the main thread, or a sampling error) leaves the last
     * published state in place and the request is still answered.</p>
     * <p>Once the read is served, its audit callback records {@code ALLOWED} even if the connection has
     * since closed, just as {@code files.read} does.</p>
     */
    private void sendRequested(String replyTo, List<String> targets, CloudChannel channel) {
        monitor.sampleAndPublishState();
        long now = clock.getAsLong();
        JsonArray sent = new JsonArray();
        for (String target : targets) {
            String type = STATUS.equals(target) ? STATUS : target + ".snapshot";
            boolean pushed = STATUS.equals(type) ? sendStatus(channel, now)
                    : sendForced(channel, type, payloadSupplier(type, channel), track(type), now);
            if (pushed) {
                sent.add(target);
            }
        }
        JsonObject data = new JsonObject();
        data.add("sent", sent);
        snapshotRead.accept(targets);
        channel.replyOk(replyTo, SNAPSHOT_REQUEST_RESULT, data);
    }

    private Supplier<JsonObject> payloadSupplier(String type, CloudChannel channel) {
        switch (type) {
            case PLAYERS_SNAPSHOT:
                return this::playersPayload;
            case PLUGINS_SNAPSHOT:
                return () -> pluginsPayload(channel);
            case WORLDS_SNAPSHOT:
                return this::worldsPayload;
            default:
                throw new IllegalArgumentException("Unknown snapshot type: " + type);
        }
    }

    private Tracked track(String type) {
        switch (type) {
            case PLAYERS_SNAPSHOT:
                return playerTrack;
            case PLUGINS_SNAPSHOT:
                return pluginTrack;
            case WORLDS_SNAPSHOT:
                return worldTrack;
            default:
                throw new IllegalArgumentException("Unknown snapshot type: " + type);
        }
    }

    /**
     * Sends one snapshot when its mapped payload differs from the last one sent and at least
     * {@value #SNAPSHOT_MIN_INTERVAL_MS} ms have passed since that send. Comparison is on the
     * payload that would go on the wire, so a value the contract does not carry cannot wake it.
     *
     * <p>The three snapshots are built only from the monitor's published sample, which changes at
     * most once per sampling period, so the payload is built again only when a new sample has been
     * published since the last build, not on every tick. A payload the channel refused (larger than
     * {@code maxFrameBytes}, or a capability the welcome did not accept) is not offered again until
     * its content changes (#753).</p>
     */
    private void sendChanged(CloudChannel channel, String type, Supplier<JsonObject> payload,
            Tracked track, long now) {
        if (now - track.lastAt < SNAPSHOT_MIN_INTERVAL_MS) {
            return;
        }
        Object sample = monitor.currentStateSnapshot();
        if (sample == track.lastSample) {
            return;
        }
        track.lastSample = sample;
        JsonObject built = payload.get();
        String json = built.toString();
        if (json.equals(track.lastPayload) || json.equals(track.refusedPayload)) {
            return;
        }
        if (send(channel, type, built)) {
            track.remember(json, now);
        } else {
            track.refused(json);
        }
    }

    /**
     * The last successful send of one snapshot type: how recently, and what went on the wire.
     *
     * <p>Not synchronised on purpose: every read and write happens on the Bukkit main thread,
     * because {@link #onWelcome(CloudChannel)} and {@link #onClose()} hand their work to the
     * main-thread executor and {@link #tick(CloudChannel)} and the {@code snapshot.request} push
     * already run there.</p>
     */
    private static final class Tracked {
        private long lastAt;
        private String lastPayload;
        /** The monitor sample the last change check was built from; identity only. */
        private Object lastSample;
        /** The last payload the channel refused, which is not offered again unchanged. */
        private String refusedPayload;

        private void remember(String payload, long now) {
            lastPayload = payload;
            lastAt = now;
            refusedPayload = null;
        }

        private void refused(String payload) {
            refusedPayload = payload;
        }

        private void clear() {
            lastAt = 0L;
            lastPayload = null;
            lastSample = null;
            refusedPayload = null;
        }
    }

    private boolean enabled(CloudChannel channel) {
        return channel.isOpen() && telemetryEnabled.getAsBoolean();
    }

    private static boolean send(CloudChannel channel, String type, JsonObject payload) {
        return channel.isOpen() && channel.send(type, payload);
    }

    /**
     * Builds one point of the per-minute curve from the sampled values, in the units of {@code status}.
     *
     * @param at      the start of the minute
     * @param players how many players are online
     */
    JsonObject minutePoint(long at, int players) {
        Runtime runtime = Runtime.getRuntime();
        JsonObject point = new JsonObject();
        point.addProperty("at", at);
        point.addProperty("playerCount", clampInt(players, 0, MAX_PLAYERS_COUNT));
        point.addProperty("tps", round(clamp(monitor.getCurrentTPS(), 0.0, 100.0), 2));
        point.addProperty("cpuPercent", round(clamp(monitor.sampledCpuPercent(), 0.0, 10000.0), 2));
        point.addProperty("memUsedMb",
                clampLong((runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L), 0L, MAX_MEMORY_MB));
        return point;
    }

    /**
     * Builds the contract {@code status} payload: exactly its ten required fields, every value inside
     * the schema bounds. Bukkit state comes from the monitor's sample; memory, uptime, TPS and CPU are
     * JVM readings taken here (all four are safe off the main thread).
     */
    private JsonObject statusPayload() {
        ServerMonitorManager.ServerStateSnapshot snapshot = monitor.currentStateSnapshot();
        Runtime runtime = Runtime.getRuntime();
        long usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L);
        long maxMb = runtime.maxMemory() / (1024L * 1024L);
        long uptimeSeconds = ManagementFactory.getRuntimeMXBean().getUptime() / 1000L;

        JsonObject payload = new JsonObject();
        payload.addProperty("playerCount", clampInt(snapshot.playerCount, 0, MAX_PLAYERS_COUNT));
        payload.addProperty("maxPlayers", clampInt(snapshot.maxPlayers, 0, MAX_PLAYERS_COUNT));
        payload.addProperty("tps", round(clamp(monitor.getCurrentTPS(), 0.0, 100.0), 2));
        payload.addProperty("cpuPercent", round(clamp(monitor.sampledCpuPercent(), 0.0, 10000.0), 2));
        payload.addProperty("memUsedMb", clampLong(usedMb, 0L, MAX_MEMORY_MB));
        payload.addProperty("memMaxMb", clampLong(maxMb, 0L, MAX_MEMORY_MB));
        payload.addProperty("software", software(snapshot.serverVersion));
        payload.addProperty("ultitoolsVersion", frameworkVersion);
        payload.addProperty("uptimeSeconds", clampLong(uptimeSeconds, 0L, MAX_UPTIME_SECONDS));
        payload.addProperty("worldCount", clampInt(snapshot.worldCount, 0, MAX_WORLD_COUNT));
        return payload;
    }

    /**
     * Builds {@code players.snapshot} from the sampled player array, keeping only the contract's
     * seven fields. A player whose name, world or game mode cannot be represented is omitted and
     * logged at FINE; the name is never logged.
     */
    private JsonObject playersPayload() {
        JsonArray players = new JsonArray();
        for (JsonElement element : monitor.currentStateSnapshot().onlinePlayers) {
            if (players.size() >= MAX_PLAYER_ENTRIES) {
                break;
            }
            JsonObject player = playerEntry(element);
            if (player != null) {
                players.add(player);
            }
        }
        JsonObject payload = new JsonObject();
        payload.add("players", players);
        return payload;
    }

    private static JsonObject playerEntry(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return omitEntity("a player entry is not an object");
        }
        JsonObject source = element.getAsJsonObject();
        String uuid = text(source, "uuid");
        if (uuid == null || !ContractPrimitives.MC_UUID.matcher(uuid).matches()) {
            return omitEntity("a player has no representable uuid");
        }
        // Truncated first, so a merely too-long name stays reportable; only a name that is still
        // outside the contract's character class after truncation is dropped.
        String name = cutCodePoints(text(source, "name"), 32);
        if (name == null || !ContractPrimitives.MC_NAME.matcher(name).matches()) {
            return omitEntity("a player has no representable name");
        }
        String world = nonEmpty(cutCodePoints(text(source, "world"), MAX_WORLD_NAME_CODE_POINTS));
        if (world == null) {
            return omitEntity("a player has no representable world name");
        }
        String gameMode = lowerCase(text(source, "gameMode"));
        if (!contains(GAME_MODES, gameMode)) {
            return omitEntity("a player has no representable game mode");
        }

        JsonObject player = new JsonObject();
        player.addProperty("uuid", uuid);
        player.addProperty("name", name);
        player.addProperty("world", world);
        player.addProperty("health", round(clamp(number(source, "health"), 0.0, MAX_HEALTH), 2));
        player.addProperty("maxHealth", round(clamp(number(source, "maxHealth"), 0.0, MAX_HEALTH), 2));
        player.addProperty("gameMode", gameMode);
        player.addProperty("op", bool(source, "op"));
        return player;
    }

    /**
     * Builds {@code plugins.snapshot}: name, version, description (explicit JSON null when the
     * manifest has none) and enabled, with the optional fields when this gateway accepted them.
     */
    private JsonObject pluginsPayload(CloudChannel channel) {
        JsonArray plugins = new JsonArray();
        for (JsonElement element : monitor.currentStateSnapshot().plugins) {
            if (plugins.size() >= MAX_PLUGIN_ENTRIES) {
                break;
            }
            JsonObject plugin = pluginEntry(element);
            if (plugin != null) {
                plugins.add(plugin);
            }
        }
        JsonObject payload = new JsonObject();
        payload.add("plugins", plugins);
        if (describes(channel)) {
            inventory.describe(payload, channel.limits().maxFrameBytes());
        }
        return payload;
    }

    private static JsonObject pluginEntry(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        JsonObject source = element.getAsJsonObject();
        String name = nonEmpty(cutCodePoints(text(source, "name"), MAX_PLUGIN_NAME_CODE_POINTS));
        if (name == null) {
            return null;
        }
        String version = nonEmpty(cutCodePoints(text(source, "version"), MAX_VERSION_CODE_POINTS));

        JsonObject plugin = new JsonObject();
        plugin.addProperty("name", name);
        plugin.addProperty("version", version == null ? UNKNOWN_PLUGIN_VERSION : version);
        JsonElement description = source.get("description");
        String text = description == null || description.isJsonNull() ? null : description.getAsString();
        String trimmed = nonEmpty(cutCodePoints(text, MAX_DESCRIPTION_CODE_POINTS));
        if (trimmed == null) {
            plugin.add("description", JsonNull.INSTANCE);
        } else {
            plugin.addProperty("description", trimmed);
        }
        plugin.addProperty("enabled", bool(source, "enabled"));
        return plugin;
    }

    /**
     * Builds {@code worlds.snapshot}: name, environment, difficulty, player count, loaded chunks,
     * PvP and the spawn point. An environment or difficulty the contract does not name maps to
     * {@code custom} or {@code normal} respectively, as the plan requires.
     */
    private JsonObject worldsPayload() {
        JsonArray worlds = new JsonArray();
        for (JsonElement element : monitor.currentStateSnapshot().worlds) {
            if (worlds.size() >= MAX_WORLD_ENTRIES) {
                break;
            }
            JsonObject world = worldEntry(element);
            if (world != null) {
                worlds.add(world);
            }
        }
        JsonObject payload = new JsonObject();
        payload.add("worlds", worlds);
        return payload;
    }

    private static JsonObject worldEntry(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        JsonObject source = element.getAsJsonObject();
        String name = nonEmpty(cutCodePoints(text(source, "name"), MAX_WORLD_NAME_CODE_POINTS));
        if (name == null) {
            return null;
        }
        String environment = lowerCase(text(source, "environment"));
        String difficulty = lowerCase(text(source, "difficulty"));

        JsonObject world = new JsonObject();
        world.addProperty("name", name);
        world.addProperty("environment", contains(ENVIRONMENTS, environment) ? environment : "custom");
        world.addProperty("difficulty", contains(DIFFICULTIES, difficulty) ? difficulty : "normal");
        world.addProperty("playerCount", clampInt(integer(source, "playerCount"), 0, MAX_PLAYERS_COUNT));
        world.addProperty("loadedChunks", clampInt(integer(source, "loadedChunks"), 0, MAX_LOADED_CHUNKS));
        world.addProperty("pvp", bool(source, "pvpEnabled"));

        JsonElement spawn = source.get("spawnLocation");
        JsonObject point = new JsonObject();
        point.addProperty("x", clampInt(spawnCoordinate(spawn, "x"), -MAX_WORLD_COORDINATE, MAX_WORLD_COORDINATE));
        point.addProperty("y", clampInt(spawnCoordinate(spawn, "y"), -MAX_WORLD_COORDINATE, MAX_WORLD_COORDINATE));
        point.addProperty("z", clampInt(spawnCoordinate(spawn, "z"), -MAX_WORLD_COORDINATE, MAX_WORLD_COORDINATE));
        world.add("spawn", point);
        return world;
    }

    private static JsonObject omitEntity(String reason) {
        LOGGER.log(Level.FINE, "UltiCloud: omitted an entry from a telemetry snapshot ({0}).", reason);
        return null;
    }

    /** @return the server name and version, cut to the contract's 128 code points */
    private String software(String serverVersion) {
        String name = serverName;
        String version = nonEmpty(serverVersion);
        String text;
        if (nonEmpty(name) == null) {
            text = version == null ? UNKNOWN_SOFTWARE : version;
        } else {
            text = version == null ? name : name + " " + version;
        }
        return cutCodePoints(text, MAX_SOFTWARE_CODE_POINTS);
    }

    /**
     * @return the running framework version in the contract's Semver form: the plugin
     *         description's version when it already is Semver, else the first Semver-looking run
     *         inside it, else {@code env.yml}'s, else {@code 0.0.0} -- a frame is never allowed to
     *         carry a version the schema rejects
     */
    private static String ultitoolsVersion() {
        UltiTools plugin = UltiTools.getInstance();
        String version = null;
        if (plugin != null && plugin.getDescription() != null) {
            version = plugin.getDescription().getVersion();
        }
        String semver = semver(version);
        if (semver != null) {
            return semver;
        }
        try {
            return orDefault(semver(UltiTools.getEnv().getString("version")), UNKNOWN_VERSION);
        } catch (RuntimeException ex) {
            // env.yml is missing or unreadable on this server; the version is then simply unknown.
            return UNKNOWN_VERSION;
        }
    }

    private static String semver(String versionOrNull) {
        String trimmed = nonEmpty(versionOrNull);
        if (trimmed == null) {
            return null;
        }
        if (ContractPrimitives.SEMVER.matcher(trimmed).matches()
                && codePoints(trimmed) <= MAX_VERSION_CODE_POINTS) {
            return trimmed;
        }
        Matcher matcher = EMBEDDED_SEMVER.matcher(trimmed);
        return matcher.find() ? matcher.group() : null;
    }

    private static String orDefault(String value, String fallback) {
        return value == null ? fallback : value;
    }

    private static String text(JsonObject source, String key) {
        JsonElement value = source.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    private static boolean bool(JsonObject source, String key) {
        JsonElement value = source.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                && value.getAsBoolean();
    }

    private static double number(JsonObject source, String key) {
        JsonElement value = source.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return 0.0;
        }
        return value.getAsDouble();
    }

    private static int integer(JsonObject source, String key) {
        JsonElement value = source.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            return 0;
        }
        return value.getAsInt();
    }

    private static int spawnCoordinate(JsonElement spawn, String axis) {
        return spawn != null && spawn.isJsonObject() ? integer(spawn.getAsJsonObject(), axis) : 0;
    }

    private static String lowerCase(String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    private static boolean contains(String[] values, String value) {
        if (value == null) {
            return false;
        }
        for (String candidate : values) {
            if (candidate.equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static String nonEmpty(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static int codePoints(String value) {
        return value.codePointCount(0, value.length());
    }

    /** Cuts a string to {@code max} Unicode code points, never splitting a surrogate pair. */
    private static String cutCodePoints(String value, int max) {
        if (value == null) {
            return null;
        }
        if (codePoints(value) <= max) {
            return value;
        }
        return value.substring(0, value.offsetByCodePoints(0, max));
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value)) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static long clampLong(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round(double value, int decimals) {
        double factor = Math.pow(10.0, decimals);
        return Math.round(value * factor) / factor;
    }
}
