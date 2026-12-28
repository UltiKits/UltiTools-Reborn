package com.ultikits.ultitools.ui.dialog;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;

/** Boundary between the backend's lifecycle and Paper's server-owned registry. */
@ApiStatus.Internal
public interface DialogPresenter {
    /** Implemented by the in-process server itself, never selected from plugin beans.
     * @since 7.15.0 */
    @ApiStatus.Internal @ApiStatus.Experimental
    interface TestServer {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        DialogPresenter dialogs();
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        long dialogNanos();
    }

    /** @since 7.15.0 */
    @ApiStatus.Experimental
    interface Capture extends DialogPresenter {
        /** @since 7.15.0 */
        @ApiStatus.Experimental
        void present(Player viewer, DialogModel model, DialogTicket ticket,
                         com.ultikits.ultitools.ui.UiIntent<?> content);
    }
    /** Shows the model, retaining only the invalidatable ticket in button callbacks. */
    void show(Player viewer, DialogModel model, DialogTicket ticket);
    /** Dismisses the viewer's currently showing dialog. */
    void dismiss(Player viewer);
}
