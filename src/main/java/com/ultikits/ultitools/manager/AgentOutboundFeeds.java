package com.ultikits.ultitools.manager;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Filter;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.jetbrains.annotations.ApiStatus;

import org.bukkit.Bukkit;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.handler.SystemLogHandler;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

/**
 * The framework's outbound producers on the v2 connection (plan 22-22, D-14, D-20, D-23, S-56); internal, not for module
 * use. Public only because the session wiring lives in {@code utils} while the encoders it feeds are package-private
 * here, like {@link RemoteRequestHandlers}.
 * <p>
 * <b>What it feeds.</b> Telemetry: {@link AgentTelemetry} sends {@code status} and the three snapshots after each
 * welcome, on its cadence, and answers {@code snapshot.request}; this class samples TPS and CPU once a second and the
 * server state every five seconds on the main thread through the package-private hooks of
 * {@link ServerMonitorManager}, without its v1 sender. Logs: a {@link SystemLogHandler} attached to the root logger
 * hands every record to a v2 {@link UltiPanelLogTransmitter}, whose single builder redacts it (22-04), and the redacted
 * line goes to {@link AgentLogBatcher}; a full batch is flushed at once on the agent thread, the rest every second.
 * Errors: the reports {@link ErrorReportCollector} grouped leave as {@code error.report} every second (at most
 * {@value #ERRORS_PER_SECOND}). Player events: the join, leave and command payloads come only from
 * {@link AgentEventEncoders} ({@link #playerRefPayload}, {@link #playerCommandPayload}).
 * <p>
 * <b>Local history.</b> While the server is linked, every redacted line, the last reading of each minute and every
 * player join and leave are also kept in {@link LocalHistory}, connected or not.
 * <p>
 * <b>On demand.</b> On a connection that accepted {@code on-demand}, an {@link OnDemandFeed} replaces the continuous
 * telemetry, log and player-event feeds described above.
 * <p>
 * <b>Uploads only while connected.</b> A line logged while no connection is established is not uploaded later (D-14),
 * and a close clears what the batcher still held. The switches are read for every line and every
 * frame, so turning one off stops its frames without a new handshake.
 * <p>
 * <b>Threads.</b> {@link #established} and {@link #closed} run on the agent thread; {@link #mainThreadSecond()} on the
 * Bukkit main thread only; {@link #agentSecond()} on the agent thread; JUL capture on any logging thread.
 * <p>
 * <b>Resolved at first use (22-22 fix).</b> The plugin creates this object before {@code initWebSocketManagers()}
 * creates the {@link ServerMonitorManager}, so the monitor is never read at construction: {@link #telemetryAvailable()}
 * and every telemetry path ask the supplier until it yields a monitor, and keep the first one it yields. The error
 * collector is read every second for the same reason. Nothing else this object holds depends on an object the plugin
 * creates later.
 *
 * @since 6.3.1
 */
@ApiStatus.Internal
public final class AgentOutboundFeeds {

    /** The request type {@link #snapshotRequests()} answers. */
    public static final String SNAPSHOT_REQUEST = "snapshot.request";

    /** The server state is sampled on every fifth once-a-second run, as v1's 100-tick state task did. */
    static final int STATE_SAMPLE_PERIOD_SECONDS = 5;

    /** The most error reports sent in one second (the collector's own per-batch cap still applies). */
    static final int ERRORS_PER_SECOND = 10;

    private static final String ERROR_REPORT = "error.report";

