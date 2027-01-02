package com.ultikits.ultitools.utils;

import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.jetbrains.annotations.ApiStatus;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.compat.Platform;
import com.ultikits.ultitools.manager.AgentOutboundFeeds;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.CommandCompletionHandler;
import com.ultikits.ultitools.manager.CommandExecutionManager;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.manager.RemoteFileTransfers;
import com.ultikits.ultitools.manager.RemoteRequestHandlers;
import com.ultikits.ultitools.manager.ServerInfoHandler;
import com.ultikits.ultitools.manager.ServerMonitorManager;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;

/**
 * The inbound UltiCloud features of one enabled plugin (plan 22-21, D-26, S-59, S-60); internal, not for module use.
 * <p>
 * <b>Two lifetimes.</b> The objects a module or a redelivery depends on live as long as the plugin is enabled: the
 * {@link CloudPlayerLinks} API and the {@link PlayerLinkChannel} behind it (so a handler a module set at startup
 * survives every reconnect), and the one {@link SessionDedupeLedger} every handler shares (so the ledger monitor is
 * the same across connections). Each upgraded connection gets its own {@link AgentProtocol}; {@link CloudSession}
 * calls {@link #register(AgentMessageRouter, CloudChannel, AgentProtocol, CredentialRotationHandler.CredentialPersister,
 * ScheduledExecutorService, Object)}
 * once for it, which registers the request handlers on that connection's router and points the lifetime objects at
 * that connection. A {@code credential.rotate} is persisted through the session that owns the connection, never
 * through the store directly, because that session is the one owner of the current credential.
 * <p>
 * <b>Threads.</b> The player-link handler of a module runs on one daemon thread, {@code UltiTools-CloudLinks}; the
 * create and handler deadlines run on a second, {@code UltiTools-CloudLinks-Timer}. Both stop in {@link #shutdown()}.
 * The file and {@code server.properties} handlers do blocking disk I/O, so each connection gets one
 * {@link SerialRequestWorker} ({@code UltiTools-CloudFiles}, daemon, bounded queue, overflow answered
 * {@code rate_limited}) that runs them in arrival order (file transfers included, whose idle ones the agent thread
 * ends); heartbeats, acks and every other request never wait behind a
 * slow listing. The worker closes with its connection (on close, on the next connection, and in {@link #shutdown()}).
 * The router dispatches every other request on the agent thread, which is never the server thread; the handlers that
 * call the Bukkit API hand that work to the server thread through {@link Bindings#mainThread}.
 * <p>
 * <b>Registered request types</b> (each only when its port is bound; {@link Bindings#forPlugin} binds every one):
 * {@code command.execute} (22-09), {@code server.power} (22-10), {@code player.action} (22-11), {@code files.*} and
 * {@code properties.*} (22-14), {@code config.*} (22-15), {@code module.request} (22-16), and
 * {@code player.link.created/completed/expired} and {@code credential.rotate} (22-17), {@code watch.set} and
 * {@code history.request} (contract 2.3.0), {@code players.search}, {@code players.get}, {@code bans.*},
 * {@code world.settings.get}, {@code world.settings.update}, {@code world.save}, {@code command.complete},
 * {@code server.info} and {@code server.scan} (contract 2.4.0), and {@code schedule.*} (contract 2.5.0).
 * <p>
 * <b>Capabilities.</b> {@link AgentCapabilities} decides the hello list and the router's per-request switch check
 * (S-65, S-66). A {@code module.request} is also filtered by the module capabilities the gateway accepted: a request
 * for a module whose {@code modules:<id>@<X.Y.Z>} name was not accepted is answered {@code capability_not_accepted}
 * (contract SEMANTICS 8) and never reaches the module.
 * <p>
 * <b>Outbound (plan 22-22).</b> One {@link AgentOutboundFeeds} lives as long as the plugin is enabled. On every
 * established connection it gets the live channel; the connection's agent scheduler then runs its once-a-second send
 * (log lines) until the close, and a main-thread task every 20 ticks, started when the server is linked, samples TPS,
 * CPU and the server state and advances the telemetry cadence. {@code snapshot.request} is registered on every
 * connection. A {@code /ul reload} that changes an operator setting sends {@code settings.changed} once
 * ({@link #onReload()}).
 * <p>
 * <b>Shutdown (22-23 shutdown-window round).</b> Every connection's router and file worker share one
 * {@link ShutdownGate} built from {@link Bindings#shutdown}: from the first step of {@code UltiTools#onDisable} every
 * state-changing request is answered with its shutting-down failure and runs nothing, and a change already running
 * holds the gate's permit until it is answered, so {@code onDisable} closes the action log only after it.
 *
 * @since 6.3.1
 */
@ApiStatus.Internal
public final class CloudFeatures {

    /** The name of the thread the module's player-link handler runs on. */
    static final String HANDLER_THREAD_NAME = "UltiTools-CloudLinks";

    private static final String PANEL_ACTOR = "panel";
    private static final String MODULE_REQUEST = "module.request";
    private static final String MODULE_PREFIX = "modules:";

    /** How often the agent thread sends the buffered log lines (contract: every second, or when a batch is full). */
    static final long SEND_PERIOD_MS = 1000L;

    private static final String SETTINGS_CHANGED = "settings.changed";
    private static final String TELEMETRY = "telemetry";
    /** Inside the framework's state directory, which the panel's file manager refuses as a whole. */
    private static final String HISTORY_DIRECTORY = "history";

    private static volatile CloudFeatures installed;

