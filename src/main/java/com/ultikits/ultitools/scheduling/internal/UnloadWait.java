package com.ultikits.ultitools.scheduling.internal;

import org.jetbrains.annotations.ApiStatus;

/** The time one unload may still spend waiting for accepted background work. */
@ApiStatus.Internal
@FunctionalInterface
public interface UnloadWait {
    /**
     * Waits on the monitor, which the caller must hold, until it is notified or the time is used up.
     * Can return early, so callers re-check their condition in a loop.
     * @return false, without waiting, when no time is left
     */
    boolean await(Object monitor) throws InterruptedException;
}