    private final Supplier<ServerMonitorManager> monitorSource;
    private final BooleanSupplier telemetryEnabled;
    private final LongSupplier clock;
    private final Executor mainThread;
    private final Consumer<List<String>> snapshotRead;
    private final Object telemetryLock = new Object();
    /** The first monitor the supplier yielded, or {@code null} before. Written under {@code telemetryLock}. */
    private volatile ServerMonitorManager monitor;
    /** The telemetry over {@link #monitor}, or {@code null} before a monitor exists. Same guard. */
    private volatile AgentTelemetry telemetry;
    private final AgentLogBatcher logs;
    private final BooleanSupplier logsEnabled;
    private final BooleanSupplier errorsEnabled;
    private final Supplier<ErrorReportCollector> errors;
    private final UltiPanelLogTransmitter transmitter;
    private final AtomicBoolean flushQueued = new AtomicBoolean();
    private final LocalHistory history;
    private final HistoryRequests historyRequests;
    private final HourlyStats hourly;
    private final PerformanceSampler performance = new PerformanceSampler(System::nanoTime);
    private final Predicate<CloudChannel> performanceAccepted;
    private final PluginInventory plugins;
    private volatile Predicate<CloudChannel> pluginDetailsAccepted = channel -> false;
    private final long createdAt;
    /** Whether the modules have loaded and registered their sensitive commands, so start-up lines can be redacted. */
    private volatile boolean serverLoaded;
    /** Whether a connection already got the start-up lines. Agent thread only. */
    private boolean startupReplayed;
    /** The reading of the running minute, or {@code null}. Main thread only. */
    private JsonObject minute;

    /** The live channel and its accepted capabilities between welcome and close, or {@code null}. */
    private volatile LiveConnection live;
    /**
     * Lines numbered up to {@code logsAfter} were logged before the welcome. {@code onDemand} replaces the continuous
     * feeds on a connection that accepted {@code on-demand}, and is {@code null} otherwise.
     */
    private record LiveConnection(CloudChannel channel, Executor executor, boolean logsAccepted,
                                  boolean errorsAccepted, Object errorReportScope, long logsAfter,
                                  OnDemandFeed onDemand) { }
    /** The handler this object attached to the root logger, or {@code null}. Guarded by {@code this}. */
    private SystemLogHandler capture;
    /** Main thread only. */
    private int secondsSampled;
    /** The public TPS reading and error reports outlive individual connections. Main thread only. */
    private boolean tpsClockPrimed;

    /** Builds the feeds of a gateway that accepts no {@code performance}. */
    public AgentOutboundFeeds(Supplier<ServerMonitorManager> monitor, BooleanSupplier telemetryEnabled,
                              BooleanSupplier logsEnabled, BooleanSupplier errorsEnabled,
                              Supplier<ErrorReportCollector> errors, LongSupplier clock, Executor mainThread,
                              Consumer<List<String>> snapshotRead) {
        this(monitor, telemetryEnabled, logsEnabled, errorsEnabled, errors, clock, mainThread, snapshotRead,
                channel -> false);
    }

    /**
     * Builds the feeds with auditing for served snapshot requests.
     *
     * @param monitor supplies the server sampler, resolved at first use
     * @param telemetryEnabled the telemetry switch
     * @param logsEnabled the logs switch
     * @param errorsEnabled the errors switch
     * @param errors supplies the error-report collector
     * @param clock epoch milliseconds for the cadence and rate bucket
     * @param mainThread runs Bukkit work on the main thread
     * @param snapshotRead records the targets of each served snapshot request
     * @param performanceAccepted whether the gateway behind a channel accepted {@code telemetry:performance}; asked
     *                            for every {@code status} and every page of minutes
     */
    public AgentOutboundFeeds(Supplier<ServerMonitorManager> monitor, BooleanSupplier telemetryEnabled,
                              BooleanSupplier logsEnabled, BooleanSupplier errorsEnabled,
                              Supplier<ErrorReportCollector> errors, LongSupplier clock, Executor mainThread,
                              Consumer<List<String>> snapshotRead,
                              Predicate<CloudChannel> performanceAccepted) {
        this.performanceAccepted = Objects.requireNonNull(performanceAccepted, "performanceAccepted");
        this.snapshotRead = Objects.requireNonNull(snapshotRead, "snapshotRead");
        this.monitorSource = monitor;
        this.telemetryEnabled = telemetryEnabled;
        this.clock = clock;
        this.mainThread = mainThread;
        this.logs = new AgentLogBatcher(clock);
        this.logsEnabled = logsEnabled;
        this.errorsEnabled = errorsEnabled;
        this.errors = errors;
        this.history = new LocalHistory(clock);
        this.historyRequests = new HistoryRequests(history, performanceAccepted);
        this.hourly = new HourlyStats(history, clock, System::nanoTime, () -> ThreadLocalRandom.current()
                .nextLong(HourlyStats.MIN_DELAY_MS, HourlyStats.MAX_DELAY_MS + 1));
        this.plugins = new PluginInventory(mainThread);
        this.createdAt = clock.getAsLong();
        this.transmitter = new LiveTransmitter(new UltiPanelLogTransmitter.AgentLineSink() {
            @Override
            public void offer(long timestamp, Level level, String message) {
                offer(timestamp, level, message, null);
            }
            @Override
            public void offer(long timestamp, Level level, String message, Supplier<String> stack) {
                if (!recordsLines()) {
                    // The transmitter's filter admitted this line before it was formatted.
                    if (linesWanted() && logs.enqueue(timestamp, level, message, stack)) {
                        requestFlush();
                    }
                    return;
                }
                Supplier<String> shared = stack == null ? null : renderOnce(stack);
                long seq = history.line(timestamp, level, message, shared, null);
                flushFullBatch(seq);
                if (uploads(seq) && admitted() && logs.enqueue(timestamp, level, message, shared)) {
                    requestFlush();
                }
            }

            @Override
            public void replay(long timestamp, Level level, String message) {
                long seq = recordsLines() ? history.line(timestamp, level, message, null, null) : 0L;
                if (uploads(seq) && logs.offerReplay(timestamp, level, message)) {
                    requestFlush();
                }
            }

            @Override
            public boolean accepting() {
                return recordsLines() || linesWanted();
            }
        });
    }

