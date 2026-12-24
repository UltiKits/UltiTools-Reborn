package com.ultikits.ultitools.ui;

import org.jetbrains.annotations.ApiStatus;

/** A shown {@link Grid}. */
@ApiStatus.NonExtendable
public interface GridSession extends UiSession<Ack> {
    /**
     * Replaces the snapshot: {@link #current()} returns {@code next} as soon as this returns. The backend is
     * told in a later task of the viewer's entity context, never inside this call; several updates made before
     * that task may reach the backend as one, the latest. A click runs the action of the snapshot the backend
     * had last been given when the click was reported (see {@link GridAction}). The title may change; a backend
     * may reopen the screen to show it, which does not end the session. Does nothing once the session is not
     * open ({@link #isOpen()}).
     * @throws IllegalArgumentException if the session is open and {@code next} has another row count
     */
    void update(Grid next);
    /** The snapshot currently shown, or the one that comes back while a question from {@link #ask} is open. */
    Grid current();

    /**
     * Same as {@link #ask(UiIntent, ShowOptions)} with intent-dependent defaults.
     * @param <R> the answer type
     * @throws IllegalArgumentException if {@code question} is a {@link Grid}
     * @throws UnsupportedOperationException from an implementation, such as a test double, that predates this method
     * @since 7.10.0
     */
    default <R> UiSession<R> ask(UiIntent<R> question) { return ask(question, ShowOptions.defaults()); }

    /**
     * Shows {@code question} (a form, choice, confirmation or notice) in place of this grid and brings the grid
     * back when the question ends. This session stays open meanwhile: only its screen is put away, so
     * {@link UiSession#result()} does not complete and {@link #update(Grid)} still works. The grid comes back with
     * the latest snapshot after the question's result has completed, so a non-async dependent attached before
     * completion can update the grid, close it, or ask again without the old picture appearing in between.
     *
     * <p>The grid comes back after an answer and after the question ends with {@link CloseReason#PLAYER},
     * {@link CloseReason#TIMED_OUT}, {@link CloseReason#CLOSED_BY_CODE} or {@link CloseReason#REPLACED} by another
     * question of this grid. If no backend supports the question it ends with {@link CloseReason#UNSUPPORTED} and
     * the grid stays as it was. The grid does not come back when
     * <ul>
     * <li>the question ends with {@link CloseReason#INTERRUPTED} (death, world change, another inventory): the
     * grid then ends with the same reason and {@link UiSession#closeCause()}, so it never covers what interrupted
     * the question;</li>
     * <li>its return is refused, because the viewer is dead or another plugin does not let the inventory open: the
     * grid ends with {@link CloseReason#INTERRUPTED} and {@link CloseCause#OPEN_REFUSED}, although the question may
     * already have an answer;</li>
     * <li>this session ends first, through {@link #close()}, its own timeout (which keeps running), the viewer
     * quitting, an intent shown with {@link UiService#show} or the owner's unload: the open question then ends with
     * the same reason. Asking from a session that is no longer open opens nothing and ends the question with this
     * session's reason.</li>
     * </ul>
     *
     * <p>Once the question has ended, the grid covers whatever is open when it comes back. To open an inventory that
     * is not an intent from a dependent of the question's result, such as another plugin's menu, {@link #close()}
     * this session first.
     *
     * <p>Real items: a bound {@link SlotContainer} keeps its items and its ledger while the question is open. This
     * session still counts as showing it, so {@link SlotContainer#isViewed()} stays true and
     * {@link ContainerSpec.Builder#endWhenUnviewed} does not end it; other viewers can go on editing it. If this
     * session ends during the question, the container is released exactly as when the grid is closed on screen.
     * Nobody holds an item on the cursor meanwhile: as on every close, the server returns the viewer's cursor item to
     * their inventory and drops any overflow at their feet. Clicks reported before the grid is back run no action.
     *
     * <p>May be called from any thread. An answer is only what the player typed or chose at that moment: check
     * balances, items and other players again before acting on it.
     * @param question what to ask; not a {@link Grid}
     * @param options options of the question only
     * @param <R> the answer type
     * @return the question's own session
     * @throws IllegalArgumentException if {@code question} is a {@link Grid}
     * @throws UnsupportedOperationException from an implementation, such as a test double, that predates this method
     * @since 7.10.0
     */
    default <R> UiSession<R> ask(UiIntent<R> question, ShowOptions options) {
        throw new UnsupportedOperationException("ask");
    }
}
