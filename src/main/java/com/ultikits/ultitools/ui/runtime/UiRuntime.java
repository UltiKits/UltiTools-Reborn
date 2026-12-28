package com.ultikits.ultitools.ui.runtime;

import com.google.common.collect.MapMaker;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Gesture;
import com.ultikits.ultitools.ui.Grid;
import com.ultikits.ultitools.ui.GridSession;
import com.ultikits.ultitools.ui.GridSlot;
import com.ultikits.ultitools.ui.SlotContainer;
import com.ultikits.ultitools.ui.UiBackend;
import com.ultikits.ultitools.ui.UiResult;
import com.ultikits.ultitools.ui.UiService;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.ViewerItems;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Shared registration, lifecycle and ordered execution for all owners' UI services. */
@ApiStatus.Internal
public final class UiRuntime implements AutoCloseable {
    private static final long RESTORED_WARNING_NANOS = Duration.ofMinutes(10).toNanos();
    final Object lock = new Object();
    final Scheduler scheduler;
    final ContainerRuntime containers;
    private final Logger logger;
    private final Thread serverThread;
    private final GlobalPump pump;
    private final Set<RuntimeUiService> owners = new LinkedHashSet<>();
    private final List<BackendEntry> backends = new ArrayList<>();
    private final Set<RuntimeSession<?>> sessions = new LinkedHashSet<>();
    private final Map<UUID, RuntimeSession<?>> active = new HashMap<>();
    private final Map<UUID, ViewerLane> lanes = new HashMap<>();
    /** Player objects whose connection has ended, by identity: after a rejoin their isOnline() is true again. */
    private final Map<Player, Boolean> ended = new MapMaker().weakKeys().makeMap();
    private boolean closed;
    private final long unloadWaitNanos;
    private final LongSupplier nanoTime;
    private @Nullable Long shutdownBudgetNanos;
    private @Nullable Long shutdownExhaustedAt;

    /** Creates the runtime with framework-owned scheduling and the server thread. */
    public UiRuntime(Scheduler scheduler, ContainerRuntime containers, Logger logger, Thread serverThread) {
        this(scheduler, containers, logger, serverThread, Duration.ofSeconds(10));
    }

    UiRuntime(Scheduler scheduler, ContainerRuntime containers, Logger logger, Thread serverThread, Duration unloadWait) {
        this(scheduler, containers, logger, serverThread, unloadWait, System::nanoTime);
    }

    UiRuntime(Scheduler scheduler, ContainerRuntime containers, Logger logger, Thread serverThread, Duration unloadWait,
              LongSupplier nanoTime) {
        unloadWaitNanos = unloadWait.toNanos();
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.containers = Objects.requireNonNull(containers, "containers");
        this.logger = Objects.requireNonNull(logger, "logger");
        this.serverThread = Objects.requireNonNull(serverThread, "serverThread");
        pump = new GlobalPump(scheduler, logger);
    }

    /**
     * Issues a fresh service for one module copy. Call once per copy and retain it for injection and unloading;
     * names are diagnostic only. A closed runtime issues an already-unloaded service.
     */
    public UiService service(String owner) { return service(owner, player -> InventoryHold.NONE); }

    /** The same for an owner that may take players' inventories, with what tells whose game a player is in. */
    public UiService service(String owner, Function<Player, InventoryHold> holds) {
        Objects.requireNonNull(owner, "owner");
        synchronized (lock) {
            RuntimeUiService service = new RuntimeUiService(this, new UiOwner(owner), closed, holds);
            if (!closed) { owners.add(service); }
            return service;
        }
    }

    /** Returns a diagnostic name for backend logging, read once when opening a session. */
    public String ownerName(UiSession<?> session) {
        Objects.requireNonNull(session, "session");
        if (!(session instanceof RuntimeSession<?> own) || !own.runtime.equals(this)) {
            throw new IllegalArgumentException("Session belongs to another UI runtime");
        }
        return own.service.owner();
    }

    /** Registers a backend, rejecting an equal priority independently of the supported intent types. */
    public void register(UiBackend backend) {
        Objects.requireNonNull(backend, "backend");
        int priority = backend.priority();
        synchronized (lock) {
            if (closed) { throw new IllegalStateException("UI runtime closed"); }
            if (backends.stream().anyMatch(entry -> entry.priority() == priority)) {
                throw new IllegalStateException("Equal backend priorities: " + priority);
            }
            backends.add(new BackendEntry(backend, priority));
            backends.sort(Comparator.comparingInt(BackendEntry::priority).reversed());
        }
    }