    /**
     * @param accepted whether the gateway behind a channel accepted {@code telemetry:plugin-details}; asked for every
     *                 {@code plugins.snapshot}
     */
    public void pluginDetailsAccepted(Predicate<CloudChannel> accepted) {
        pluginDetailsAccepted = Objects.requireNonNull(accepted, "accepted");
    }

    /** @return the {@code snapshot.request} handler, or {@code null} while there is no telemetry */
    public CloudRequestHandler snapshotRequests() {
        return telemetry();
    }

    /**
     * Whether the telemetry can run now: a monitor exists and the main thread is bound. The hello declares
     * {@code telemetry} only when this is true, so the hello and the router agree.
     *
     * @return {@code true} once a monitor was obtained
     */
    public boolean telemetryAvailable() {
        return telemetry() != null;
    }

    /** The telemetry, built over the first monitor the supplier yields; {@code null} while it yields none. */
    private AgentTelemetry telemetry() {
        AgentTelemetry current = telemetry;
        if (current != null || monitorSource == null || mainThread == null) {
            return current;
        }
        synchronized (telemetryLock) {
            if (telemetry == null) {
                ServerMonitorManager found;
                try {
                    found = monitorSource.get();
                } catch (RuntimeException failure) {
                    found = null;
                }
                if (found != null) {
                    monitor = found;
                    telemetry = new AgentTelemetry(found, telemetryEnabled, clock, mainThread, snapshotRead,
                            channel -> performanceAccepted.test(channel) ? performance.latest() : null)
                            .describing(plugins, channel -> pluginDetailsAccepted.test(channel));
                }
            }
            return telemetry;
        }
    }

    /**
     * A connection was established: its channel becomes the live one, the telemetry sends its opening snapshots, and
     * the log capture is attached when the {@code logs} switch is on (again, if a logout detached it).
     * <p>
     * When the gateway did not accept {@code logs}, the line stream is inert for this connection (22-22 fix): no line
     * is built, batched or flushed, so a refused {@code log.lines} never turns every following line into a flush
     * attempt. The console mirror may stay attached because local error capture does not depend on the welcome.
     *
     * @param channel      the connection's live channel
     * @param agentThread  the connection's agent thread
     * @param logsAccepted whether the welcome accepted {@code logs}
     */
    public void established(CloudChannel channel, Executor agentThread, boolean logsAccepted) {
        established(channel, agentThread, logsAccepted, true, null);
    }

