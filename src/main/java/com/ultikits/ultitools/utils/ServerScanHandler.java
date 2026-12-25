package com.ultikits.ultitools.utils;

import com.google.gson.JsonObject;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.World;
import org.jetbrains.annotations.ApiStatus;

/**
 * Answers {@code server.scan} (contract 2.4.0): which loaded chunks hold the most entities and block entities, and of
 * which types; internal, not for module use.
 *
 * <p><b>Only on request.</b> The first request starts a scan; one that arrives while it runs waits for the same result.
 * Without a scan there is no task and no timer.</p>
 *
 * <p><b>Threads.</b> Counting needs the server thread and gets at most about {@link #TICK_BUDGET_NANOS} of each tick.
 * The time limit runs on {@code timers}, not on the server thread, so a server that hardly ticks, or hangs, still
 * answers in time with what it has. Results are built and sent on {@code timers} too. The monitor of this object guards
 * the running scan; whoever ends a scan clears {@link #current} under it, so a scan ends once and its count is not
 * touched afterwards.</p>
 *
 * <p>A scan also stops when every connection that asked has closed (nothing is answered), when the operator turns
 * {@link Capability#MONITORING} off ({@code disabled_by_config}) and in {@link #shutdown()}.</p>
 */
@ApiStatus.Internal
final class ServerScanHandler implements CloudRequestHandler {

    static final String TYPE = "server.scan";
    static final String RESULT = "server.scan.result";
    /** The contract's {@code timing.scanLimitMs}, from the arrival of the request; no message carries it. */
    static final long LIMIT_MS = 20_000L;
    /**
     * Server-thread time per tick: 4% of a 50 ms tick, and less than half of the 5 ms a scan may add, because one step
     * cannot be interrupted (the server copies a chunk's entities in one call). At a few microseconds a chunk, 10,000
     * chunks take a few seconds.
     *
     * <p><b>One tick is longer:</b> the one that lists a world's chunks. {@code World#getLoadedChunks()} is one call, and
     * the API has no way to list them in parts. For 10,000 loaded chunks it takes about 7 ms, at most some 15 ms, in the
     * first scan after a start, and 1 to 2 ms once the code is warm. It stays on the server thread because Bukkit does
     * not promise that it may be called from another one.</p>
     */
    static final long TICK_BUDGET_NANOS = TimeUnit.MILLISECONDS.toNanos(2);
    static final long PROGRESS_NANOS = TimeUnit.SECONDS.toNanos(1);

    private static final long MAX_DURATION_MS = 30_000L;
    private static final long MAX_TIME = 253_402_300_799_999L;
    private static final long MAX_PROGRESS = 1_000_000L;
    private static final Logger LOGGER = Logger.getLogger(ServerScanHandler.class.getName());

    private final Function<Runnable, Runnable> everyTick;
    private final BooleanSupplier monitoring;
    private final ScheduledExecutorService timers;
    private final Supplier<List<World>> worlds;
    private final LongSupplier clock;
    private final LongSupplier nanos;

    /** The running scan, or {@code null}. Guarded by {@code this}. */
    private Scan current;
    private boolean closed;

    private record Waiter(String id, CloudChannel channel) { }

    private static final class Scan {
        private final ChunkCensus census;
        private final long startedAt;
        private final long startedNanos;
        private final List<Waiter> waiters = new ArrayList<>();
        private ScheduledFuture<?> limit;
        private Runnable stopTicks;
        private long progressNanos;

        Scan(ChunkCensus census, long startedAt, long startedNanos) {
            this.census = census;
            this.startedAt = startedAt;
            this.startedNanos = startedNanos;
            this.progressNanos = startedNanos;
        }
    }