    ViewerLane lane(Player viewer) {
        UUID id = viewer.getUniqueId();
        boolean online = isConnected(viewer);
        synchronized (lock) {
            ViewerLane current = lanes.get(id);
            if (current == null) {
                current = new ViewerLane(scheduler, viewer, pump, logger);
                if (online && !closed) { lanes.put(id, current); }
            } else if (!current.belongsTo(viewer) && (!online || current.wasRetired())) {
                current = new ViewerLane(scheduler, viewer, pump, logger);
                if (online && !closed) { lanes.put(id, current); }
            }
            if (ended.containsKey(viewer)) { current.retire(); }
            return current;
        }
    }

    /** Whether this very object is a player's live connection; use instead of isOnline(), which a rejoin fools. */
    boolean isConnected(Player viewer) { return viewer.isOnline() && !ended.containsKey(viewer); }

    boolean add(RuntimeSession<?> session) {
        synchronized (lock) {
            sessions.add(session);
            return session.service.unloaded || session.service.unloading;
        }
    }

    @Nullable UiBackend select(RuntimeSession<?> session) {
        List<BackendEntry> candidates;
        synchronized (lock) { candidates = List.copyOf(backends); }
        for (BackendEntry entry : candidates) {
            try {
                if (entry.backend().supports(session.intent(), session.viewer())) {
                    return entry.backend();
                }
            } catch (Throwable failure) {
                warn(session.service.owner(), "Backend supports failed", failure);
                rethrowFatal(failure);
            }
        }
        return null;
    }

    /** Ends what the viewer had open. A question instead puts its own grid's screen away and ends only a sibling. */
    void replacePrevious(RuntimeSession<?> session) {
        RuntimeSession<?> previous;
        synchronized (lock) {
            previous = active.get(session.viewerId);
            if (previous != null && previous.asker != null && previous.asker != session.asker) { // NOPMD - session identity
                previous = previous.asker;
            }
        }
        if (previous != null && previous != session.asker) { // NOPMD - session identity
            previous.choose(new UiResult.Closed<>(CloseReason.REPLACED));
            previous.closeAndComplete();
        }
        if (session.asker != null) { session.asker.suspend(); }
    }

    /** Unfinished questions of {@code grid}, including those still waiting to open. */
    List<RuntimeSession<?>> questionsLocked(RuntimeGridSession grid) {
        return sessions.stream().filter(session -> session.asker == grid).toList(); // NOPMD - session identity
    }

    boolean activate(RuntimeSession<?> session, UiBackend backend) {
        synchronized (lock) {
            if (!session.isOpenLocked()) { return false; }
            active.put(session.viewerId, session);
            session.backend = backend;
            return true;
        }
    }

    void removeLocked(RuntimeSession<?> session) {
        boolean top = active.remove(session.viewerId, session);
        sessions.remove(session);
        // Until it is back on screen, the grid behind a question is still what the next intent replaces.
        if (top && session.asker != null && !session.asker.finished) { active.put(session.viewerId, session.asker); }
    }

    /**
     * Defers CANT_USE's reason to the original close continuation, allowing a same-tick quit to win.
     * Cleanup is not queued a second tick later. The viewer lane hands off to the global pump on retirement.
     */
    public void deferInterruptedClose(GridSession session) {
        RuntimeGridSession grid = ownGrid(session);
        grid.dispatch(() -> {
            grid.choose(new UiResult.Closed<>(CloseReason.INTERRUPTED));
            grid.closeAndComplete();
        });
    }

    /**
     * Inside the quit event, while the player's inventory is still going to be saved: closes the sessions whose
     * containers opted in and settles the returns those containers owe this player. Repeating it is harmless.
     * All containers of an owner that took this player's inventory count as opted in: what they returned later
     * would reach the player's own inventory.
     */
    public void returnDuringQuit(Player player) {
        Objects.requireNonNull(player, "player");
        UUID id = player.getUniqueId();
        List<RuntimeSession<?>> quitting;
        List<RuntimeUiService> services;
        synchronized (lock) {
            quitting = sessions.stream().filter(session -> session.viewerId.equals(id)).toList();
            services = List.copyOf(owners);
        }
        for (RuntimeSession<?> session : quitting) {
            if (session.returnsDuringQuit() || session.showsContainers() && session.service.holds(player)) {
                session.choose(new UiResult.Closed<>(CloseReason.DISCONNECTED));
                session.closeAndComplete();
            }
        }
        services.forEach(service -> service.settleQuitReturns(player));
    }

    /**
     * Before a player's inventory is exchanged: ends the screens that show containers to them, and runs the returns
     * queued for them now instead of on the next tick. Server thread only.
     *
     * @param keep true to stop before returns that do not fit; false if the inventory is about to be replaced, so that
     *             what this owner returns is void and what others return goes to their undelivered handlers
     * @return whether nothing is queued any more
     */
    public boolean settleReturns(Player player, boolean keep) {
        checkThread();
        List<RuntimeSession<?>> showing;
        List<RuntimeUiService> services;
        synchronized (lock) {
            showing = sessions.stream().filter(session -> session.viewerId.equals(player.getUniqueId())).toList();
            services = List.copyOf(owners);
        }
        for (RuntimeSession<?> session : showing) {
            if (session.showsContainers()) {
                session.choose(new UiResult.Closed<>(CloseReason.CLOSED_BY_CODE));
                session.closeAndComplete();
            }
        }
        for (RuntimeUiService service : services) {
            if (!service.settleReturns(player, keep)) { return false; }
        }
        return true;
    }