    public void established(CloudChannel channel, Executor agentThread, boolean logsAccepted, boolean errorsAccepted,
                            Object errorReportScope) {
        logs.reset(channel.limits());
        long before = history.recording() ? history.lastLineSeq() : 0L;
        final LiveConnection connection = new LiveConnection(channel, agentThread, logsAccepted, errorsAccepted,
                errorReportScope, before, null);
        this.live = connection;
        AgentTelemetry current = telemetry();
        if (current != null) {
            current.onWelcome(channel);
        }
        boolean logsOn = logsEnabled.getAsBoolean();
        LogStreamManager.ensureConsoleMirror(logsOn, errorsEnabled.getAsBoolean());
        if (logsOn) {
            if (history.opened()) {
                history.run(this::ensureLogCapture);
                replayStartup(connection);
            } else {
                ensureLogCapture();
            }
        }
    }

    /** Sends one frame that carries the time of the event it reports. */
    @FunctionalInterface
    public interface TimedSender {
        /**
         * @param type    the frame's type
         * @param payload its payload
         * @param ts      when the event happened, in milliseconds since the epoch
         * @return whether the frame was handed to the socket
         */
        boolean send(String type, JsonObject payload, long ts);
    }

    /**
     * A connection that accepted {@code on-demand} was established: nothing but error reports is sent until the
     * gateway asks with {@code watch.set}, {@code history.request} or {@code snapshot.request}.
     *
     * @param channel          the connection's live channel
     * @param agentThread      the connection's agent thread
     * @param errorsAccepted   whether the welcome accepted {@code errors}
     * @param errorReportScope the cloud link permitted to drain error reports through this connection
     * @param timed            sends a frame with its event's time on this connection
     */
    public void establishedOnDemand(CloudChannel channel, Executor agentThread, boolean errorsAccepted,
                                    Object errorReportScope, TimedSender timed) {
        logs.reset(channel.limits());
        this.live = new LiveConnection(channel, agentThread, false, errorsAccepted, errorReportScope, 0L,
                new OnDemandFeed(channel, timed, history, logsEnabled, telemetry(), System::nanoTime));
        history.run(hourly::connected);
        LogStreamManager.ensureConsoleMirror(logsEnabled.getAsBoolean(), errorsEnabled.getAsBoolean());
        if (logsEnabled.getAsBoolean()) {
            history.run(this::ensureLogCapture);
        }
    }

    /** The gateway acknowledged these envelope ids on the live connection. */
    public void acknowledged(List<String> ids) {
        history.run(() -> hourly.acknowledged(ids));
    }

    /** @return the {@code watch.set} handler; a request for a connection that has ended does nothing */
    public CloudRequestHandler watchRequests() {
        return (request, channel) -> {
            LiveConnection connection = live;
            if (connection != null && connection.channel() == channel && connection.onDemand() != null) {
                connection.onDemand().watch(request);
            }
        };
    }

    /** @return the {@code history.request} handler; the caller checks {@link #historyCapability} first */
    public CloudRequestHandler historyRequests() {
        return historyRequests;
    }

    /**
     * @param request a {@code history.request}
     * @return the capability the requested kind needs besides {@code on-demand}
     */
    public static String historyCapability(CloudRequest request) {
        return HistoryRequests.capability(request);
    }

    /**
     * Records a command sent from the panel as one line of the history, its arguments redacted like every line.
     *
     * @param requestId the id of the request that carried the command
     * @param command   the command line as sent
     */
    public void recordCommand(String requestId, String command) {
        if (recordsLines()) {
            flushFullBatch(history.line(clock.getAsLong(), Level.INFO,
                    "> " + UltiPanelLogTransmitter.redactCommand(command), null, requestId));
        }
    }

    /** @return whether {@code player.command} may be sent: always, or on demand only while player events are watched */
    public boolean wantsPlayerCommands() {
        LiveConnection connection = live;
        return connection == null || connection.onDemand() == null || connection.onDemand().watchesPlayerEvents();
    }

    /** Uploads a full batch at once on a connection that is being watched live. */
    private void flushFullBatch(long seq) {
        LiveConnection connection = live;
        if (seq > 0L && connection != null && connection.onDemand() != null
                && connection.onDemand().completesBatch(seq)) {
            requestFlush();
        }
    }