    /**
     * @param everyTick  runs a task on the server thread once a tick, from any thread; returns what stops it
     * @param monitoring whether {@link Capability#MONITORING} is on now
     * @param timers     runs the time limit and sends the answers
     * @param worlds     the loaded worlds; called on the server thread
     * @param clock      epoch milliseconds
     * @param nanos      a clock that never goes back
     */
    ServerScanHandler(Function<Runnable, Runnable> everyTick, BooleanSupplier monitoring,
                      ScheduledExecutorService timers, Supplier<List<World>> worlds, LongSupplier clock,
                      LongSupplier nanos) {
        this.everyTick = everyTick;
        this.monitoring = monitoring;
        this.timers = timers;
        this.worlds = worlds;
        this.clock = clock;
        this.nanos = nanos;
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        new PayloadReader(request.id(), request.payload()).keys(new String[0]);
        Waiter waiter = new Waiter(request.id(), channel);
        if (!monitoring.getAsBoolean()) {
            refuse(waiter);
            return;
        }
        synchronized (this) {
            if (closed) {
                return;
            }
            if (current == null) {
                Scan scan = new Scan(new ChunkCensus(worlds), clock.getAsLong(), nanos.getAsLong());
                scan.limit = timers.schedule(() -> limitReached(scan), LIMIT_MS, TimeUnit.MILLISECONDS);
                scan.stopTicks = everyTick.apply(() -> tick(scan));
                current = scan;
            }
            current.waiters.add(waiter);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private synchronized void tick(Scan scan) {
        if (current != scan) {
            return;
        }
        if (scan.waiters.stream().noneMatch(waiter -> waiter.channel().isOpen())) {
            stop(scan);
            return;
        }
        if (!monitoring.getAsBoolean()) {
            answer(scan, ServerScanHandler::refuse);
            return;
        }
        long start = nanos.getAsLong();
        try {
            scan.census.newTick();
            boolean more;
            do {
                more = scan.census.step();
            } while (more && nanos.getAsLong() - start < TICK_BUDGET_NANOS);
            if (!more) {
                answerResult(scan, true);
            } else if (start - scan.progressNanos >= PROGRESS_NANOS) {
                scan.progressNanos = start;
                sendProgress(scan);
            }
        } catch (RuntimeException failure) {
            LOGGER.log(Level.WARNING, "UltiCloud: the scan of the loaded chunks failed.", failure);
            answer(scan, waiter -> waiter.channel().replyError(waiter.id(), RESULT, "internal_error",
                    "The request could not be processed.", null));
        }
    }

    private synchronized void limitReached(Scan scan) {
        if (current != scan) {
            return;
        }
        if (monitoring.getAsBoolean()) {
            answerResult(scan, false);
        } else {
            answer(scan, ServerScanHandler::refuse);
        }
    }

    /** Ends the scan with its result. The caller holds the monitor. */
    private void answerResult(Scan scan, boolean complete) {
        long duration = TimeUnit.NANOSECONDS.toMillis(nanos.getAsLong() - scan.startedNanos);
        JsonObject data = new JsonObject();
        data.addProperty("startedAt", Math.clamp(scan.startedAt, 0L, MAX_TIME));
        data.addProperty("durationMs", Math.clamp(duration, 0L, MAX_DURATION_MS));
        data.addProperty("complete", complete);
        stop(scan);
        timers.execute(() -> {
            scan.census.finish(data);
            scan.waiters.forEach(waiter -> waiter.channel().replyOk(waiter.id(), RESULT, data));
        });
    }

    /** Ends the scan with another answer for every waiting request. The caller holds the monitor. */
    private void answer(Scan scan, Consumer<Waiter> reply) {
        stop(scan);
        timers.execute(() -> scan.waiters.forEach(reply));
    }

    /** Ends the scan without an answer. The caller holds the monitor. */
    private void stop(Scan scan) {
        current = null;
        scan.limit.cancel(false);
        scan.stopTicks.run();
    }

    private void sendProgress(Scan scan) {
        long total = scan.census.chunksTotal();
        long done = scan.census.chunksScanned();
        if (total == 0) {
            return;
        }
        if (total > MAX_PROGRESS) {
            done = done * MAX_PROGRESS / total;
            total = MAX_PROGRESS;
        }
        JsonObject progress = new JsonObject();
        progress.addProperty("done", done);
        progress.addProperty("total", total);
        List<Waiter> waiters = List.copyOf(scan.waiters);
        timers.execute(() -> waiters.forEach(waiter ->
                waiter.channel().reply(waiter.id(), "op.progress", progress)));
    }

    private static void refuse(Waiter waiter) {
        JsonObject details = new JsonObject();
        details.addProperty("setting", Capability.MONITORING.getConfigPath());
        waiter.channel().replyError(waiter.id(), RESULT, "disabled_by_config",
                Capability.MONITORING.refusalMessage(), details);
    }

    /** Stops a running scan without an answer; later requests are dropped. Call it before {@code timers} stops. */
    synchronized void shutdown() {
        closed = true;
        if (current != null) {
            stop(current);
        }
    }
}
