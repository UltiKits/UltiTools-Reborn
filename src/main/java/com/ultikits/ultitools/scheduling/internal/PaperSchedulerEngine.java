package com.ultikits.ultitools.scheduling.internal;

import com.ultikits.ultitools.scheduling.Scheduler;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.ApiStatus;

/** Creates and retires independent task owners on Paper. */
@ApiStatus.Internal
public final class PaperSchedulerEngine {
    final Logger logger;
    final PaperBackend backend;
    final Consumer<Thread> serialStarter;

    /** Creates an engine for the host plugin, logger and single-delivery backend. */
    public PaperSchedulerEngine(Plugin plugin, Logger logger, PaperBackend backend) {
        this(logger, backend, Thread::start);
        Objects.requireNonNull(plugin, "plugin");
    }

    /**
     * Creates an engine whose backend needs no host plugin, such as one with a clock of its own.
     *
     * @param serialStarter receives the unstarted thread of an ordered queue that got work, and starts it
     *                      when that work is due. The caller holds the queue's monitor
     */
    public PaperSchedulerEngine(Logger logger, PaperBackend backend, Consumer<Thread> serialStarter) {
        this.logger = Objects.requireNonNull(logger, "logger");
        this.backend = Objects.requireNonNull(backend, "backend");
        this.serialStarter = Objects.requireNonNull(serialStarter, "serialStarter");
    }

    /** Creates a new owner, independent even from owners with the same diagnostic name. */
    public Scheduler newOwner(String ownerName) {
        return new OwnedScheduler(this, Objects.requireNonNull(ownerName, "ownerName"));
    }

    /** Retires an owner that has no unload allowance, dropping any ordered work that has not started. */
    public void retire(Scheduler owner) {
        owned(owner).retire();
    }

    /**
     * Retires an owner without interrupting already running one-shot work. Ordered work accepted
     * by {@link Scheduler#serial(String)} may first finish within {@code wait}.
     */
    public void retire(Scheduler owner, UnloadWait wait) {
        owned(owner).retire(Objects.requireNonNull(wait, "wait"));
    }

    /**
     * The first part of {@link #retire(Scheduler, UnloadWait)}: finishes the ordered work, after which only
     * the owner's other contexts take tasks. For services of the owner that must outlive that work.
     */
    public void finishQueues(Scheduler owner, UnloadWait wait) {
        owned(owner).finishQueues(Objects.requireNonNull(wait, "wait"));
    }

    /** Whether {@link #retire} has begun for this owner; readable from any thread. */
    public boolean isRetired(Scheduler owner) {
        return owned(owner).isRetired();
    }

    private OwnedScheduler owned(Scheduler owner) {
        if (!(owner instanceof OwnedScheduler)) {
            throw new IllegalArgumentException("Owner was not created by this engine");
        }
        OwnedScheduler owned = (OwnedScheduler) owner;
        if (owned.engine != this) { // NOPMD - Owner identity belongs to the creating engine, not its name.
            throw new IllegalArgumentException("Owner was not created by this engine");
        }
        return owned;
    }
}