    /**
     * Gives the first connection of this run the lines logged before its welcome, as the early capture did before
     * the history took them over: at most as many as it holds, and only while it would still have held them.
     */
    private void replayStartup(LiveConnection connection) {
        if (startupReplayed) {
            return;
        }
        startupReplayed = true;
        if (!connection.logsAccepted() || clock.getAsLong() - createdAt > EarlyLogCapture.RELEASE_AFTER_MS) {
            return;
        }
        history.run(() -> {
            history.lines().stream()
                    .filter(line -> line.key() >= history.startSeq() && line.key() <= connection.logsAfter()
                            && !LocalHistory.LEVEL_COMMAND.equals(line.tag()))
                    .limit(EarlyLogCapture.MAX_RECORDS)
                    .takeWhile(line -> connection == live)
                    .forEach(line -> logs.offerReplay(line.time(), AgentLogBatcher.levelOf(line.tag()),
                            JsonParser.parseString(line.json()).getAsJsonObject().get("message").getAsString()));
            requestFlush();
        });
    }

    /**
     * The server is linked: its history is recorded from now on, connected or not.
     *
     * @param directory where the history files live, or {@code null} to keep the history in memory only
     * @param serverId  the linked server's id
     */
    public void historyOpened(Path directory, String serverId) {
        history.open(directory, serverId);
        captureForHistory();
    }

    /** The credential was rejected: nothing is recorded, and the history stays for a new link to the same server. */
    public void historyStopped() {
        history.stop();
    }

    /** The link was removed: the history opened in this run is deleted. */
    public void historyDiscarded() {
        historyDiscarded(null);
    }

    /**
     * The link was removed: the history is deleted, also when this run never opened it.
     *
     * @param directory where the history files live, or {@code null} for the directory it was opened in
     */
    public void historyDiscarded(Path directory) {
        history.discard(directory);
    }

    /** Every plugin and module has loaded, so the start-up lines can be redacted and recorded. */
    public void serverLoaded() {
        serverLoaded = true;
        plugins.serverStarted();
        captureForHistory();
    }

    /**
     * Records one join or leave.
     *
     * @param type    {@code player.join} or {@code player.leave}
     * @param payload the event's payload
     */
    public void recordPlayer(String type, JsonObject payload) {
        history.player("player.join".equals(type) ? LocalHistory.EVENT_JOIN : LocalHistory.EVENT_LEAVE, payload,
                clock.getAsLong());
        LiveConnection connection = live;
        if (connection != null && connection.onDemand() != null) {
            history.run(this::requestFlush);
        }
    }

    /** Attaches the log capture without a connection once the start-up lines can be redacted. */
    private void captureForHistory() {
        if (serverLoaded && logsEnabled.getAsBoolean()) {
            history.run(() -> {
                if (history.recording()) {
                    LogStreamManager.ensureConsoleMirror(true, errorsEnabled.getAsBoolean());
                    ensureLogCapture();
                }
            });
        }
    }

    /** @return whether console lines are kept in the local history now */
    private boolean recordsLines() {
        return history.recording() && logsEnabled.getAsBoolean();
    }

    /** @return whether the live connection takes this line as it is logged; {@code seq} is 0 for an unnumbered line */
    private boolean uploads(long seq) {
        LiveConnection connection = live;
        return linesWanted() && connection != null && (seq == 0L || seq > connection.logsAfter());
    }

    private static Supplier<String> renderOnce(Supplier<String> stack) {
        return new Supplier<>() {
            private String rendered;

            @Override
            public synchronized String get() {
                if (rendered == null) {
                    rendered = stack.get();
                }
                return rendered;
            }
        };
    }

    /**
     * A connection closed: nothing is sent until the next welcome, and the lines not yet sent are dropped (D-14).
     *
     * @param channel the closed connection's channel; a close of an older connection does not clear a newer one
     */
    public void closed(CloudChannel channel) {
        LiveConnection connection = live;
        if (connection == null || connection.channel() != channel) {
            return;
        }
        live = null;
        logs.reset();
        AgentTelemetry current = telemetry;
        if (current != null) {
            current.onClose();
        }
    }

    /**
     * Records one server tick; on the main thread, at the end of every tick.
     *
     * @param millis how long the tick took
     */
    public void tickEnded(double millis) {
        performance.tickEnded(millis);
    }