    private final Bindings bindings;
    private final AgentCapabilities capabilities;
    private final ModuleCapabilities.WarningTracker moduleWarnings = new ModuleCapabilities.WarningTracker();
    private final AgentProtocol.OverflowWarnings overflowWarnings = new AgentProtocol.OverflowWarnings();
    private final AgentSettings settings;
    private final ExecutorService handlerThread;
    private final ScheduledExecutorService timers;
    private final SessionDedupeLedger ledger;
    private final PlayerLinkChannel playerLinkChannel;
    private final CloudPlayerLinks playerLinks;

    /** The protocol of the connection the lifetime objects currently use, or {@code null}. */
    private volatile AgentProtocol protocol;

    /** The file-request worker of the current connection, or {@code null}. */
    private volatile SerialRequestWorker fileWorker;

    private final AgentOutboundFeeds outbound;

    /** Lives as long as the plugin is enabled, so a reconnect keeps its index; {@code null} when not bound. */
    private final PlayerDirectory playerDirectory;

    /** Shared by every connection, so at most one completion is on the server thread; {@code null} when not bound. */
    private final CommandCompletionHandler commandCompletion;
    /** One for every connection, because its answer does not change while the server runs. */
    private final ServerInfoHandler serverInfo;
    /** One for every connection, so requests share a running scan; {@code null} when not bound. */
    private final ServerScanHandler serverScan;

    /** Cancels the main-thread sampling task, or {@code null} before the server is linked. Guarded by {@code this}. */
    private Runnable mainTimerCancel;

    private CloudFeatures(Bindings bindings) {
        this.bindings = Objects.requireNonNull(bindings, "bindings");
        this.handlerThread = Executors.newSingleThreadExecutor(daemon(HANDLER_THREAD_NAME));
        this.timers = Executors.newSingleThreadScheduledExecutor(daemon(HANDLER_THREAD_NAME + "-Timer"));
        this.ledger = new SessionDedupeLedger(() -> CloudSession.current().ledgerTarget());
        this.playerLinkChannel = new PlayerLinkChannel(this::liveChannel, ledger, bindings.onlineMode,
                this::gatewayClockOffsetMillis, timers, handlerThread, bindings.shutdown);
        this.playerLinks = new CloudPlayerLinks(playerLinkChannel);
        this.capabilities = new AgentCapabilities(bindings.switches, bindings.errorReporting, this::moduleNames,
                this::available);
        this.settings = new AgentSettings(bindings.powerEnabled);
        // Never resolved here: UltiTools#onEnable starts the features before it creates the monitor (22-22 fix).
        this.outbound = new AgentOutboundFeeds(bindings.monitor, () -> capabilities.enabled(TELEMETRY),
                () -> capabilities.enabled("logs"), () -> capabilities.enabled("errors"),
                bindings.errors == null ? () -> null : bindings.errors, bindings.clock, bindings.mainThread,
                this::recordSnapshotRead, live -> gatewayAccepted(live, AgentCapabilities.TELEMETRY_PERFORMANCE));
        this.playerDirectory = bindings.levelDirectory == null || bindings.mainThread == null ? null
                : new PlayerDirectory(new PlayerFiles(bindings.levelDirectory), bindings.mainThread,
                        bindings.listeners, () -> bindings.switches.test(Capability.MONITORING));
        this.commandCompletion = bindings.commands == null || bindings.mainThread == null ? null
                : new CommandCompletionHandler(bindings.commands, () -> bindings.switches.test(Capability.COMMANDS),
                        bindings.mainThread, timers);
        this.serverInfo = new ServerInfoHandler(() -> bindings.switches.test(Capability.MONITORING));
        outbound.pluginDetailsAccepted(live -> gatewayAccepted(live, AgentCapabilities.TELEMETRY_PLUGIN_DETAILS));
        this.serverScan = bindings.everyTick == null ? null : new ServerScanHandler(bindings.everyTick,
                () -> bindings.switches.test(Capability.MONITORING), timers, Bukkit::getWorlds, bindings.clock,
                System::nanoTime);
    }

