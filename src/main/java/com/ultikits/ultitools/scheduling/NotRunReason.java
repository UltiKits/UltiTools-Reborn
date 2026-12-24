package com.ultikits.ultitools.scheduling;

/**
 * Why a task submitted with {@link TaskContext#runOrElse} will never run.
 * Constants may be added in a minor release, so a {@code switch} over them needs a default branch.
 *
 * @since 7.10.0
 */
public enum NotRunReason {
    /** {@link TaskHandle#cancel()} was called before the task started. */
    CANCELLED,
    /** The owning module was unloaded, or the owning external plugin disconnected, before the task started. */
    OWNER_UNLOADED,
    /**
     * The entity was unavailable: removed for good, such as a player who quit, or temporarily removed at
     * the due tick, such as a player on the death screen.
     */
    ENTITY_UNAVAILABLE,
    /** The server refused the submission, for example because UltiTools is already disabled. */
    SUBMISSION_FAILED
}
