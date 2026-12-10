package com.ultikits.ultitools.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudPlayerLinks;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Carries the player-link protocol behind {@link CloudPlayerLinks}: it frames
 * {@code player.link.create}, correlates the answer by envelope id, delivers completions and
 * expiries to the single owner, and records completion results in the shared ledger.
 *
 * <p>Pending creates are keyed by the envelope id the channel reports for the frame it just sent.
 * A completion whose create is still pending without an answer waits for that answer so the module
 * sees the link before the completion; a completion that arrives after a restart, with no create
 * pending in this run, is delivered straight away.</p>
 *
 * <p>The gateway uses at-least-once delivery to the framework, not to handlers, within 24 hours of
 * completion ({@code deliver_until}). A completion not delivered within that window is discarded.
 * The framework attempts to record and persist the result under the completion's envelope id
 * before replying. Redelivery replays a retained receipt without calling the handler; replay after
 * restart requires that the receipt reached disk.</p>
 *
 * <p>Without a retained receipt, only a handler registered at delivery can be called. If none is
 * registered, the framework records and replies with a no-handler result. Once the gateway gets
 * that result, it stops redelivering, and a handler registered later does not get the completion.
 * If a handler does not answer in time, the framework sends no result and the gateway can retry
 * within the delivery window.</p>
 *
 * <p>During shutdown, the deadline timer can reject scheduling after the handler has done its work,
 * the worker can reject the result, or the receipt write can fail or not finish. In these cases the
 * handler can be called again after restart. Module handlers and external plugin handlers connected
 * via {@code UltiToolsAPI.connect} should deduplicate by
 * {@link CloudPlayerLinks.LinkCompletion#completionId()} so repeated calls add no side effects.
 * Keep the deduplication state across restarts for at least 24 hours.</p>
 *
 * <p>A new result prefers the live connection when it is sent, even if there is no handler:
 * the socket can be replaced while a completion is queued or while a handler is working. If no
 * connection is open, nothing is sent and any retained receipt can answer a redelivery.</p>
 */
final class PlayerLinkChannel implements CloudPlayerLinks.Transport {
    private static final Logger LOGGER = Logger.getLogger(PlayerLinkChannel.class.getName());

    /** How long the gateway may take to answer one create, or one handler to answer a completion. */
    static final long REQUEST_DEADLINE_MS = 30_000L;
    /** How long the handler may take before the framework stops waiting and sends no result. */
    static final long HANDLER_DEADLINE_MS = 30_000L;

    private static final Pattern LINK_URL = Pattern.compile(
            "^https:\\/\\/[^\\u0000- \\u007F/?#]{1,253}\\/link#ucl_[^\\u0000- \\u007F#]{1,200}$");
    private static final long MAX_CLOCK_VALUE = 8640000000000000L;

    private final Supplier<CloudChannel> channel;
    private final DedupeLedger ledger;
    private final BooleanSupplier onlineMode;
    private final LongSupplier gatewayClockOffsetMillis;
    private final ScheduledExecutorService timers;
    private final Executor handlerThread;
    private final ShutdownGate.Signal shutdown;

    private final Map<String, Pending> pendingCreates = new ConcurrentHashMap<>();
    private final Set<String> busyCompletions = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final AtomicReference<Owner> handler = new AtomicReference<>();
    private final List<Held> startupCompletions = new ArrayList<>();
    private boolean starting;

    /**
     * Binds the channel to one connection's suppliers and to the shared session ledger.
     * @param channel supplies the current connection, or null while none exists
     * @param ledger the shared session ledger and synchronization monitor
     * @param onlineMode reports this server's online-mode setting
     * @param gatewayClockOffsetMillis the gateway clock minus the framework clock, in milliseconds
     * @param timers schedules the create and handler deadlines
     * @param handlerThread runs the owning module's handler
     */
    PlayerLinkChannel(Supplier<CloudChannel> channel, DedupeLedger ledger, BooleanSupplier onlineMode,
                      LongSupplier gatewayClockOffsetMillis, ScheduledExecutorService timers, Executor handlerThread) {
        this(channel, ledger, onlineMode, gatewayClockOffsetMillis, timers, handlerThread, ShutdownGate.Signal.OPEN);
    }

    /**
     * @param channel supplies the current connection, or null while none exists
     * @param ledger the shared session ledger and synchronization monitor
     * @param onlineMode reports this server's online-mode setting
     * @param gatewayClockOffsetMillis the gateway clock minus the framework clock, in milliseconds
     * @param timers schedules the create and handler deadlines
     * @param handlerThread runs the owning module's handler
     * @param shutdown the shutdown signal ({@link ShutdownGate}): a completion is delivered only with a permit, which
     *                 is returned when the handler's work and the receipt end (22-23 second verification); refused, the
     *                 completion is left unanswered for redelivery after the next welcome
     */
    PlayerLinkChannel(Supplier<CloudChannel> channel, DedupeLedger ledger, BooleanSupplier onlineMode,
                      LongSupplier gatewayClockOffsetMillis, ScheduledExecutorService timers, Executor handlerThread,
                      ShutdownGate.Signal shutdown) {
        this.shutdown = Objects.requireNonNull(shutdown, "shutdown");
        this.channel = Objects.requireNonNull(channel, "channel");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.onlineMode = Objects.requireNonNull(onlineMode, "onlineMode");
        this.gatewayClockOffsetMillis = Objects.requireNonNull(gatewayClockOffsetMillis, "gatewayClockOffsetMillis");
        this.timers = Objects.requireNonNull(timers, "timers");
        this.handlerThread = Objects.requireNonNull(handlerThread, "handlerThread");
    }

    /** Defers unowned completions until Bukkit reports that the startup enable sequence is over. */
    void beginServerStartup() {
        synchronized (ledger) {
            starting = true;
        }
    }

    /** Releases deferred completions without holding the ledger lock while submitting work. */
    void completeServerStartup() {
        List<Held> deferred;
        synchronized (ledger) {
            starting = false;
            deferred = List.copyOf(startupCompletions);
            startupCompletions.clear();
        }
        for (Held item : deferred) {
            item.delivery.run();
        }
    }

    /**
     * Registers this channel's handlers for the three link messages and for correlated errors.
     * @param router the session's message router
     */
    void register(AgentMessageRouter router) {
        Objects.requireNonNull(router, "router");
        router.register("player.link.created", new CloudRequestHandler() {
            @Override
            public void handle(CloudRequest request, CloudChannel connection) {
                onCreated(request, connection);
            }
        });
        router.register("player.link.completed", new CloudRequestHandler() {
            @Override
            public void handle(CloudRequest request, CloudChannel connection) {
                onCompleted(request, connection);
            }
        });
        router.register("player.link.expired", new CloudRequestHandler() {
            @Override
            public void handle(CloudRequest request, CloudChannel connection) {
                onExpired(request, connection);
            }
        });
        router.register("error", new CloudRequestHandler() {
            @Override
            public void handle(CloudRequest request, CloudChannel connection) {
                onErrorReply(request);
            }
        });
    }

    @Override
    public CompletableFuture<CloudPlayerLinks.LinkCreation> create(UltiToolsPlugin requester, UUID playerUuid,
                                                                   String playerName, CloudPlayerLinks.GameAuth gameAuth,
                                                                   Set<CloudPlayerLinks.LinkProof> offeredProofs) {
        return createLink(playerUuid, playerName, gameAuth, offeredProofs);
    }

    @Override
    public CompletableFuture<CloudPlayerLinks.LinkCreation> create(JavaPlugin requester, UUID playerUuid,
                                                                   String playerName, CloudPlayerLinks.GameAuth gameAuth,
                                                                   Set<CloudPlayerLinks.LinkProof> offeredProofs) {
        return createLink(playerUuid, playerName, gameAuth, offeredProofs);
    }

    private CompletableFuture<CloudPlayerLinks.LinkCreation> createLink(UUID playerUuid, String playerName,
            CloudPlayerLinks.GameAuth gameAuth, Set<CloudPlayerLinks.LinkProof> offeredProofs) {
        CloudChannel connection = channel.get();
        if (connection == null || !connection.isOpen()) {
            return notConnected();
        }
        JsonObject payload = createPayload(playerUuid, playerName, gameAuth, offeredProofs);
        // The pending entry exists before the frame leaves: the answer is handled on the agent thread and may be
        // processed before sendTracked returns here, and an answer without its entry would be dropped and the
        // issued link reported as TIMED_OUT.
        final Pending pending = new Pending();
        final AtomicReference<String> registered = new AtomicReference<>();
        String id = connection.sendTracked("player.link.create", payload, new Consumer<String>() {
            @Override
            public void accept(String envelopeId) {
                registered.set(envelopeId);
                pendingCreates.put(envelopeId, pending);
            }
        });
        if (id == null) {
            String rolledBack = registered.get();
            if (rolledBack != null) {
                finishCreate(rolledBack, CloudPlayerLinks.LinkCreation.failed(
                        CloudPlayerLinks.Failure.NOT_CONNECTED, "This server is not connected to UltiCloud."), false);
            }
            return notConnected();
        }
        ScheduledFuture<?> deadline = timers.schedule(deadlineOfCreate(id), REQUEST_DEADLINE_MS, TimeUnit.MILLISECONDS);
        pending.deadline = deadline;
        if (pendingCreates.get(id) != pending) {
            // Answered (or closed) while the deadline was being scheduled: the deadline has nothing left to time.
            deadline.cancel(false);
        }
        return pending.future;
    }

    @Override
    public void setHandler(UltiToolsPlugin owner, CloudPlayerLinks.LinkEventHandler handler) {
        installHandler(owner, handler);
    }

    @Override
    public void setHandler(JavaPlugin owner, CloudPlayerLinks.LinkEventHandler handler) {
        installHandler(owner, handler);
    }

    private void installHandler(Object owner, CloudPlayerLinks.LinkEventHandler handler) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(handler, "handler");
        synchronized (this.handler) {
            if (owner instanceof JavaPlugin external && !UltiToolsAPI.isConnected(external)) {
                throw new IllegalStateException("Plugin " + external.getName() + " is not connected to UltiTools.");
            }
            Owner current = this.handler.get();
            if (current != null && current.owner != owner) {
                throw new IllegalStateException("Another module or external plugin already owns the player-link handler.");
            }
            this.handler.set(new Owner(owner, handler));
        }
    }

    @Override
    public void removeHandler(UltiToolsPlugin owner) {
        clearHandler(owner);
    }

    @Override
    public void removeHandler(JavaPlugin owner) {
        clearHandler(owner);
    }

    private void clearHandler(Object owner) {
        Objects.requireNonNull(owner, "owner");
        synchronized (this.handler) {
            Owner current = this.handler.get();
            if (current != null && current.owner == owner) {
                this.handler.set(null);
            }
        }
    }

    /**
     * Completes every pending create as not connected when the connection closes. Held completions,
     * including those deferred at startup, are left for redelivery after the next welcome.
     */
    void onChannelClosed() {
        synchronized (ledger) {
            for (Held item : startupCompletions) {
                busyCompletions.remove(item.completionId);
            }
            startupCompletions.clear();
        }
        for (String id : new ArrayList<>(pendingCreates.keySet())) {
            finishCreate(id, CloudPlayerLinks.LinkCreation.failed(
                    CloudPlayerLinks.Failure.NOT_CONNECTED, "This server is not connected to UltiCloud."), false);
        }
    }

    private Runnable deadlineOfCreate(final String id) {
        return new Runnable() {
            @Override
            public void run() {
                expireCreate(id);
            }
        };
    }

    private void expireCreate(String id) {
        finishCreate(id, CloudPlayerLinks.LinkCreation.failed(
                CloudPlayerLinks.Failure.TIMED_OUT, "UltiCloud did not answer the link request in time."), true);
    }

    /**
     * The single terminal path for a create. Keep its pending entry until completing the future
     * has returned, including its synchronous callbacks; events arriving meanwhile are still held.
     * Membership and draining share the ledger lock with event admission, so nothing can be held
     * after the last drain. Only discarded, not-yet-started completions lose their busy marker.
     */
    private void finishCreate(String id, CloudPlayerLinks.LinkCreation result, boolean deliverHeld) {
        Pending pending = pendingCreates.get(id);
        if (pending == null || !pending.terminalClaimed.compareAndSet(false, true)) {
            return;
        }
        // Cancellation of the caller-owned future must not prevent transport cleanup.
        pending.future.complete(result);
        cancel(pending);
        List<Held> held;
        synchronized (ledger) {
            pendingCreates.remove(id, pending);
            held = pending.drainHeld();
            if (!deliverHeld) {
                for (Held item : held) {
                    if (item.completionId != null) {
                        busyCompletions.remove(item.completionId);
                    }
                }
            }
        }
        for (Held item : held) {
            // Expiries have no gateway retry: deliver them after even a failed create. Only held
            // completions are discarded on close/error, with their claims released for redelivery.
            if (deliverHeld || item.completionId == null) {
                item.delivery.run();
            }
        }
    }

    private void onCreated(CloudRequest request, CloudChannel connection) {
        PayloadReader reader = new PayloadReader(request.id(), request.payload());
        String status = reader.string("status", 1, 16, null);
        CloudPlayerLinks.LinkCreation creation;
        if ("ok".equals(status)) {
            reader.keys(new String[] {"status", "data"}, "message");
            PayloadReader data = new PayloadReader(request.id(), reader.object("data"));
            data.keys(new String[] {"url", "expiresAt", "acceptedProofs"});
            String url = data.string("url", 1, 500, LINK_URL);
            long expiresAt = data.integer("expiresAt", 0, MAX_CLOCK_VALUE);
            List<CloudPlayerLinks.LinkProof> accepted = proofs(data.array("acceptedProofs", 1, 3));
            creation = CloudPlayerLinks.LinkCreation.created(request.replyTo(), url,
                    Instant.ofEpochMilli(expiresAt - gatewayClockOffsetMillis.getAsLong()), accepted);
        } else if ("error".equals(status)) {
            reader.keys(new String[] {"status", "code", "message"}, "details");
            String code = reader.enumValue("code", "rate_limited", "link_not_permitted", "internal_error");
            String message = reader.string("message", 1, 500, null);
            creation = CloudPlayerLinks.LinkCreation.failed(failure(code), message);
        } else {
            throw new InvalidFrameException("invalid_message", request.id(),
                    "Payload does not match the message schema.");
        }
        finishCreate(request.replyTo(), creation, true);
    }

    private void onCompleted(CloudRequest request, CloudChannel connection) {
        CloudPlayerLinks.LinkCompletion completion = completionOf(request);
        String id = request.id();
        JsonObject recorded;
        synchronized (ledger) {
            recorded = ledger.receiptFor(id);
            if (recorded == null) {
                // Receipt lookup and claiming must be atomic with receipt persistence. Otherwise
                // a just-finished handler could be called again by a concurrent redelivery.
                if (!busyCompletions.add(id)) {
                    return;
                }
                Pending pending = pendingCreates.get(request.replyTo());
                if (pending != null) {
                    pending.hold(new Held(id, () -> deliver(completion, connection)));
                    return;
                }
            }
        }
        if (recorded != null) {
            sendResult(connection, id, recorded);
        } else {
            deliver(completion, connection);
        }
    }

    /**
     * Delivers a completion to the registered handler, or answers it when no handler is set. A refused shutdown
     * permit leaves the completion for redelivery. An admitted delivery releases its permit after answering,
     * failure or timeout. Shutdown waits only a bounded time for permits, so a permit does not guarantee that
     * the receipt reaches disk before the server stops.
     */
    private void deliver(final CloudPlayerLinks.LinkCompletion completion, final CloudChannel connection) {
        final String id = completion.completionId();
        if (!shutdown.enter()) {
            busyCompletions.remove(id);
            LOGGER.fine("UltiCloud: player.link.completed left for redelivery: the server is shutting down.");
            return;
        }
        Runnable exit = exitOnce();
        submitCompletion(id, () -> invokeHandler(completion, connection, id, exit), exit);
    }

    private void submitCompletion(String id, Runnable delivery, Runnable exit) {
        boolean handedOff = false;
        try {
            handlerThread.execute(delivery);
            handedOff = true;
        } catch (RejectedExecutionException stopped) {
            busyCompletions.remove(id);
            LOGGER.warning("UltiCloud: the player-link result for completion " + id
                    + " was not sent because cloud features are stopping; the gateway will redeliver.");
        } finally {
            if (!handedOff) {
                exit.run();
            }
        }
    }

    /** @return a hook that returns this delivery's shutdown permit the first time it runs */
    private Runnable exitOnce() {
        final AtomicBoolean returned = new AtomicBoolean();
        return new Runnable() {
            @Override
            public void run() {
                if (returned.compareAndSet(false, true)) {
                    shutdown.exit();
                }
            }
        };
    }

    private void invokeHandler(CloudPlayerLinks.LinkCompletion completion, CloudChannel connection,
                               final String id, final Runnable exit) {
        boolean handedOff = false;
        try {
            Owner owner;
            synchronized (ledger) {
                owner = handler.get();
                if (owner == null && starting) {
                    deferUntilEnabled(completion, connection);
                    return;
                }
            }
            if (owner == null) {
                answer(connection, id, noHandlerResult(completion));
                return;
            }
            handedOff = callHandler(owner.handler, completion, connection, id, exit);
        } finally {
            if (!handedOff) {
                exit.run();
            }
        }
    }

    /** Must be called with the ledger lock held, as part of selecting the owner. */
    private void deferUntilEnabled(CloudPlayerLinks.LinkCompletion completion, CloudChannel connection) {
        String id = completion.completionId();
        if (!connection.isOpen()) {
            busyCompletions.remove(id);
            return;
        }
        startupCompletions.add(new Held(id, () -> {
            if (connection.isOpen()) {
                deliver(completion, connection);
            } else {
                busyCompletions.remove(id);
            }
        }));
    }

    /**
     * Calls the handler and arranges for its result to be recorded on the worker. A refused deadline or result
     * submission can leave no receipt even after the handler has completed.
     *
     * @return whether the permit now belongs to the handler's future (returned by {@code exit} when it settles)
     */
    private boolean callHandler(CloudPlayerLinks.LinkEventHandler target, CloudPlayerLinks.LinkCompletion completion,
                                final CloudChannel connection, final String id, final Runnable exit) {
        CompletableFuture<CloudPlayerLinks.GameAccountResult> answer;
        try {
            answer = target.onCompleted(completion);
        } catch (RuntimeException ex) {
            LOGGER.warning("UltiCloud: the player-link handler failed for completion " + id
                    + "; no result is sent and the gateway will redeliver.");
            busyCompletions.remove(id);
            return false;
        }
        if (answer == null) {
            LOGGER.warning("UltiCloud: the player-link handler returned no future for completion " + id
                    + "; no result is sent and the gateway will redeliver.");
            busyCompletions.remove(id);
            return false;
        }
        final AtomicBoolean settled = new AtomicBoolean();
        final ScheduledFuture<?> deadline = timers.schedule(new Runnable() {
            @Override
            public void run() {
                if (settled.compareAndSet(false, true)) {
                    busyCompletions.remove(id);
                    LOGGER.warning("UltiCloud: the player-link handler did not answer completion " + id
                            + " in time; no result is sent and the gateway will redeliver.");
                    exit.run();
                }
            }
        }, HANDLER_DEADLINE_MS, TimeUnit.MILLISECONDS);
        answer.whenComplete(new java.util.function.BiConsumer<CloudPlayerLinks.GameAccountResult, Throwable>() {
            @Override
            public void accept(CloudPlayerLinks.GameAccountResult result, Throwable error) {
                if (!settled.compareAndSet(false, true)) {
                    return;
                }
                deadline.cancel(false);
                if (error != null || result == null) {
                    busyCompletions.remove(id);
                    LOGGER.warning("UltiCloud: the player-link handler failed for completion " + id
                            + "; no result is sent and the gateway will redeliver.");
                    exit.run();
                    return;
                }
                // The module may complete its future on any thread, the server thread included. The result is
                // persisted (an fsync) and sent on the handler thread, never on the completing thread.
                final JsonObject outcome = resultOf(result);
                submitCompletion(id, () -> {
                    try {
                        answer(connection, id, outcome);
                    } finally {
                        exit.run();
                    }
                }, exit);
            }
        });
        return true;
    }

    private void onExpired(CloudRequest request, CloudChannel connection) {
        PayloadReader reader = new PayloadReader(request.id(), request.payload());
        reader.keys(new String[] {"player", "reason"});
        Player player = playerOf(reader.object("player"), request.id());
        String reason = reader.enumValue("reason", "expired", "cancelled", "denied");
        boolean first;
        synchronized (ledger) {
            first = ledger.firstSeen(request.id());
            if (first) {
                try {
                    ledger.persistNow();
                } catch (IOException ex) {
                    LOGGER.warning("UltiCloud: could not persist the link expiry id " + request.id()
                            + "; continuing with in-memory deduplication.");
                }
            }
        }
        if (!first) {
            return;
        }
        final CloudPlayerLinks.LinkExpiry expiry = new CloudPlayerLinks.LinkExpiry(request.replyTo(),
                player.uuid, player.name, expiryReason(reason));
        String expiryId = request.id();
        Runnable delivery = () -> deliverExpiry(expiryId, expiry);
        synchronized (ledger) {
            Pending pending = pendingCreates.get(request.replyTo());
            if (pending != null) {
                pending.hold(new Held(null, delivery));
                return;
            }
        }
        delivery.run();
    }

    private void deliverExpiry(String expiryId, CloudPlayerLinks.LinkExpiry expiry) {
        try {
            handlerThread.execute(() -> {
                Owner current = handler.get();
                if (current == null) {
                    LOGGER.warning("UltiCloud: link expiry " + expiryId
                            + " was dropped because no player-link handler is registered.");
                } else {
                    current.handler.onExpired(expiry);
                }
            });
        } catch (RejectedExecutionException stopped) {
            LOGGER.warning("UltiCloud: link expiry " + expiryId + " was dropped because cloud features are stopping.");
        }
    }

    /**
     * Answers a correlated {@code error} reply for a create this run issued.
     * @param request the parsed error frame
     */
    void onErrorReply(CloudRequest request) {
        if (request.replyTo() == null) {
            return;
        }
        String message = "UltiCloud could not process the link request.";
        try {
            PayloadReader reader = new PayloadReader(request.id(), request.payload());
            reader.keys(new String[] {"code", "message"}, "details");
            reader.string("code", 1, 64, null);
            message = reader.string("message", 1, 500, null);
        } catch (InvalidFrameException ex) {
            LOGGER.fine("UltiCloud: an error reply for a link create had an unexpected payload.");
        }
        finishCreate(request.replyTo(), CloudPlayerLinks.LinkCreation.failed(
                CloudPlayerLinks.Failure.INTERNAL_ERROR, message), false);
    }

    /** Attempts to save the receipt before sending the result. A write failure does not prevent a reply. */
    private void answer(CloudChannel connection, String id, JsonObject result) {
        try {
            synchronized (ledger) {
                ledger.recordReceipt(id, result);
                try {
                    ledger.persistNow();
                } catch (IOException ex) {
                    LOGGER.warning("UltiCloud: could not persist the player-link result " + id
                            + "; a restart may ask the module again.");
                }
            }
            CloudChannel live = channel.get();
            sendResult(live != null && live.isOpen() ? live : connection, id, result);
        } finally {
            busyCompletions.remove(id);
        }
    }

    private void sendResult(CloudChannel connection, String id, JsonObject result) {
        JsonElement status = result.get("status");
        if (status != null && "ok".equals(status.getAsString())) {
            connection.replyOk(id, "player.link.completed.result", result.get("data"));
        } else if (result.has("code")) {
            connection.replyError(id, "player.link.completed.result", result.get("code").getAsString(),
                    result.get("message").getAsString(), null);
        }
    }

    private static CompletableFuture<CloudPlayerLinks.LinkCreation> notConnected() {
        return CompletableFuture.completedFuture(CloudPlayerLinks.LinkCreation.failed(
                CloudPlayerLinks.Failure.NOT_CONNECTED, "This server is not connected to UltiCloud."));
    }

    private JsonObject createPayload(UUID playerUuid, String playerName, CloudPlayerLinks.GameAuth gameAuth,
                                     Set<CloudPlayerLinks.LinkProof> offeredProofs) {
        JsonObject player = new JsonObject();
        player.addProperty("uuid", playerUuid.toString().toLowerCase(Locale.ROOT));
        player.addProperty("name", playerName);
        JsonObject auth = new JsonObject();
        if (gameAuth.isAuthPlugin()) {
            auth.addProperty("provider", "auth_plugin");
            auth.addProperty("authenticated", gameAuth.authenticated());
            auth.addProperty("accountExists", gameAuth.accountExists());
        } else {
            auth.addProperty("provider", "none");
        }
        JsonArray proofs = new JsonArray();
        for (CloudPlayerLinks.LinkProof proof : new LinkedHashSet<>(offeredProofs)) {
            proofs.add(wireOf(proof));
        }
        JsonObject payload = new JsonObject();
        payload.add("player", player);
        payload.addProperty("serverOnlineMode", onlineMode.getAsBoolean());
        payload.add("gameAuth", auth);
        payload.add("offeredProofs", proofs);
        return payload;
    }

    private CloudPlayerLinks.LinkCompletion completionOf(CloudRequest request) {
        PayloadReader reader = new PayloadReader(request.id(), request.payload());
        String proofValue = reader.string("proof", 1, 32, null);
        CloudPlayerLinks.LinkProof proof;
        if ("in_game_session".equals(proofValue)) {
            proof = CloudPlayerLinks.LinkProof.IN_GAME_SESSION;
        } else if ("linked_web_account".equals(proofValue)) {
            proof = CloudPlayerLinks.LinkProof.LINKED_WEB_ACCOUNT;
        } else if ("web_registration".equals(proofValue)) {
            proof = CloudPlayerLinks.LinkProof.WEB_REGISTRATION;
        } else {
            throw new InvalidFrameException("invalid_message", request.id(),
                    "Payload does not match the message schema.");
        }
        Player player = playerOf(reader.object("player"), request.id());
        boolean provision = reader.bool("provisionGameAccount");
        String webUsername = null;
        if (proof == CloudPlayerLinks.LinkProof.WEB_REGISTRATION) {
            reader.keys(new String[] {"proof", "player", "webUsername", "provisionGameAccount"});
            webUsername = reader.string("webUsername", 1, 32, null);
            if (!provision) {
                throw new InvalidFrameException("invalid_message", request.id(),
                        "Payload does not match the message schema.");
            }
        } else {
            reader.keys(new String[] {"proof", "player", "provisionGameAccount"});
        }
        return new CloudPlayerLinks.LinkCompletion(request.id(), request.replyTo(), proof, player.uuid,
                player.name, provision, webUsername);
    }

    private static Player playerOf(JsonObject json, String id) {
        PayloadReader reader = new PayloadReader(id, json);
        reader.keys(new String[] {"uuid", "name"});
        String uuid = reader.string("uuid", 1, 36, ContractPrimitives.MC_UUID);
        String name = reader.string("name", 1, 32, ContractPrimitives.MC_NAME);
        return new Player(UUID.fromString(uuid), name);
    }

    private static List<CloudPlayerLinks.LinkProof> proofs(JsonArray array) {
        List<CloudPlayerLinks.LinkProof> proofs = new ArrayList<>();
        for (JsonElement element : array) {
            if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                throw new InvalidFrameException("invalid_message", null, "Payload does not match the message schema.");
            }
            String value = element.getAsString();
            if ("in_game_session".equals(value)) {
                proofs.add(CloudPlayerLinks.LinkProof.IN_GAME_SESSION);
            } else if ("linked_web_account".equals(value)) {
                proofs.add(CloudPlayerLinks.LinkProof.LINKED_WEB_ACCOUNT);
            } else if ("web_registration".equals(value)) {
                proofs.add(CloudPlayerLinks.LinkProof.WEB_REGISTRATION);
            } else {
                throw new InvalidFrameException("invalid_message", null, "Payload does not match the message schema.");
            }
        }
        return proofs;
    }

    private static String wireOf(CloudPlayerLinks.LinkProof proof) {
        switch (proof) {
            case IN_GAME_SESSION:
                return "in_game_session";
            case LINKED_WEB_ACCOUNT:
                return "linked_web_account";
            case WEB_REGISTRATION:
                return "web_registration";
            default:
                throw new IllegalArgumentException("Unknown link proof");
        }
    }

    private static CloudPlayerLinks.Failure failure(String code) {
        if ("rate_limited".equals(code)) {
            return CloudPlayerLinks.Failure.RATE_LIMITED;
        }
        if ("link_not_permitted".equals(code)) {
            return CloudPlayerLinks.Failure.LINK_NOT_PERMITTED;
        }
        return CloudPlayerLinks.Failure.INTERNAL_ERROR;
    }

    private static CloudPlayerLinks.ExpiryReason expiryReason(String reason) {
        if ("cancelled".equals(reason)) {
            return CloudPlayerLinks.ExpiryReason.CANCELLED;
        }
        if ("denied".equals(reason)) {
            return CloudPlayerLinks.ExpiryReason.DENIED;
        }
        return CloudPlayerLinks.ExpiryReason.EXPIRED;
    }

    private static JsonObject noHandlerResult(CloudPlayerLinks.LinkCompletion completion) {
        if (completion.provisionGameAccount()) {
            return errorResult("auth_plugin_unavailable",
                    "No module can create a game account on this server.");
        }
        return okResult("not_requested");
    }

    private static JsonObject resultOf(CloudPlayerLinks.GameAccountResult result) {
        switch (result) {
            case CREATED:
                return okResult("created");
            case NOT_REQUESTED:
                return okResult("not_requested");
            case ACCOUNT_EXISTS:
                return errorResult("account_exists", "This player already has a game account.");
            case REGISTRATION_REJECTED:
                return errorResult("registration_rejected",
                        "This server's rules refused to create a game account for this player.");
            case AUTH_PLUGIN_UNAVAILABLE:
                return errorResult("auth_plugin_unavailable",
                        "No usable in-game login plugin is available on this server.");
            default:
                return errorResult("internal_error", "The game account could not be provisioned.");
        }
    }

    private static JsonObject okResult(String gameAccount) {
        JsonObject data = new JsonObject();
        data.addProperty("gameAccount", gameAccount);
        JsonObject result = new JsonObject();
        result.addProperty("status", "ok");
        result.add("data", data);
        return result;
    }

    private static JsonObject errorResult(String code, String message) {
        JsonObject result = new JsonObject();
        result.addProperty("status", "error");
        result.addProperty("code", code);
        result.addProperty("message", message);
        return result;
    }

    private static void cancel(Pending pending) {
        ScheduledFuture<?> deadline = pending.deadline;
        if (deadline != null) {
            deadline.cancel(false);
        }
    }

    /** One create this run issued and has not answered yet. */
    private static final class Pending {
        private final AtomicBoolean terminalClaimed = new AtomicBoolean();
        private final CompletableFuture<CloudPlayerLinks.LinkCreation> future = new CompletableFuture<>();
        private final List<Held> held = new ArrayList<>();
        private volatile ScheduledFuture<?> deadline;

        private synchronized void hold(Held item) {
            held.add(item);
        }

        private synchronized List<Held> drainHeld() {
            List<Held> copy = new ArrayList<>(held);
            held.clear();
            return copy;
        }
    }

    /** A completion or expiry held until its create has settled. */
    private static final class Held {
        /** Only completions own busy markers; expiries have no marker to release. */
        private final String completionId;
        private final Runnable delivery;

        private Held(String completionId, Runnable delivery) {
            this.completionId = completionId;
            this.delivery = delivery;
        }
    }

    /** The owning module or external plugin and its handler. */
    private static final class Owner {
        private final Object owner;
        private final CloudPlayerLinks.LinkEventHandler handler;

        private Owner(Object owner, CloudPlayerLinks.LinkEventHandler handler) {
            this.owner = owner;
            this.handler = handler;
        }
    }

    /** The player fields shared by completions and expiries. */
    private static final class Player {
        private final UUID uuid;
        private final String name;

        private Player(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
        }
    }
}