    /**
     * Creates the features of the enabling plugin and makes them the ones every new connection registers. Called once
     * per enable, before any module loads, so a module can set its player-link handler while it enables.
     *
     * @param plugin the enabling framework plugin
     * @return the features, until {@link #shutdown()}
     */
    public static CloudFeatures start(UltiTools plugin) {
        CloudFeatures features = new CloudFeatures(Bindings.forPlugin(Objects.requireNonNull(plugin, "plugin")));
        features.playerLinkChannel.beginServerStartup();
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void onServerLoad(ServerLoadEvent ignored) {
                features.outbound.serverLoaded();
                features.playerLinkChannel.completeServerStartup();
            }
        }, plugin);
        installed = features;
        return features;
    }

    /**
     * @param bindings the ports the handlers are built from
     * @return new features, installed for every later connection
     */
    static CloudFeatures start(Bindings bindings) {
        CloudFeatures features = new CloudFeatures(bindings);
        installed = features;
        return features;
    }

    /** @return the features new connections register, or {@code null} before the plugin enabled or after it stopped */
    static CloudFeatures installed() {
        return installed;
    }

    /** Creates the startup collector, preserving early reports only for an existing cloud link. */
    public static ErrorReportCollector newErrorReportCollector() {
        CloudSession.current().primeErrorReportScope();
        return new ErrorReportCollector(() -> CloudSession.current().errorReportScope());
    }

    /**
     * The server is linked: the local history is recorded from now on, connected or not. Returns at once; the files
     * are read on the history thread.
     *
     * @param serverId the linked server's id
     */
    void linked(String serverId) {
        outbound.historyOpened(historyDirectory("It is kept in memory only."), serverId);
        try {
            startMainTimer();
        } catch (RuntimeException failure) {
            // The next connection starts the timer again; recording must not make a login fail.
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: the per-minute history starts with the next connection ("
                    + failure.getClass().getSimpleName() + ").");
        }
    }

    /** The credential was rejected: recording stops, and the files stay for a new link to the same server. */
    void credentialRejected() {
        outbound.historyStopped();
    }

    /** The link was removed on this server: the local history is deleted. */
    void unlinked() {
        outbound.historyDiscarded(historyDirectory("Its files could not be deleted."));
    }

    /** @return where the history files live, or {@code null} after a warning that ends with {@code consequence} */
    private static Path historyDirectory(String consequence) {
        try {
            return CredentialStore.stateDirectory().resolve(HISTORY_DIRECTORY);
        } catch (RuntimeException failure) {
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: the local history has nowhere to live ("
                    + failure.getMessage() + "). " + consequence);
            return null;
        }
    }

    /**
     * Records one player join or leave in the local history while the {@code player-events} switch is on.
     *
     * @param type    {@code player.join} or {@code player.leave}
     * @param payload the event's payload
     */
    void recordPlayer(String type, JsonObject payload) {
        if (capabilities.enabled("events:players")) {
            outbound.recordPlayer(type, payload);
        }
    }

    /** @return the player-link API; the same object for the whole enabled lifetime, never {@code null} */
    public CloudPlayerLinks playerLinks() {
        return playerLinks;
    }

    /**
     * Stops the player-link threads and answers every pending create as not connected. New connections no longer
     * register these features. Waits only for the last write of the local history, for a bounded time.
     */
    public void shutdown() {
        if (installed == this) {
            installed = null;
        }
        protocol = null;
        SerialRequestWorker worker = fileWorker;
        fileWorker = null;
        if (worker != null) {
            worker.close();
        }
        playerLinkChannel.onChannelClosed();
        if (serverScan != null) {
            serverScan.shutdown();
        }
        handlerThread.shutdown();
        timers.shutdown();
        Runnable cancel;
        synchronized (this) {
            cancel = mainTimerCancel;
            mainTimerCancel = null;
        }
        if (cancel != null) {
            cancel.run();
        }
        outbound.shutdown();
        if (playerDirectory != null) {
            playerDirectory.shutdown();
        }
        if (commandCompletion != null) {
            commandCompletion.shutdown();
        }
    }

    /**
     * Registers the inbound handlers on one connection's router and points the lifetime objects at that connection.
     * Called by {@link CloudSession} once for each upgraded socket, before its {@code hello}.
     *
     * @param router   the connection's router
     * @param channel  the connection's live channel (open between welcome and close)
     * @param protocol the connection's protocol layer
     * @param rotation persists a {@code credential.rotate} through the session that owns this connection
     * @param agent    the connection's agent scheduler: sends outbound feeds and observes capability changes
     * @param errorReportScope the cloud link permitted to drain error reports through this socket
     */
    void register(AgentMessageRouter router, CloudChannel channel, final AgentProtocol protocol,
                  CredentialRotationHandler.CredentialPersister rotation, final ScheduledExecutorService agent,
                  Object errorReportScope) {
        Objects.requireNonNull(router, "router");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(protocol, "protocol");
        Objects.requireNonNull(rotation, "rotation");
        Objects.requireNonNull(agent, "agent");
        protocol.shareOverflowWarnings(overflowWarnings);
        this.protocol = protocol;
        // The shutdown gate first (22-23 shutdown-window round): every state-changing request on this connection asks
        // the one signal bindings.shutdown -- the router before the switch gate, the file worker again when it runs a
        // queued write -- and the command handler reads the same flag through bindings.disabling.
        ShutdownGate shutdown = new ShutdownGate(bindings.shutdown, ledger);
        router.onShutdown(shutdown);
        final SerialRequestWorker worker = new SerialRequestWorker(bindings.fileQueueCapacity, shutdown);
        SerialRequestWorker previous = fileWorker;
        fileWorker = worker;
        if (previous != null) {
            previous.close();
        }
        router.onSwitchRefusal(this::recordSwitchRefusal);
        registerCommands(router);
        registerPower(router);
        registerPlayerActions(router);
        registerBans(router);
        registerWorldSettings(router);
        registerAll(router, RemoteRequestHandlers.FILE_TYPES, bindings.files, worker);
        final RemoteFileTransfers transfers = registerTransfers(router, worker);
        registerAll(router, RemoteRequestHandlers.PROPERTY_TYPES, bindings.properties, worker);
        registerAll(router, PendingChangesHandler.TYPES,
                () -> bindings.pendingChanges == null ? null : bindings.pendingChanges.apply(shutdown), worker);
        registerAll(router, ScheduleRequestHandler.TYPES, this::scheduleRequests, worker);
        registerConfig(router);
        registerModules(router, protocol, agent);
        router.register("credential.rotate", new CredentialRotationHandler(rotation));
        playerLinkChannel.register(router);
        registerSnapshots(router);
        router.register("watch.set", outbound.watchRequests());
        registerHistory(router, protocol);
        if (playerDirectory != null) {
            router.register(PlayerDirectory.SEARCH, playerDirectory);
            router.register(PlayerDirectory.GET, playerDirectory);
        }
        router.register(ServerInfoHandler.TYPE, serverInfo);
        if (serverScan != null) {
            router.register(ServerScanHandler.TYPE, serverScan);
        }
        // The protocol layer consumes inbound error frames itself; the link channel hears them as reply listener.
        protocol.addReplyListener(playerLinkChannel::onErrorReply);
        protocol.addLifecycleListener(new AgentProtocol.Listener() {
            private ScheduledFuture<?> sending;
            private ScheduledFuture<?> observing;
            private ScheduledFuture<?> expiring;
            private Set<String> previouslyObservedChange;

            @Override
            public void established(CloudChannel live) {
                if (CloudFeatures.this.protocol != protocol) {
                    return;
                }
                if (protocol.capabilitiesChangedSinceHello()) {
                    // A reload between the hello and the welcome changed the set: this welcome answered the old one.
                    reconnectForNewCapabilities(protocol);
                    return;
                }
                Set<String> accepted = protocol.acceptedCapabilities();
                if (accepted.contains(AgentCapabilities.ON_DEMAND)) {
                    outbound.establishedOnDemand(live, agent, accepted.contains("errors"), errorReportScope,
                            (type, payload, ts) -> capabilities.enabled("events:players")
                                    && protocol.sendAt(type, payload, ts));
                } else {
                    outbound.established(live, agent, accepted.contains("logs"), accepted.contains("errors"),
                            errorReportScope);
                }
                reportSettingsIfChanged(live);
                startMainTimer();
                try {
                    sending = agent.scheduleAtFixedRate(() -> outbound.agentSecond(live),
                            SEND_PERIOD_MS, SEND_PERIOD_MS, TimeUnit.MILLISECONDS);
                    observing = agent.scheduleWithFixedDelay(this::observeCapabilities,
                            bindings.capabilityCheckMillis, bindings.capabilityCheckMillis, TimeUnit.MILLISECONDS);
                    if (transfers != null) {
                        expiring = agent.scheduleWithFixedDelay(transfers::expire,
                                SEND_PERIOD_MS, SEND_PERIOD_MS, TimeUnit.MILLISECONDS);
                    }
                } catch (RejectedExecutionException stopping) {
                    cancelAgentTasks();
                }
            }

            private void observeCapabilities() {
                if (CloudFeatures.this.protocol != protocol || !protocol.isEstablished()) {
                    return;
                }
                Set<String> changed = protocol.changedCapabilitiesSinceHello();
                if (changed != null && changed.equals(previouslyObservedChange)) {
                    reconnectForNewCapabilities(protocol);
                }
                previouslyObservedChange = changed;
            }

            @Override
            public void acknowledged(List<String> ids) {
                outbound.acknowledged(ids);
            }

            @Override
            public void closed() {
                worker.close();
                cancelAgentTasks();
                outbound.closed(channel);
                if (CloudFeatures.this.protocol == protocol) {
                    playerLinkChannel.onChannelClosed();
                }
            }

            private void cancelAgentTasks() {
                if (sending != null) {
                    sending.cancel(false);
                    sending = null;
                }
                if (observing != null) {
                    observing.cancel(false);
                    observing = null;
                }
                if (expiring != null) {
                    expiring.cancel(false);
                    expiring = null;
                }
            }
        });
    }

    /**
     * Registers {@code snapshot.request} on every connection; the telemetry behind it is looked up per request. While
     * it is unavailable the hello does not declare {@code telemetry} and the router refuses the request before it
     * gets here ({@link #available(String)}); the warning says why, once per connection.
     */
    private void registerSnapshots(AgentMessageRouter router) {
        if (bindings.switches.test(Capability.MONITORING) && !outbound.telemetryAvailable()) {
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: telemetry is switched on, but the server monitor is not "
                    + "available; this connection does not declare telemetry.");
        }
        router.register(AgentOutboundFeeds.SNAPSHOT_REQUEST, new CloudRequestHandler() {
            @Override
            public void handle(CloudRequest request, CloudChannel reply) {
                CloudRequestHandler snapshots = outbound.snapshotRequests();
                if (snapshots == null) {
                    JsonObject details = new JsonObject();
                    details.addProperty("capability", TELEMETRY);
                    reply.replyError(request.id(), "error", "capability_not_accepted",
                            "This capability is not available on this server.", details);
                    return;
                }
                snapshots.handle(request, reply);
            }
        });
    }

    /**
     * Registers {@code history.request}. Each kind also needs the capability its live data needs; the router has
     * already checked {@code on-demand}. Served pages are not recorded in the action log: the same data was uploaded
     * continuously before without an entry.
     */
    private void registerHistory(AgentMessageRouter router, AgentProtocol connection) {
        CloudRequestHandler pages = outbound.historyRequests();
        router.register("history.request", (request, reply) -> {
            String capability = AgentOutboundFeeds.historyCapability(request);
            boolean enabled = capabilities.enabled(capability);
            if (enabled && connection.acceptedCapabilities().contains(capability)) {
                pages.handle(request, reply);
                return;
            }
            String message = capabilities.refusal(capability);
            if (enabled) {
                message = "UltiCloud did not accept this capability at the handshake.";
            } else {
                recordSwitchRefusal(request, capability, message);
            }
            JsonObject details = new JsonObject();
            details.addProperty("capability", capability);
            reply.replyError(request.id(), "error", "capability_not_accepted", message, details);
        });
    }

    /** @return whether the feature behind a contract capability can run now (only telemetry can be missing) */
    private boolean available(String contractCapability) {
        return !TELEMETRY.equals(contractCapability) || outbound.telemetryAvailable();
    }

    /**
     * Keeps TPS and the local history running until {@link #shutdown()}. Only the panel snapshots pause between
     * connections.
     */
    private void startMainTimer() {
        if (bindings.mainTimer == null) {
            return;
        }
        synchronized (this) {
            if (mainTimerCancel != null || installed != this) {
                return;
            }
            mainTimerCancel = bindings.mainTimer.apply(outbound::mainThreadSecond);
            if (bindings.tickEnds != null) {
                bindings.tickEnds.accept(outbound::tickEnded);
            }
        }
    }

    /**
     * Sends one {@code player.command} carrying only the command's normalised name (D-20), while a connection is
     * established and the {@code events:commands} switch is on; never buffered (D-14).
     *
     * @param commandLine the command line as the player typed it
     */
    void sendPlayerCommand(String commandLine) {
        if (!capabilities.enabled("events:commands") || !outbound.wantsPlayerCommands()) {
            return;
        }
        CloudChannel channel = liveChannel();
        if (channel == null || !channel.isOpen()) {
            return;
        }
        JsonObject payload = AgentOutboundFeeds.playerCommandPayload(commandLine);
        if (payload == null) {
            PanelConnectionLog.log(Level.FINE, "UltiCloud: a player command whose name the contract cannot carry "
                    + "was not reported.");
            return;
        }
        channel.send("player.command", payload);
    }

    /** @return the hello list and the per-request switch check of every connection */
    AgentCapabilities capabilities() {
        return capabilities;
    }

    /**
     * The hello's operator settings ({@code powerActionsEnabled}), remembered as reported so a later reload reports
     * only a change ({@code settings.changed}, plan 22-22).
     *
     * @return the settings the next hello carries
     */
    JsonObject helloSettings() {
        synchronized (settings) {
            JsonObject current = settings.helloSettings();
            settings.markReported(current);
            return current;
        }
    }

    /**
     * Reports a changed operator setting on the open connection (plan 22-22, S-53): called by {@code /ul reload} after
     * the framework configuration was read again. Exactly one {@code settings.changed { powerActionsEnabled }} is sent
     * when the value differs from the last one the panel was told (by a hello or an earlier {@code settings.changed});
     * nothing when it is unchanged or no connection is established, in which case the next hello carries the value.
     * <p>
     * A reload that adds or removes a declared capability (an operator switch) closes the connection normally (1000)
     * instead, and the connection reconnects after its normal short backoff: capabilities are negotiated only at the
     * handshake (backend decision k), so the new hello declares the new set and carries the settings; no
     * {@code settings.changed} is sent then. A change made while the hello waits for its welcome is caught when the
     * welcome arrives. Reads the configuration only; never writes an operator file (D-31).
     */
    public void onReload() {
        outbound.reloadLogCapture();
        AgentProtocol current = protocol;
        if (current != null && current.isEstablished() && current.capabilitiesChangedSinceHello()) {
            reconnectForNewCapabilities(current);
            return;
        }
        reportSettingsIfChanged(liveChannel());
    }

    private static void reconnectForNewCapabilities(AgentProtocol connection) {
        PanelConnectionLog.log(Level.INFO, "UltiCloud: the capabilities this server offers changed; "
                + "reconnecting so UltiCloud sees the new set.");
        connection.reconnectForNewHello("capabilities changed");
    }

    /**
     * The comparison and the mark happen under one monitor, with the hello's own mark, so a reload racing a hello can
     * neither repeat a value nor lose one. Also run when a connection is established, which reports a change made
     * between its hello and its welcome.
     */
    private void reportSettingsIfChanged(CloudChannel channel) {
        if (channel == null || !channel.isOpen()) {
            return;
        }
        synchronized (settings) {
            JsonObject changed = settings.changedSinceLastReport();
            if (changed != null && channel.send(SETTINGS_CHANGED, changed)) {
                settings.markReported(changed);
            }
        }
    }

    /** @return the operator settings reporter shared by every connection */
    AgentSettings settings() {
        return settings;
    }

    private void registerCommands(AgentMessageRouter router) {
        if (bindings.commands == null || bindings.mainThread == null || bindings.disabling == null) {
            return;
        }
        CommandExecutionManager manager = bindings.commands.get();
        if (manager != null) {
            router.register("command.execute",
                    new RemoteCommandHandler(manager, ledger, bindings.mainThread, bindings.disabling,
                            outbound::recordCommand,
                            live -> gatewayAccepted(live, AgentCapabilities.COMMANDS_FORMATTED)));
            router.register(CommandCompletionHandler.TYPE, commandCompletion);
        }
    }

    private void registerPower(AgentMessageRouter router) {
        if (bindings.power == null) {
            return;
        }
        router.register("server.power", new PowerActionHandler(ledger, bindings.powerEnabled, bindings.power.get(),
                this::persistBeforeShutdown, this::recordAction));
    }

    private void registerPlayerActions(AgentMessageRouter router) {
        if (bindings.mainThread == null) {
            return;
        }
        router.register(PlayerActionHandler.TYPE, new PlayerActionHandler(bindings.mainThread,
                new PlayerActionHandler.ActionAudit() {
                    @Override
                    public void allowed(String action, String player) {
                        recordAction(RemoteActionLog.Entry.allowed(Capability.PLAYER_ACTIONS,
                                PlayerActionHandler.TYPE + "." + action, player, PANEL_ACTOR));
                    }

                    @Override
                    public void denied(String action, String player, String reason) {
                        recordAction(RemoteActionLog.Entry.denied(Capability.PLAYER_ACTIONS,
                                PlayerActionHandler.TYPE + "." + action, player, PANEL_ACTOR, reason));
                    }

                    @Override
                    public void unknown(String action, String player, String reason) {
                        recordAction(RemoteActionLog.Entry.unknown(Capability.PLAYER_ACTIONS,
                                PlayerActionHandler.TYPE + "." + action, player, PANEL_ACTOR, reason));
                    }
                }, timers));
    }

    private void registerBans(AgentMessageRouter router) {
        if (bindings.mainThread == null) {
            return;
        }
        BansHandler bans = new BansHandler(bindings.mainThread, bindings.banFile, bindings.switches,
                this::recordAction, bindings.clock);
        for (String type : List.of(BansHandler.LIST, BansHandler.ADD, BansHandler.REMOVE)) {
            router.register(type, bans);
        }
    }

    private void registerWorldSettings(AgentMessageRouter router) {
        if (bindings.mainThread == null) {
            return;
        }
        WorldSettingsHandler worlds = new WorldSettingsHandler(bindings.mainThread, bindings.switches,
                this::recordAction, timers);
        router.register(WorldSettingsHandler.GET, worlds);
        router.register(WorldSettingsHandler.UPDATE, worlds);
        router.register(WorldSettingsHandler.SAVE, worlds);
    }

    private static void registerAll(AgentMessageRouter router, List<String> types,
                                    Supplier<CloudRequestHandler> factory, SerialRequestWorker worker) {
        if (factory == null) {
            return;
        }
        CloudRequestHandler handler = factory.get();
        if (handler == null) {
            return;
        }
        CloudRequestHandler offThread = worker.wrap(handler);
        for (String type : types) {
            router.register(type, offThread);
        }
    }

    /**
     * Registers the file transfers. The time a request arrived is taken on the agent thread, before it waits for the
     * worker; closing the worker ends every transfer of the connection.
     */
    private RemoteFileTransfers registerTransfers(AgentMessageRouter router, SerialRequestWorker worker) {
        RemoteFileTransfers transfers = bindings.transfers == null ? null : bindings.transfers.get();
        if (transfers == null) {
            return null;
        }
        worker.onClose(transfers::close);
        CloudRequestHandler offThread = worker.wrap(transfers);
        for (String type : RemoteRequestHandlers.TRANSFER_TYPES) {
            router.register(type, (request, reply) -> {
                transfers.arrived(request);
                offThread.handle(request, reply);
            });
        }
        return transfers;
    }

    private CloudRequestHandler scheduleRequests() {
        ScheduledTasks tasks = bindings.schedule == null ? null : bindings.schedule.get();
        return tasks == null || bindings.power == null ? null : new ScheduleRequestHandler(tasks, bindings.switches,
                bindings.power.get()::restartSupported, this::recordAction);
    }

    private void registerConfig(AgentMessageRouter router) {
        if (bindings.modules == null || bindings.configs == null || bindings.mainThread == null) {
            return;
        }
        ConfigManager configs = bindings.configs.get();
        File root = bindings.fileRoot.get();
        if (configs != null && root != null) {
            new RemoteConfigHandler(bindings.modules, configs, bindings.mainThread,
                    root, this::recordAction).register(router);
        }
    }

    private void registerModules(AgentMessageRouter router, final AgentProtocol connection, Executor agent) {
        if (bindings.responders == null) {
            return;
        }
        PanelResponderRegistry registry = bindings.responders.get();
        if (registry == null) {
            return;
        }
        final ModuleRequestHandler modules = new ModuleRequestHandler(registry, bindings.shutdown, agent);
        router.register(MODULE_REQUEST, new CloudRequestHandler() {
            @Override
            public void handle(CloudRequest request, CloudChannel reply) {
                String module = moduleOf(request.payload());
                if (module != null && !accepted(connection.acceptedCapabilities(), module)) {
                    JsonObject details = new JsonObject();
                    details.addProperty("capability", MODULE_PREFIX + module);
                    reply.replyError(request.id(), "error", "capability_not_accepted",
                            "UltiCloud did not accept this module at the handshake.", details);
                    return;
                }
                modules.handle(request, reply);
            }
        });
    }

    private static String moduleOf(JsonObject payload) {
        JsonElement module = payload == null ? null : payload.get("module");
        return module != null && module.isJsonPrimitive() && module.getAsJsonPrimitive().isString()
                ? module.getAsString() : null;
    }

    private static boolean accepted(Set<String> acceptedCapabilities, String module) {
        String prefix = MODULE_PREFIX + module + "@";
        for (String name : acceptedCapabilities) {
            if (name.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private List<String> moduleNames() {
        if (bindings.responders == null || bindings.moduleVersion == null) {
            return Collections.emptyList();
        }
        PanelResponderRegistry registry = bindings.responders.get();
        return registry == null ? Collections.<String>emptyList()
                : moduleWarnings.names(registry, bindings.moduleVersion, bindings.externalVersions.get());
    }

    /** The power handler's pre-shutdown hook: the outbox and the ids reach the disk before the server stops. */
    private void persistBeforeShutdown() {
        synchronized (ledger) {
            try {
                ledger.persistNow();
            } catch (IOException failure) {
                PanelConnectionLog.log(Level.WARNING, "UltiCloud: the reliable delivery state could not be saved "
                        + "before the power action; buffered player join/leave events may be lost.");
            }
        }
    }

    /**
     * Records a request the capability gate refused as exactly one DENIED entry (maintainers/features
     * {@code ultitools.remote.file-refusal-audit}, as 6.3.0 did): the switch that decides the capability, the request
     * type as action, its {@code command} or {@code path} as target when it carries one (the type otherwise), the
     * panel as actor and the refusal sentence naming the configuration key as reason. A capability no
     * {@link Capability} switch decides records nothing. Writes only the action log, never an operator file.
     */
    private void recordSwitchRefusal(CloudRequest request, String capability, String message) {
        Capability decidedBy = AgentCapabilities.switchFor(capability);
        if (decidedBy == null) {
            return;
        }
        recordAction(RemoteActionLog.Entry.denied(decidedBy, request.type(), refusalTarget(request), PANEL_ACTOR,
                message));
    }

    private static String refusalTarget(CloudRequest request) {
        JsonObject payload = request.payload();
        for (String field : new String[] {"command", "path"}) {
            JsonElement value = payload.get(field);
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                return value.getAsString();
            }
        }
        return request.type();
    }

    /**
     * Records a served snapshot read while read auditing is open; during disable the production
     * main-thread hand-off drops new snapshot requests unanswered before this callback is reached.
     */
    private void recordSnapshotRead(List<String> targets) {
        if (bindings.disabling == null || !bindings.disabling.getAsBoolean()) {
            recordAction(RemoteActionLog.Entry.allowed(Capability.MONITORING, AgentOutboundFeeds.SNAPSHOT_REQUEST,
                    String.join(",", targets), PANEL_ACTOR));
        }
    }

    /** One action-log entry; a failing log never reaches the handler, so the request still gets its reply. */
    private void recordAction(RemoteActionLog.Entry entry) {
        Consumer<RemoteActionLog.Entry> log = bindings.actionLog;
        if (log == null) {
            return;
        }
        try {
            log.accept(entry);
        } catch (RuntimeException failure) {
            PanelConnectionLog.log(Level.WARNING, "UltiCloud: a remote action could not be written to the action "
                    + "log (" + failure.getClass().getSimpleName() + ").");
        }
    }

    /** @return the ledger every handler of every connection shares */
    DedupeLedger ledger() {
        return ledger;
    }

    /** Reads the length of each tick, which Paper measures from its start to the end of its work, without the sleep. */
    private record TickListener(DoubleConsumer ticks) implements Listener {
        @EventHandler(priority = EventPriority.MONITOR)
        public void onTickEnd(ServerTickEndEvent event) {
            ticks.accept(event.getTickDuration());
        }
    }

    /** @return the bindings these features were built from */
    Bindings bindings() {
        return bindings;
    }

    /** @return whether {@code channel} belongs to the current connection and its gateway accepted {@code capability} */
    boolean gatewayAccepted(CloudChannel channel, String capability) {
        AgentProtocol current = protocol;
        return current != null && current.channel() == channel && current.acceptedCapabilities().contains(capability);
    }

    private CloudChannel liveChannel() {
        AgentProtocol current = protocol;
        return current == null ? null : current.channel();
    }

    private long gatewayClockOffsetMillis() {
        AgentProtocol current = protocol;
        return current == null ? 0L : current.gatewayClockOffsetMillis();
    }

    private static java.util.concurrent.ThreadFactory daemon(final String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * The ports the inbound handlers are built from. {@link #forPlugin(UltiTools)} binds every one of them to the
     * running server; a test binds only those it exercises.
     */
    static final class Bindings {
        /** This server's online-mode setting, for {@code player.link.create}. */
        BooleanSupplier onlineMode = () -> false;
        /** Whether an operator switch is on now; read for every hello and every request. */
        Predicate<Capability> switches = Capability::isEnabled;
        /** Whether {@value AgentCapabilities#ERROR_REPORTING_KEY} is on now. */
        BooleanSupplier errorReporting = Bindings::errorReportingEnabled;
        /** The {@code power-actions} switch, read on every {@code server.power}. */
        BooleanSupplier powerEnabled = Capability.POWER_ACTIONS::isEnabled;
        /** The command manager of {@code command.execute}. */
        Supplier<CommandExecutionManager> commands;
        /** Runs Bukkit work on the server thread, in submission order. */
        Executor mainThread;
        /** Where the server saves its player ban list: a fixed name in its working directory. */
        Path banFile = Path.of("banned-players.json");
        /** The main world's folder, which holds the player files; {@code null} serves no player directory. */
        Supplier<Path> levelDirectory;
        /** Registers a listener with the server. */
        Consumer<Listener> listeners = listener -> { };
        /** Whether the plugin is being disabled. */
        BooleanSupplier disabling;
        /**
         * The shutdown signal every state-changing request asks ({@link ShutdownGate}); never refuses unless bound.
         * {@link #forPlugin} binds it to the flag {@link #disabling} reads.
         */
        ShutdownGate.Signal shutdown = ShutdownGate.Signal.OPEN;
        /** The stop and restart of {@code server.power}. */
        Supplier<PowerActionHandler.PowerExecutor> power;
        /** The scheduled tasks of {@code schedule.*}. */
        Supplier<ScheduledTasks> schedule;
        /** Receives every action-log entry the remote surface records (commands excepted: their manager records them). */
        Consumer<RemoteActionLog.Entry> actionLog;
        /** How many requests the serial worker may queue behind the running one (then {@code rate_limited}). */
        int fileQueueCapacity = SerialRequestWorker.DEFAULT_CAPACITY;
        /** The handler of {@code files.*}. */
        Supplier<CloudRequestHandler> files;
        /** The transfers of one connection ({@code files:transfer}). */
        Supplier<RemoteFileTransfers> transfers;
        Supplier<File> fileRoot;
        /** The handler of {@code properties.*}. */
        Supplier<CloudRequestHandler> properties;
        /** The pending-change handler, sharing the connection's shutdown permit. */
        Function<ShutdownGate, CloudRequestHandler> pendingChanges;
        /** The loaded modules whose configuration {@code config.*} serves. */
        Supplier<List<UltiToolsPlugin>> modules;
        /** The configuration manager of {@code config.*}. */
        Supplier<ConfigManager> configs;
        /** The registry {@code module.request} is answered from. */
        Supplier<PanelResponderRegistry> responders;
        /** A loaded module's {@code plugin.yml} version by module name, for its capability name. */
        Function<String, String> moduleVersion;
        Supplier<Map<?, ?>> externalVersions = Map::of;
        long capabilityCheckMillis = 5_000L;
        /** The collector the {@code error.report} frames are drained from; {@code null} sends none. */
        Supplier<com.ultikits.ultitools.manager.ErrorReportCollector> errors;
        /**
         * The server sampler of the telemetry, read at first use and never by {@link CloudFeatures#start}: the plugin
         * creates it after the features start. {@code null}, or a supplier of {@code null}, sends no telemetry and
         * keeps {@code telemetry} out of the hello.
         */
        Supplier<ServerMonitorManager> monitor;
        /**
         * Starts a task on the server thread every 20 ticks and returns what cancels it; {@code null} starts none.
         * Ticks, not a wall-clock hop, so the TPS sample measures the server.
         */
        Function<Runnable, Runnable> mainTimer;
        /**
         * Hands the length of every later server tick, in milliseconds, to a consumer on the server thread until the
         * plugin is disabled; {@code null} measures no ticks.
         */
        Consumer<DoubleConsumer> tickEnds;
        /**
         * Runs a task on the server thread once a tick, also while an empty server is paused, and returns what stops
         * it; called from any thread. {@code null} serves no {@code server.scan}.
         */
        Function<Runnable, Runnable> everyTick;
        /** Epoch milliseconds for the telemetry cadence and the log rate bucket. */
        LongSupplier clock = System::currentTimeMillis;

        /** @return bindings with no server behind them: only the switches, the credential rotation and links */
        static Bindings forTesting() {
            Bindings bindings = new Bindings();
            File root = ServerRoot.workingDirectory();
            bindings.fileRoot = () -> root;
            return bindings;
        }

        /**
         * @param plugin the running framework plugin
         * @return every port bound to the running server
         */
        static Bindings forPlugin(final UltiTools plugin) {
            Bindings bindings = new Bindings();
            bindings.onlineMode = () -> Bukkit.getServer() != null && Bukkit.getOnlineMode();
            bindings.commands = plugin::getCommandExecutionManager;
            bindings.mainThread = runnable -> PluginInitiationUtils.runForPanel("UltiCloud request", 0L, runnable);
            bindings.levelDirectory = Platform::levelDirectory;
            bindings.listeners = listener -> Bukkit.getPluginManager().registerEvents(listener, plugin);
            bindings.disabling = () -> !PluginInitiationUtils.isAcceptingPanelMessages();
            bindings.shutdown = PluginInitiationUtils.PANEL_CHANGE_SIGNAL;
            bindings.monitor = plugin::getServerMonitorManager;
            bindings.errors = plugin::getErrorReportCollector;
            bindings.mainTimer = task -> {
                final TaskHandle started = PluginInitiationUtils.scheduleUnlessDisabling(
                        "UltiCloud telemetry", () -> FrameworkScheduling.scheduler().global().runRepeating(
                                Ticks.of(20), Ticks.of(20), handle -> task.run()));
                return () -> {
                    if (started != null) {
                        started.cancel();
                    }
                };
            };
            bindings.tickEnds = ticks -> bindings.mainThread.execute(() -> {
                if (plugin.isEnabled()) {
                    Bukkit.getPluginManager().registerEvents(new TickListener(ticks), plugin);
                }
            });
            bindings.everyTick = task -> {
                if (PluginInitiationUtils.isAcceptingPanelMessages()) {
                    try {
                        // Not the framework scheduler: Paper does not run its global tasks on a paused empty server.
                        return Bukkit.getScheduler().runTaskTimer(plugin, task, 1L, 1L)::cancel;
                    } catch (IllegalPluginAccessException disabledMeanwhile) {
                        PanelConnectionLog.log(Level.FINE, "UltiCloud: no scan starts while UltiTools is disabling.");
                    }
                }
                return () -> { };
            };
            bindings.power = BukkitPowerExecutor::create;
            bindings.schedule = plugin::getScheduledTasks;
            bindings.actionLog = entry -> {
                try {
                    RemoteActionLog log = plugin.getRemoteActionLog();
                    if (log != null) {
                        log.record(entry);
                    }
                } catch (RuntimeException failure) {
                    PanelConnectionLog.log(Level.WARNING, "UltiCloud: a remote action could not be written to "
                            + "the action log (" + failure.getClass().getSimpleName() + ").");
                }
            };
            bindings.files = () -> {
                var files = plugin.getFileOperationManager();
                return files == null ? null : RemoteRequestHandlers.files(files, files.serverRoot(), bindings.actionLog);
            };
            bindings.transfers = () -> {
                var files = plugin.getFileOperationManager();
                return files == null ? null : RemoteRequestHandlers.transfers(files, bindings.actionLog);
            };
            bindings.fileRoot = () -> {
                var files = plugin.getFileOperationManager();
                return files == null ? null : files.serverRoot();
            };
            bindings.properties = () -> plugin.getServerPropertiesManager() == null ? null
                    : RemoteRequestHandlers.properties(plugin.getServerPropertiesManager(), bindings.actionLog);
            bindings.pendingChanges = shutdown -> new PendingChangesHandler(PluginInstallUtils::pendingChanges,
                    () -> plugin.getModuleFileTransactions().startOutcomes(), shutdown, plugin::getLogger);
            bindings.modules = () -> {
                PluginManager modules = plugin.getPluginManager();
                return modules == null ? Collections.<UltiToolsPlugin>emptyList() : modules.getPluginList();
            };
            bindings.configs = plugin::getConfigManager;
            bindings.responders = plugin::getPanelResponderRegistry;
            bindings.moduleVersion = name -> {
                PluginManager modules = plugin.getPluginManager();
                if (modules != null) {
                    for (UltiToolsPlugin module : modules.getPluginList()) {
                        if (name.equals(module.getPluginName())) {
                            return module.getVersion();
                        }
                    }
                }
                return null;
            };
            bindings.externalVersions = () -> {
                var managers = plugin.getDependenceManagers();
                if (managers == null || managers.getContext() == null) {
                    return Map.of();
                }
                Object binding = managers.getContext().getBean("ultitools.internal.externalPluginVersions");
                return binding instanceof Supplier<?> versions && versions.get() instanceof Map<?, ?> snapshot
                        ? snapshot : Map.of();
            };
            return bindings;
        }

        private static boolean errorReportingEnabled() {
            try {
                UltiTools instance = UltiTools.getInstance();
                return instance == null || instance.getConfig().getBoolean(AgentCapabilities.ERROR_REPORTING_KEY, true);
            } catch (RuntimeException failure) {
                return true;
            }
        }
    }
}