    /** Right before a player's own inventory comes back: what they put into its holder's containers is nobody's then. */
    public void endGame(Player player) {
        List<RuntimeUiService> services;
        synchronized (lock) { services = List.copyOf(owners); }
        services.stream().filter(service -> service.holds(player))
                .forEach(service -> containers.endGame(service.ownerIdentity, player.getUniqueId()));
    }

    /** A joining object is connected. Paper always joins a new one; a mock server can bring the same one back. */
    public void joined(Player player) { ended.remove(player); }

    /** Inside the respawn event: what is delivered from now on reaches the player, who returns in this same tick. */
    public void respawning(Player player) { lane(player).respawning(); }

    /** Handles a viewer quitting; continuations move to the global pump. */
    public void quit(Player player) {
        // A module's own quit listener may have ended a container after the first pass.
        returnDuringQuit(player);
        UUID id = player.getUniqueId();
        ViewerLane retired = lane(player);
        retired.retire();
        List<RuntimeSession<?>> quitting;
        synchronized (lock) {
            ended.put(player, true);
            active.remove(id);
            quitting = sessions.stream().filter(session -> session.viewerId.equals(id)).toList();
        }
        quitting.forEach(session -> session.requestClose(CloseReason.DISCONNECTED));
        pump.execute(() -> {
            synchronized (lock) { lanes.remove(id, retired); }
        });
    }

    /** Synchronously unloads exactly the module copy that received this service, never a same-name replacement. */
    public void unload(UiService owner) {
        Objects.requireNonNull(owner, "owner");
        checkThread();
        if (!(owner instanceof RuntimeUiService service) || !service.runtime.equals(this)) {
            throw new IllegalArgumentException("Service belongs to another UI runtime");
        }
        unloadService(service);
    }

    private void unloadService(RuntimeUiService service) {
        List<RuntimeSession<?>> closing;
        synchronized (lock) {
            if (service.unloaded || service.unloading) { return; }
            service.unloading = true;
            service.unloadingThread = Thread.currentThread();
            closing = sessions.stream().filter(session -> session.service.equals(service)).toList();
        }
        long started = nanoTime.getAsLong();
        long deadline = shutdownExhaustedAt != null ? shutdownExhaustedAt
                : started + (shutdownBudgetNanos == null ? unloadWaitNanos : shutdownBudgetNanos);
        RuntimeCleanup cleanup = new RuntimeCleanup(this, service.owner());
        try {
            cleanup.run("Container prepare unload failed", () -> containers.prepareUnload(service.ownerIdentity, deadline));
            cleanup.run("Pending delivery flush failed", service::flushDeliveries);
            cleanup.run("Container unload commit failed", () -> containers.startUnloadCommits(service.ownerIdentity));
            for (RuntimeSession<?> session : closing) {
                cleanup.run("Session unload failed", () -> {
                    session.choose(new UiResult.Closed<>(CloseReason.OWNER_UNLOADED));
                    session.closeAndComplete();
                });
            }
            cleanup.run("Container finish unload failed", () -> containers.finishUnload(service.ownerIdentity, deadline));
        } finally {
            if (shutdownBudgetNanos != null && shutdownExhaustedAt == null) {
                // Subtract elapsed monotonic time, not absolute deadlines, so clock wrap cannot replenish the budget.
                long elapsed = Math.max(0, nanoTime.getAsLong() - started);
                shutdownBudgetNanos = Math.max(0, shutdownBudgetNanos - elapsed);
                // Later owners may already have answers queued from either side of this deadline.
                if (shutdownBudgetNanos == 0) { shutdownExhaustedAt = deadline; }
            }
            synchronized (lock) {
                service.unloaded = true;
                service.unloading = false;
                service.unloadingThread = null;
                owners.remove(service);
            }
        }
        cleanup.finish();
    }

    /** Applies a gesture against the backend's rendered snapshot, refusing a terminal session. */
    public boolean applyGesture(GridSession session, ViewerItems side, Gesture gesture) {
        RuntimeGridSession grid = ownGrid(session);
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(gesture, "gesture");
        Grid rendered;
        synchronized (lock) {
            if (!grid.isOpenLocked() || grid.suspended) { return false; }
            rendered = grid.renderedLocked();
        }
        boolean applied = containers.engine().apply(rendered, grid.viewer(), side, gesture);
        // Paper corrects the clicking client as soon as its event returns: refresh this display copy now.
        // Other viewers retain their queued redraw; deferred drags use this same exit on their execution tick.
        if (applied) { grid.redraw(); }
        return applied;
    }

