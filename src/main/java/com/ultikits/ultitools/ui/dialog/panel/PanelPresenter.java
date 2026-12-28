package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.dialog.DialogTicket;
import com.ultikits.ultitools.ui.dialog.PaperDialogPresenter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

@ApiStatus.Internal
public final class PanelPresenter {
    private final PanelLayout layout;
    private final PaperDialogPresenter paper = new PaperDialogPresenter();

    public PanelPresenter(PanelTheme theme) { layout = new PanelLayout(theme); }

    /** Returns null on success or the reason to use the plain presenter before sending anything. */
    public @Nullable String tryShow(Player player, DialogModel model, DialogTicket ticket) {
        var result = layout.layout(model);
        if (result.reason() != null) return result.reason();
        if (result.nativeTitle() != null) paper.showNative(player, model, ticket, result.nativeTitle());
        else paper.showPanel(player, result.page(), ticket);
        return null;
    }
}
