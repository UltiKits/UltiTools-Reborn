package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.dialog.panel.PanelTheme;
import com.ultikits.ultitools.ui.dialog.panel.PanelPresenter;
import com.ultikits.ultitools.ui.layout.Theme;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import java.util.Map;
import com.ultikits.ultitools.ui.UiIcon;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.DialogInstancesProvider;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import net.kyori.adventure.text.Component;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PaperDialogPresenterTest {
    @Test
    void emptyChoiceUsesTheNativeNoticeActionForEscape() {
        var back = Component.text("Back");
        var model = new DialogModel(Component.text("Empty"), List.of(Component.text("None")), List.of(),
                List.of(new DialogModel.Button(back, null, new ButtonRole.Cancel())), null, DialogModel.Kind.EXIT_ONLY, true);
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class, RETURNS_SELF);
        var button = mock(ActionButton.Builder.class, RETURNS_SELF);
        var action = mock(ActionButton.class);
        when(provider.dialogBaseBuilder(model.title())).thenReturn(base);
        when(provider.actionButtonBuilder(back)).thenReturn(button);
        when(button.build()).thenReturn(action);
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(mock(Dialog.class));
            new PaperDialogPresenter().show(mock(Player.class), model, mock(DialogTicket.class));
        }
        verify(base).canCloseWithEscape(true);
        verify(provider).notice(action);
        verify(provider, never()).multiAction(anyList());
    }

    @Test
    void packedChoiceWithDynamicTextUsesDetailLinesAndResolvedServerInk() {
        var next = Component.text("Next");
        var detail = Component.text("From 1");
        var pick = new DialogModel.Button(next, null, new ButtonRole.Pick(0), Tone.DEFAULT, null, detail);
        var model = new DialogModel(Component.text("Pick"), List.of(Component.translatable("key.jump")), List.of(),
                List.of(pick), null, DialogModel.Kind.MULTI_ACTION, true).inherit(Theme.serverOr(Theme.LIGHT));
        var ticket = mock(DialogTicket.class);
        when(ticket.detailLines()).thenReturn(true);
        var presenter = new PanelPresenter(PanelTheme.read(Map.of("text", "#abcdef"), ignored -> {}));
        var provider = mock(DialogInstancesProvider.class);
        when(provider.dialogBaseBuilder(any())).thenReturn(mock(DialogBase.Builder.class, RETURNS_SELF));
        when(provider.actionButtonBuilder(any())).thenReturn(mock(ActionButton.Builder.class, RETURNS_SELF));
        when(provider.multiAction(anyList())).thenReturn(mock(MultiActionType.Builder.class, RETURNS_SELF));
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(mock(Dialog.class));
            assertThat(presenter.tryShow(mock(Player.class), model, ticket)).isNull();
        }
        var line = Component.empty().append(next).append(Component.text(" · ")).append(detail);
        verify(provider).plainMessageDialogBody(line.color(TextColor.color(0xabcdef)).shadowColor(ShadowColor.none()));
        verify(provider).actionButtonBuilder(next.shadowColor(ShadowColor.none()));
    }

    @ParameterizedTest
    @CsvSource({"106,3,38", "194,4,56", "282,12,56"})
    void multilineWireGeometry(int width, int lines, int height) {
        var provider = mock(DialogInstancesProvider.class);
        var builder = mock(io.papermc.paper.registry.data.dialog.input.TextDialogInput.Builder.class, RETURNS_SELF);
        String value = "公告\n" + "W".repeat(77);
        var text = new DialogModel.Text("i0", Component.empty(), value, 80, lines, width);
        when(provider.textBuilder(anyString(),any())).thenReturn(builder);
        try (var factory = mockStatic(DialogInstancesProvider.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            PaperDialogPresenter.text(text,true);
            verify(provider).multilineOptions(81,height);
            PaperDialogPresenter.text(text,false);
            verify(builder,times(2)).width(width);
            verify(provider).multilineOptions(81,9*lines+8);
        }
    }

    /** Without a value the client derives the height from the lines, as before 7.10.0. */
    @ParameterizedTest
    @CsvSource({"256,60,", "257,16,", "257,17,152", "8192,400,152"})
    void longTextBox_isAtMostSixteenLinesHigh(int maxLength, int maxLines, Integer height) {
        assertThat(PaperDialogPresenter.boxHeight(new DialogModel.Text("i0", Component.empty(), "", maxLength, maxLines)))
                .isEqualTo(height);
    }

    @Test
    void airCannotBeAnIcon() {
        assertThatThrownBy(() -> UiIcon.item(Material.AIR)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void panelKeepsPageAndTokenPolicy(boolean page) {
        var label = Component.text("Pick");
        var pick = new DialogModel.Button(label, null, new ButtonRole.Pick(0));
        var exit = new DialogModel.Button(label, null, new ButtonRole.Cancel());
        var model = new DialogModel(label, List.of(), List.of(), List.of(pick), exit,
                DialogModel.Kind.MULTI_ACTION, true);
        var panel = new PanelLayout(PanelTheme.read(Map.of(), warning -> { throw new AssertionError(warning); })).layout(model).page();
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class, RETURNS_SELF);
        var layout = mock(MultiActionType.Builder.class, RETURNS_SELF);
        when(provider.dialogBaseBuilder(panel.title())).thenReturn(base);
        when(provider.actionButtonBuilder(any())).thenReturn(mock(ActionButton.Builder.class, RETURNS_SELF));
        when(provider.multiAction(anyList())).thenReturn(layout);
        var viewer = mock(Player.class);
        var dialog = mock(Dialog.class);
        var ticket = mock(DialogTicket.class);
        when(ticket.isPage()).thenReturn(page);
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(dialog);
            new PaperDialogPresenter().showPanel(viewer, panel, ticket);
        }
        verify(viewer).showDialog(dialog);
        verify(layout).exitAction(any());
        verify(base).canCloseWithEscape(true);
        verify(base).pause(false);
        verifyPolicy(provider, base, page);
    }

    @ParameterizedTest
    @CsvSource({"1,false", "2,false", "3,false", "1,true", "2,true", "3,true"})
    void showPassesTextAndLayoutToPaper(int columns, boolean page) {
        var title = Component.text("Pick");
        var status = Component.text("Done");
        var summary = Component.text("1/3");
        var detail = Component.text("World");
        var pick = new DialogModel.Button(title, null, new ButtonRole.Pick(0), Tone.DEFAULT, null, detail);
        var exit = new DialogModel.Button(title, null, new ButtonRole.Cancel(), Tone.DEFAULT, null, null);
        var model = new DialogModel(title, List.of(), List.of(), List.of(pick), exit, DialogModel.Kind.MULTI_ACTION,
                false, null, summary, status, columns, null);
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class, RETURNS_SELF);
        var button = mock(ActionButton.Builder.class, RETURNS_SELF);
        var layout = mock(MultiActionType.Builder.class, RETURNS_SELF);
        when(provider.dialogBaseBuilder(title)).thenReturn(base);
        when(provider.actionButtonBuilder(any())).thenReturn(button);
        when(provider.multiAction(anyList())).thenReturn(layout);
        // Stop at the registry boundary. Creating a Dialog needs a live server.
        var stop = new IllegalStateException("layout captured");
        when(layout.build()).thenThrow(stop);
        var ticket = mock(DialogTicket.class);
        when(ticket.isPage()).thenReturn(page);
        try (var factory = mockStatic(DialogInstancesProvider.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            assertThatThrownBy(() -> new PaperDialogPresenter().show(mock(Player.class), model, ticket))
                    .isSameAs(stop);
        }
        verifyPolicy(provider, base, page);
        var order = inOrder(provider);
        order.verify(provider).plainMessageDialogBody(status);
        order.verify(provider).plainMessageDialogBody(summary);
        verify(provider).actionButtonBuilder(Component.empty().append(title).append(Component.text(" · ")).append(detail));
        verify(layout).columns(columns);
        if (columns == 3) {
            verify(button).width(100);
        } else {
            verify(button, never()).width(anyInt());
        }
    }

    @Test void panelFormUsesOneSubmitAndOneFooterExitWithMatchingWidths() {
        var title = Component.text("Submit");
        var hint = Component.text("Full label");
        var submit = new DialogModel.Button(title, hint, new ButtonRole.Submit());
        var leave = new DialogModel.Button(Component.text("Leave"), null, new ButtonRole.Cancel());
        var disabled = new DialogModel.Button(Component.text("Disabled"), null, new ButtonRole.Disabled());
        var model = new DialogModel(title, List.of(), List.of(), List.of(submit, disabled), leave,
                DialogModel.Kind.MULTI_ACTION, true);
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class, RETURNS_SELF);
        var button = mock(ActionButton.Builder.class, RETURNS_SELF);
        var layout = mock(MultiActionType.Builder.class, RETURNS_SELF);
        var primary = mock(ActionButton.class);
        var exit = mock(ActionButton.class);
        when(provider.dialogBaseBuilder(title)).thenReturn(base);
        when(provider.actionButtonBuilder(any())).thenReturn(button);
        var inert = mock(ActionButton.class);
        when(button.build()).thenReturn(primary, inert, exit);
        when(provider.multiAction(List.of(primary, inert))).thenReturn(layout);
        var ticket = mock(DialogTicket.class);
        when(ticket.isPage()).thenReturn(true);
        var dialog = mock(Dialog.class);
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(dialog);
            new PaperDialogPresenter().showFormPage(mock(Player.class), model, ticket);
        }
        verify(button, times(2)).width(108);
        verify(button).width(278);
        verify(ticket, never()).payload(disabled.role());
        verify(button).tooltip(hint);
        verify(layout).columns(1);
        verify(layout).exitAction(exit);
        verify(base).canCloseWithEscape(true);
        verifyPolicy(provider, base, true);
    }

    @Test void nativeWarmupDefersRegistryAccessAndRegistersNoCallback() {
        var title = Component.text("Page");
        var leave = new PanelLayout.Action(title, null, new ButtonRole.Cancel(), 108);
        var page = new PanelLayout.Page(title, title, 300, List.of(leave), null, 1, true, true);
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class, RETURNS_SELF);
        var button = mock(ActionButton.Builder.class, RETURNS_SELF);
        var body = mock(io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody.class);
        var type = mock(MultiActionType.Builder.class, RETURNS_SELF);
        when(provider.dialogBaseBuilder(title)).thenReturn(base);
        when(provider.plainMessageDialogBody(title, 300)).thenReturn(body);
        when(provider.actionButtonBuilder(title)).thenReturn(button);
        when(button.build()).thenReturn(mock(ActionButton.class));
        when(provider.multiAction(anyList())).thenReturn(type);
        try (var factory = mockStatic(DialogInstancesProvider.class);
             var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            var register = PaperDialogPresenter.warmup(page);
            dialogs.verifyNoInteractions();
            register.run();
            dialogs.verify(() -> Dialog.create(any()));
        }
        verify(provider, never()).register(any(), any());
        verify(provider).customClick(eq(LayoutHits.KEY), any());
        verify(base).body(List.of(body));
    }

    private static void verifyPolicy(DialogInstancesProvider provider, DialogBase.Builder base,
                                     boolean page) {
        verify(provider, never()).register(any(), any());
        verify(provider, times(2)).customClick(eq(LayoutHits.KEY), any());
        verify(base).afterAction(page ? DialogBase.DialogAfterAction.NONE : DialogBase.DialogAfterAction.CLOSE);
    }
}
