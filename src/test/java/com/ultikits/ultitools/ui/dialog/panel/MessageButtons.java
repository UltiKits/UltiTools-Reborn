package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.DialogModel;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Theme;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;

/** Expose real message pages to the pack raster tests. */
public final class MessageButtons {
    private MessageButtons() {}

    public static List<PanelLayout.MessagePage> pages(BuildScope viewer, boolean confirm, boolean paged) {
        return pages(viewer,confirm,paged,false);
    }

    public static List<PanelLayout.MessagePage> standaloneConfirmation(BuildScope viewer) {
        return pages(viewer,true,true,true);
    }

    private static List<PanelLayout.MessagePage> pages(BuildScope viewer, boolean confirm, boolean paged, boolean standalone) {
        var yes = new DialogModel.Button(Component.text("Save"),null,new ButtonRole.Yes(),Tone.DANGER,null,null);
        var no = new DialogModel.Button(Component.text("Back"),null,new ButtonRole.No());
        var ok = new DialogModel.Button(Component.text("Done"),null,new ButtonRole.Ack());
        var exit = new DialogModel.Button(Component.text("Leave"),null,new ButtonRole.Cancel());
        var body = Component.text(paged ? "Line\n".repeat(9) : "Line");
        var actions = standalone ? List.of(yes,no) : confirm ? List.of(no,yes) : List.of(ok);
        var model = new DialogModel(Component.text("Town"),List.of(body),List.of(),actions,
                standalone ? null : exit,standalone ? DialogModel.Kind.CONFIRMATION : DialogModel.Kind.MULTI_ACTION,
                true,null,null,null,actions.size(),
                viewer.theme()==Theme.DARK ? null : viewer.theme());
        return new PanelLayout(PanelTheme.read(Map.of(),ignored -> {})).messages(model,viewer);
    }
}
