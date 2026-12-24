package com.ultikits.ultitools.ui;

/**
 * The previous container of a key ended without an answer from its {@link ContainerStore}, and the store has still
 * not answered. Loading now could read contents that the pending write is about to replace, so
 * {@link UiService#container(String, java.util.function.Supplier)} fails with this until the store answers.
 *
 * @since 7.10.0
 */
public class CommitPendingException extends IllegalStateException {
    private static final long serialVersionUID = 1L;

    /** @param message names the owner's key whose save is unanswered */
    public CommitPendingException(String message) { super(message); }
}