    /** Returns the immutable grid snapshot used for gestures and the last backend notification. */
    public Grid rendered(GridSession session) {
        RuntimeGridSession grid = ownGrid(session);
        synchronized (lock) { return grid.renderedLocked(); }
    }

    /** Returns defensive copies of the last drawn bound slots. */
    public Map<GridSlot, ItemStack> picture(GridSession session) { return ownGrid(session).pictureCopy(); }

    /**
     * Tells the operator that a screen's slots were changed by something other than the framework and put back.
     * Each owner gets at most one warning in ten minutes.
     */
    public void slotsRestored(GridSession session, int slots) {
        RuntimeUiService service = ownGrid(session).service;
        long now = nanoTime.getAsLong();
        synchronized (lock) {
            if (service.restoredWarningAt != null && now - service.restoredWarningAt < RESTORED_WARNING_NANOS) { return; }
            service.restoredWarningAt = now;
        }
        log(new LogRecord(Level.WARNING, "Something other than UltiTools changed " + slots
                + (slots == 1 ? " slot" : " slots") + " of a chest screen of " + service.owner() + " shown to "
                + session.viewer().getName() + ". The screen was restored; check the items of this player."
                + " Look for a plugin that sorts or moves items in open inventories and make it skip this screen."
                + " Further changes to screens of " + service.owner() + " are not reported for 10 minutes."));
    }

    private RuntimeGridSession ownGrid(GridSession session) {
        Objects.requireNonNull(session, "session");
        if (!(session instanceof RuntimeGridSession grid) || !grid.runtime.equals(this)) {
            throw new IllegalArgumentException("Session belongs to another UI runtime");
        }
        return grid;
    }

    void redraw(SlotContainer container) {
        // Every view closes during a server stop, and the disabled plugin can no longer register viewer tasks.
        if (shutdownBudgetNanos != null) { return; }
        List<RuntimeGridSession> watching;
        synchronized (lock) {
            watching = sessions.stream().filter(RuntimeGridSession.class::isInstance)
                    .map(RuntimeGridSession.class::cast).filter(grid -> grid.isOpenLocked() && grid.backend != null
                            && RuntimeGridSession.boundContainers(grid.renderedLocked()).contains(container)).toList();
        }
        watching.forEach(grid -> grid.dispatch(grid::redraw));
    }

    /** Covers the interval between admission and the first visible dialog ticket.
     * @since 7.15.0 */
    @ApiStatus.Experimental
    public void interruptOpeningPages(Player player, CloseCause cause) {
        List<RuntimeSession<?>> opening;
        synchronized (lock) {
            opening = sessions.stream().filter(s -> s instanceof RuntimePageSession<?, ?>
                    && s.viewer == player && !s.wasShown()).toList(); // NOPMD - connection identity
        }
        opening.forEach(session -> session.interrupt(cause));
    }

    long nowNanos() { return nanoTime.getAsLong(); }

    boolean isServerThread() { return Thread.currentThread().equals(serverThread); }
    void checkThread() {
        if (!isServerThread()) { throw new IllegalStateException("UI operation requires the server thread"); }
    }
    void warn(String owner, String message, Throwable failure) {
        LogRecord record = new LogRecord(Level.WARNING, message + " for owner " + owner);
        record.setThrown(failure);
        log(record);
    }
    void log(LogRecord record) {
        record.setLoggerName(logger.getName());
        logger.log(record);
    }
    static void rethrowFatal(Throwable failure) {
        if (failure instanceof VirtualMachineError fatal) { throw fatal; }
    }

    /** Starts one shared storage-wait budget for the complete server stop; repeated calls never extend it. */
    public void beginShutdown() {
        checkThread();
        if (shutdownBudgetNanos == null) { shutdownBudgetNanos = unloadWaitNanos; }
    }

    @Override public void close() {
        beginShutdown();
        List<RuntimeUiService> services;
        synchronized (lock) {
            if (closed) { return; }
            closed = true;
            services = List.copyOf(owners);
        }
        RuntimeCleanup cleanup = new RuntimeCleanup(this, "UI runtime");
        try {
            services.forEach(service -> cleanup.run("Owner unload failed", () -> unloadService(service)));
        } finally {
            try { cleanup.run("Global pump close failed", pump::close); } finally {
                synchronized (lock) { lanes.clear(); }
            }
        }
        cleanup.finish();
    }

    private static final class BackendEntry {
        private final UiBackend backend;
        private final int priority;
        BackendEntry(UiBackend backend, int priority) { this.backend = backend; this.priority = priority; }
        UiBackend backend() { return backend; }
        int priority() { return priority; }
    }
}
