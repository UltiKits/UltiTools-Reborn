package com.ultikits.ultitools.scheduling;

/**
 * What a one-shot entity task does when it falls due while its entity is only temporarily unavailable.
 * An entity that is removed for good, such as a player who quits, retires the task under either policy.
 *
 * @since 7.10.0
 */
public enum WhenUnavailable {
    /**
     * Do not wait: if Paper cannot deliver the task at its due tick, the task ends
     * {@link TaskState#RETIRED}. This is what {@link TaskContext#runLater(java.time.Duration, Runnable)} does.
     */
    RETIRE,
    /**
     * Wait: the task stays {@link TaskState#SCHEDULED} while the entity is dead or temporarily removed and
     * runs once, on the first tick on which the entity is available and alive again. For a player on the
     * death screen that is after the respawn. The body never runs while the entity is dead, not even during
     * the death animation.
     */
    DEFER
}