    /**
     * The once-a-second main-thread run: one TPS, CPU and tick-time sample (the first run only starts the TPS clock), a state
     * sample every {@value #STATE_SAMPLE_PERIOD_SECONDS} seconds while monitoring a live connection, then
     * the telemetry cadence. Scheduled every 20 Bukkit ticks so TPS measures complete tick intervals.
     */
    public void mainThreadSecond() {
        AgentTelemetry current = telemetry();
        if (current == null) {
            return;
        }
        takeSamples();
        recordMinute(current);
        LiveConnection connection = live;
        if (connection == null || !connection.channel().isOpen() || !telemetryEnabled.getAsBoolean()) {
            secondsSampled = 0;
            return;
        }
        if (connection.onDemand() != null && !connection.onDemand().watchesStatus()) {
            secondsSampled = 0;
            return;
        }
        if (++secondsSampled == STATE_SAMPLE_PERIOD_SECONDS) {
            monitor.sampleAndPublishState();
            secondsSampled = 0;
        }
        if (connection.onDemand() == null) {
            current.tick(connection.channel());
        } else {
            connection.onDemand().runOnMainThread();
        }
    }

    /** Samples TPS and CPU, or starts the TPS clock on the first run, and the tick time while monitoring is on. */
    private void takeSamples() {
        if (tpsClockPrimed) {
            monitor.sampleTpsAndCpu();
        } else {
            tpsClockPrimed = monitor.primeTpsClock();
        }
        if (telemetryEnabled.getAsBoolean()) {
            performance.sample();
        }
    }

    /** Keeps the newest reading of the running minute, stores the one of the minute that ended and counts the hour. */
    private void recordMinute(AgentTelemetry current) {
        if (!history.recording() || !telemetryEnabled.getAsBoolean()) {
            if (minute != null) {
                history.run(hourly::pause);
            }
            minute = null;
            return;
        }
        long at = AgentEventEncoders.seenAt(clock.getAsLong());
        at -= at % LocalHistory.MINUTE_MS;
        if (minute != null && minute.get("at").getAsLong() != at) {
            history.point(minute);
        }
        int players = Bukkit.getOnlinePlayers().size();
        minute = current.minutePoint(at, players);
        JsonObject load = performance.latest();
        if (load != null) {
            minute.add(LocalHistory.PERFORMANCE, load);
        }
        history.run(() -> hourly.reading(players));
    }

    /** The agent timer sends due status, buffered logs and pending error reports. */
    public void agentSecond() {
        flush(live, true);
    }

