package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Drawing;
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
        /** Whether the capture requests the ordinary no-pack layout for this viewer.
         * @since 7.16.0 */
        @ApiStatus.Experimental
        default boolean withoutPanelPack(Player viewer) { return false; }

        /** @since 7.15.0 */
        @ApiStatus.Experimental
        void present(Player viewer, DialogModel model, DialogTicket ticket,
                         com.ultikits.ultitools.ui.UiIntent<?> content);

        /** Capture the actual drawing and its resolver for viewer-localized hit names and hints.
         * @since 7.15.0 */
        @ApiStatus.Experimental
        default void presentLayout(Player viewer, DialogModel model, DialogTicket ticket,
                                   Layout<?> layout, Drawing<?> drawing, BuildScope scope) {
            present(viewer, model, ticket, layout);
        }
    }
    /** Shows the model, using the ticket to route button clicks. */
    void show(Player viewer, DialogModel model, DialogTicket ticket);
    /** Dismisses the viewer's currently showing dialog. */
    void dismiss(Player viewer);
}
