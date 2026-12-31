package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class DialogTextLimitTest {
    private static final String LONG = "汉".repeat(21846);
    private static final Component BIG = Component.text(LONG);
    private static final Component OK = Component.text("OK");
    private static final DialogModel.Button EXIT = new DialogModel.Button(OK, null, new ButtonRole.Cancel());
    private final Player viewer = mock(Player.class);
    private final DialogTicket ticket = mock(DialogTicket.class);
    private final PaperDialogPresenter paper = new PaperDialogPresenter();

    @Test
    void plainAndPackedFormsCheckInitialAndOptions() {
        for (var field : List.of(new DialogModel.Text("i0", OK, LONG, LONG.length(), 1),
                new DialogModel.Toggle("i0", BIG, true),
                new DialogModel.Single("i0", OK, List.of(new DialogModel.Option("0", OK, true, BIG))))) {
            var model = new DialogModel(OK, List.of(), List.of(field), List.of(EXIT), EXIT,
                    DialogModel.Kind.MULTI_ACTION, true);
            assertThatThrownBy(() -> paper.show(viewer, model, ticket)).hasMessageContaining("65538");
            assertThatThrownBy(() -> paper.showFormPage(viewer, model, ticket)).hasMessageContaining("65538");
        }
        verifyNoInteractions(viewer);
    }

    @Test
    void nativeChecksReplacementTitleAndNestedContent() {
        var plain = model(OK);
        assertThatThrownBy(() -> paper.showNative(viewer, plain, ticket, BIG)).hasMessageContaining("65538");
        for (var value : List.of(OK.append(BIG), OK.hoverEvent(HoverEvent.showText(BIG)),
                Component.translatable("test", BIG), Component.translatable("test", LONG))) {
            assertThatThrownBy(() -> paper.show(viewer, model(value), ticket)).hasMessageContaining("65538");
        }
        verifyNoInteractions(viewer);
    }

    private static DialogModel model(Component line) {
        return new DialogModel(OK, List.of(line), List.of(), List.of(EXIT), null, DialogModel.Kind.NOTICE, true);
    }

    @Test
    void panelExitTooltipCountsSurrogatesAndModifiedNull() {
        var hint = Component.text("😀".repeat(10922) + "aa\0");
        var exit = new PanelLayout.Action(OK, hint, new ButtonRole.Cancel(), 100);
        var page = new PanelLayout.Page(OK, OK, 100, List.of(), exit, 1, true, false);
        assertThatThrownBy(() -> paper.showPanel(viewer, page, ticket)).hasMessageContaining("65536");
        verifyNoInteractions(viewer);
    }
}