    public void agentSecond(CloudChannel channel) {
        LiveConnection connection = live;
        if (connection != null && connection.channel() == channel) {
            flush(connection, true);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingThrowable") // A thrown task permanently cancels scheduleAtFixedRate.
    private void flush(LiveConnection connection, boolean periodic) {
        if (connection == null || connection != live) {
            return;
        }
        try {
            AgentTelemetry current = telemetry;
            if (periodic && current != null) {
                monitor.observePause();
                if (connection.onDemand() == null) {
                    current.tickStatus(connection.channel());
                }
            }
            if (connection.onDemand() != null) {
                connection.onDemand().run(periodic);
                if (periodic && telemetryEnabled.getAsBoolean()) {
                    history.run(() -> hourly.send(connection.channel()));
                }
            } else if (logs.flush(connection.channel())) {
                // Yield to other agent work between frames, including when replay fills many batches.
                requestFlush();
            }
            if (periodic && connection.errorsAccepted()) {
                sendErrorReports(connection);
            }
        } catch (Throwable failure) {
            UltiPanelLogTransmitter.rethrowIfFatal(failure);
            try {
                PanelConnectionLog.log(Level.WARNING, "UltiCloud: outbound send failed ("
                        + failure.getClass().getName() + ").");
            } catch (Throwable loggingFailure) {
                // A third-party handler can fail too. Do not log recursively.
                UltiPanelLogTransmitter.rethrowIfFatal(loggingFailure);
            }
        }
    }

    /**
     * Detaches the log capture and forgets the live connection; at plugin disable, on the main thread. Waits a
     * bounded time for the last write of the local history.
     */
    public void shutdown() {
        live = null;
        logs.reset();
        synchronized (this) {
            SystemLogHandler attached = capture;
            capture = null;
            if (attached != null) {
                Logger.getLogger("").removeHandler(attached);
            }
        }
        if (minute != null) {
            history.point(minute);
            minute = null;
        }
        plugins.close();
        history.run(hourly::save);
        history.shutdown();
    }

    /**
     * Sends what the collector grouped since the last second, while the {@code errors} switch is on. While it is off
     * or no connection is established the reports stay in the collector's bounded queue.
     */
    private void sendErrorReports(LiveConnection connection) {
        ErrorReportCollector collector = errors == null ? null : errors.get();
        if (collector == null || !errorsEnabled.getAsBoolean()) {
            return;
        }
        collector.sendPendingReports(ERRORS_PER_SECOND, connection.errorReportScope(),
                payload -> connection == live && connection.channel().send(ERROR_REPORT, payload));
    }

    /**
     * @param uuid the player's UUID string
     * @param name the player's name as the server reports it
     * @return the {@code player.join} / {@code player.leave} payload {@code { playerUuid, playerName }}, or
     *         {@code null} when the contract cannot carry this player
     */
    public static JsonObject playerRefPayload(String uuid, String name) {
        return AgentEventEncoders.playerRef(uuid, name);
    }

    /**
     * @param commandLine the command line as the player typed it
     * @return the {@code player.command} payload carrying only the normalised command name (D-20), or {@code null}
     *         when the name does not fit the contract
     */
    public static JsonObject playerCommandPayload(String commandLine) {
        return AgentEventEncoders.playerCommand(SensitiveCommandRegistry.commandName(commandLine));
    }

    /** Admission for live JUL records only. Startup replay uses the independent replay queue. */
    private final class LiveTransmitter extends UltiPanelLogTransmitter implements Filter {
        private LiveTransmitter(AgentLineSink sink) {
            super(sink);
        }

        @Override
        public boolean isLoggable(LogRecord record) {
            // Every line is recorded; the upload limit then applies to the upload only.
            return recordsLines() || (linesWanted() && admitted());
        }
    }

    /** Takes one line from the upload limit. */
    private boolean admitted() {
        if (logs.admit()) {
            return true;
        }
        if (logs.full()) {
            requestFlush();
        }
        return false;
    }

    /** @return whether a line would be sent: a connection is live, accepted {@code logs}, and the switch is on */
    private boolean linesWanted() {
        LiveConnection connection = live;
        return connection != null && connection.logsAccepted() && logsEnabled.getAsBoolean();
    }

    /** A full batch leaves at once, on the agent thread, never inline on the logging thread (22-13). */
    private void requestFlush() {
        LiveConnection connection = live;
        if (connection == null || connection.executor() == null || !flushQueued.compareAndSet(false, true)) {
            return;
        }
        try {
            connection.executor().execute(() -> {
                flushQueued.set(false);
                flush(connection, false);
            });
        } catch (RejectedExecutionException closing) {
            flushQueued.set(false);
        }
    }

    /**
     * Attaches the log handler to the root logger unless it is still attached (a logout's v1 log teardown detaches
     * every {@link SystemLogHandler}); the start-up records the early capture kept are replayed to the log stream.
     */
    private synchronized void ensureLogCapture() {
        final Logger root = Logger.getLogger("");
        SystemLogHandler current = capture;
        if (current != null && Arrays.asList(root.getHandlers()).contains(current)) {
            return;
        }
        final SystemLogHandler handler = new SystemLogHandler(transmitter);
        handler.loadConfiguration();
        capture = handler;
        EarlyLogCapture.drainInto(handler.replayHandler(), () -> root.addHandler(handler));
    }

    public void reloadLogCapture() {
        synchronized (this) {
            if (capture != null) {
                capture.loadConfiguration();
            }
        }
        captureForHistory();
    }

    /** @return the local history, for tests */
    LocalHistory history() {
        return history;
    }

    /** @return the batcher, for tests */
    AgentLogBatcher logBatcher() {
        return logs;
    }
}
