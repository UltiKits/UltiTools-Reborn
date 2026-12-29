package com.ultikits.ultitools.ui.runtime;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.TaskRetiredException;
import com.ultikits.ultitools.ui.GridSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** Ordered work for one viewer, independent of scheduler ordering. */
@ApiStatus.Internal
public final class ViewerLane {
    private final Scheduler scheduler;
    private final Player viewer;
    private final GlobalPump pump;
    private final Logger logger;
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private final AtomicReference<Ticket> submitted = new AtomicReference<>();
    private volatile boolean retired;
    private int respawnTick = -1;

    /** Creates a lane sharing the runtime's global fallback. */
    public ViewerLane(Scheduler scheduler, Player viewer, GlobalPump pump, Logger logger) {
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.viewer = Objects.requireNonNull(viewer, "viewer");
        this.pump = Objects.requireNonNull(pump, "pump");
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Queues work without running it inline. Only one drain is submitted at a time. */
    public void execute(Runnable task) {
        tasks.add(Objects.requireNonNull(task, "task"));
        schedule();
    }

    void executeFrame(Runnable task) { execute(new Frame(task)); }

    /** Queues a declarative frame behind the current action, if this session has a runtime lane. */
    public static boolean enqueueFrame(GridSession session, Runnable frame) {
        if (!(session instanceof RuntimeGridSession grid)) { return false; }
        grid.dispatchFrame(frame);
        return true;
    }

    /** One reserved drain. A hand-off lasts as long as its reservation: the player may be back for the next one. */
    private static final class Ticket {
        private volatile boolean handedOff;
    }

    private record Frame(Runnable task) implements Runnable {
        @Override public void run() { task.run(); }
    }

    private void schedule() {
        if (tasks.isEmpty()) { return; }
        Ticket ticket = new Ticket();
        if (!submitted.compareAndSet(null, ticket)) { return; }
        try {
            if (isRetired()) { handOff(ticket); return; }
            TaskHandle handle = scheduler.entity(viewer).run(() -> drain(ticket, false));
            handle.completion().whenComplete((ignored, failure) -> {
                Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
                if (cause instanceof TaskRetiredException) { handOff(ticket); }
                else if (cause != null) { retry(ticket); }
            });
        } catch (RejectedExecutionException failure) {
            handOff(ticket);
        } catch (Throwable failure) {
            retry(ticket);
            logger.log(Level.WARNING, "UI viewer submission failed for " + viewer.getUniqueId(), failure);
            UiRuntime.rethrowFatal(failure);
        }
    }

    private void handOff(Ticket ticket) {
        ticket.handedOff = true;
        pump.execute(() -> drain(ticket, true));
    }

    private void retry(Ticket ticket) {
        // A late completion must not release a newer drain's reservation. Never submit from a completion callback.
        if (submitted.compareAndSet(ticket, null) && !tasks.isEmpty()) { pump.execute(this::schedule); }
    }

    private void drain(Ticket ticket, boolean global) {
        if (!ticket.equals(submitted.get())) { return; }
        boolean handedOff = false;
        boolean ranFrame = false;
        List<Frame> deferred = null;
        try {
            if (!global && isRetired()) { handedOff = true; handOff(ticket); return; }
            Runnable task;
            while ((task = tasks.poll()) != null) {
                // Enforce the budget at execution, including frames already queued by another page.
                // Ordinary continuations (in particular backend updates) still run in this drain.
                if (task instanceof Frame frame) {
                    if (ranFrame) {
                        if (deferred == null) { deferred = new ArrayList<>(); }
                        deferred.add(frame);
                        continue;
                    }
                    ranFrame = true;
                    frame.run(); // GuiScheduler reports failures and propagates Errors.
                } else {
                    runContinuation(task);
                }
                if (!global && isRetired()) { handedOff = true; handOff(ticket); return; }
            }
        } finally {
            if (deferred != null) { tasks.addAll(deferred); }
            if (!handedOff) {
                if (deferred == null) { retry(ticket); }
                else if (submitted.compareAndSet(ticket, null)) { schedule(); }
            }
        }
    }

    private void runContinuation(Runnable task) {
        try {
            task.run();
        } catch (Throwable failure) {
            logger.log(Level.WARNING, "UI viewer continuation failed for " + viewer.getUniqueId(), failure);
            UiRuntime.rethrowFatal(failure);
        }
    }

    boolean belongsTo(Player player) { return viewer == player; } // NOPMD - entity identity distinguishes player connections
    boolean wasRetired() { return retired; }

    /** Marks this connection ended for good; an outstanding drain observes this before doing work. */
    public void retire() { retired = true; }
    /**
     * Whether items cannot be delivered now: the player has quit, or Paper refused the current work because it had
     * taken the entity out of the world, as on the death screen. The second case ends with that work.
     */
    public boolean isRetired() {
        Ticket current = submitted.get();
        return retired || !viewer.isOnline() || (current != null && current.handedOff);
    }

    /** Called inside PlayerRespawnEvent, which Paper fires before it puts the same player back into the world. */
    void respawning() { respawnTick = Bukkit.getCurrentTick(); }
    /** Whether Paper would refuse an entity task now. It removes a dead player from the world after the animation. */
    boolean isOutOfWorld() {
        return viewer.isDead() && Bukkit.getEntity(viewer.getUniqueId()) == null && respawnTick != Bukkit.getCurrentTick();
    }
}
