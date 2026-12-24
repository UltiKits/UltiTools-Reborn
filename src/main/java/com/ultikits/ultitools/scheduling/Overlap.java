package com.ultikits.ultitools.scheduling;

/**
 * What a repeating {@code @Scheduled} method does when a run is due while the previous one has not
 * finished.
 *
 * @since 7.10.0
 */
public enum Overlap {
    /**
     * The due run is neither dropped nor checked against the previous one. This is the behavior of
     * every {@code @Scheduled} method before 7.10.0: slow config-bound asynchronous runs can overlap,
     * and a late run of a literal asynchronous period starts as soon as the previous one ends.
     */
    ALLOW,
    /**
     * The due run is dropped, not queued. The next attempt is one period later. A run that was
     * already handed to a worker but has not started counts as unfinished.
     */
    SKIP
}
