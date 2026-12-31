package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.CloseCause;
import com.ultikits.ultitools.ui.CloseReason;
import com.ultikits.ultitools.ui.Confirm;
import com.ultikits.ultitools.ui.UiBackend;
import com.ultikits.ultitools.ui.UiSession;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
import com.ultikits.ultitools.ui.dialog.panel.PanelPresenter;
import com.ultikits.ultitools.ui.dialog.panel.PanelTheme;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.*;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class MessagePagingTest {
    private static final Component BIG = Component.text("汉".repeat(21846));
    private static final Component OK = Component.text("OK");

    private static PanelLayout.MessagePage message(Component body, Component previous, Component next) {
        var answer = new PanelLayout.Action(OK,null,new ButtonRole.Ack(),94);
        var page = new PanelLayout.Page(OK,body,300,List.of(answer),null,3,true,true);
        return new PanelLayout.MessagePage(page,previous,next);
    }

    private static PanelLayout.MessagePage confirmationPage(Component noLabel) {
        var yes = new PanelLayout.Action(OK,null,new ButtonRole.Yes(),94);
        var no = new PanelLayout.Action(noLabel,null,new ButtonRole.No(),286);
        var page = new PanelLayout.Page(OK,OK,300,List.of(yes),no,3,true,false);
        return new PanelLayout.MessagePage(page,OK,OK);
    }

    @Test void firstPageAndBothNavigationLabelsAreCheckedBeforeCreatingPaperButtons() {
        var presenter = new PaperDialogPresenter();
        var player = mock(Player.class);
        var ticket = mock(DialogTicket.class);
        for (var first : List.of(message(BIG,OK,OK),message(OK,BIG,OK),message(OK,OK,BIG),confirmationPage(BIG))) {
            assertThatThrownBy(() -> presenter.showPages(player,List.of(first,message(OK,OK,OK)),ticket))
                    .isInstanceOf(DialogTextLimit.class).hasMessageContaining("65538");
        }
        verifyNoInteractions(player,ticket);
    }

    @ParameterizedTest @CsvSource({"false, false", "true, false", "false, true"})
    void oversizedSecondPageNeverReachesPaperOrLeavesAStuckTicket(boolean flow, boolean noAsExit) {
        var player = mock(Player.class);
        var logger = mock(Logger.class);
        @SuppressWarnings("unchecked") UiBackend.BackendCallbacks<Boolean> callbacks = mock(UiBackend.BackendCallbacks.class);
        @SuppressWarnings("unchecked") UiSession<Boolean> session = mock(UiSession.class);
        when(session.viewer()).thenReturn(player);
        when(session.intent()).thenReturn(Confirm.builder(Text.plain("Proceed?")).build().mapAnswer(yes -> !yes));
        var ticket = flow ? new DialogTicket(UUID.randomUUID(),"probe",logger,new AtomicReference<>(() -> {}),
                (role,view) -> { throw new AssertionError("unexpected answer"); },callbacks::interrupted,null)
                : new DialogTicket(session,callbacks,new DialogAnswers(logger),logger,"probe",null,() -> { throw new AssertionError("unexpected mapper error"); });
        var provider = mock(DialogInstancesProvider.class);
        var dialog = mock(Dialog.class);
        when(provider.dialogBaseBuilder(any())).thenReturn(mock(DialogBase.Builder.class,RETURNS_SELF));
        when(provider.plainMessageDialogBody(any(),anyInt())).thenReturn(mock(io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody.class));
        when(provider.actionButtonBuilder(any())).thenReturn(mock(ActionButton.Builder.class,RETURNS_SELF));
        when(provider.multiAction(anyList())).thenReturn(mock(MultiActionType.Builder.class,RETURNS_SELF));
        try (var factory = mockStatic(DialogInstancesProvider.class); var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(dialog);
            var pages = noAsExit ? List.of(confirmationPage(OK),confirmationPage(BIG))
                    : List.of(message(OK,OK,OK),message(BIG,OK,OK));
            new PaperDialogPresenter().showPages(player,pages,ticket);
            ticket.shown();
            int count = noAsExit ? 4 : 3;
            ticket.turn(tokens(provider,count).getLast());
            verify(player).showDialog(dialog);
            verify(provider,times(count)).actionButtonBuilder(any());
            if (flow) verify(callbacks).interrupted(CloseCause.OTHER);
            else verify(callbacks).closed(CloseReason.UNSUPPORTED);
            verifyNoMoreInteractions(callbacks);
            verify(logger).warning(argThat((String line) -> line.contains("probe") && line.contains("65538") && !line.contains("汉")));
            assertThat(ticket.invalidate()).isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource({
            "false, false, false", "false, false, true",
            "false, true, false", "false, true, true",
            "true, false, false", "true, false, true",
            "true, true, false", "true, true, true"
    })
    void confirmationBindsEscapeToTheSameButtonAfterTurning(boolean page, boolean noFirst, boolean paged) {
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        @SuppressWarnings("unchecked") UiBackend.BackendCallbacks<Boolean> callbacks = mock(UiBackend.BackendCallbacks.class);
        var ticket = confirmationTicket(page,player,callbacks);
        boolean hasLeave = page || noFirst;
        var model = confirmationModel(noFirst,hasLeave,paged);
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class,RETURNS_SELF);
        var type = mock(MultiActionType.Builder.class,RETURNS_SELF);
        var buttons = new ArrayList<ActionButton>();
        when(provider.dialogBaseBuilder(any())).thenReturn(base);
        when(provider.plainMessageDialogBody(any(),anyInt())).thenReturn(mock(io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody.class));
        when(provider.multiAction(anyList())).thenReturn(type);
        when(provider.actionButtonBuilder(any())).thenAnswer(call -> {
            var builder = mock(ActionButton.Builder.class,RETURNS_SELF);
            var button = mock(ActionButton.class);
            when(builder.build()).thenReturn(button);
            buttons.add(button);
            return builder;
        });
        var dialog = mock(Dialog.class);
        try (var factory = mockStatic(DialogInstancesProvider.class); var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(dialog);
            assertThat(new PanelPresenter(PanelTheme.read(Map.of(),ignored -> {})).tryShow(player,model,ticket)).isNull();
            ticket.shown();
            int count = hasLeave ? 3 : 2;
            var keys = tokens(provider,count + (paged ? 2 : 0));
            assertThat(ticket.button(keys.getFirst())).isEqualTo(model.buttons().getFirst().role());
            assertThat(ticket.button(keys.get(1))).isEqualTo(model.buttons().getLast().role());
            if (paged) ticket.turn(keys.getLast());
            int frames = paged ? 2 : 1;
            verify(player,times(frames)).showDialog(dialog);
            verify(base,times(frames)).canCloseWithEscape(true);
            verifyConfirmationButtons(provider,type,buttons,hasLeave,paged,count,frames);
            verifyNoInteractions(callbacks);
            var escape = ticket.button(keys.get(count-1));
            assertThat(escape).isEqualTo(hasLeave ? new ButtonRole.Cancel() : new ButtonRole.No());
            ticket.accept(escape,null,player);
            ticket.accept(escape,null,player);
            if (hasLeave) verify(callbacks).closed(CloseReason.PLAYER);
            else verify(callbacks).completed(false);
            verifyNoMoreInteractions(callbacks);
        }
    }

    private static DialogModel confirmationModel(boolean noFirst, boolean hasLeave, boolean paged) {
        var yes = new DialogModel.Button(Component.text("Delete"),null,new ButtonRole.Yes());
        var no = new DialogModel.Button(Component.text("Keep"),null,new ButtonRole.No());
        var leave = new DialogModel.Button(Component.text("Leave"),null,new ButtonRole.Cancel());
        return new DialogModel(OK,List.of(paged ? Component.text("row\n".repeat(9)+"end") : OK),
                List.of(),noFirst ? List.of(no,yes) : List.of(yes,no),hasLeave ? leave : null,
                hasLeave ? DialogModel.Kind.MULTI_ACTION : DialogModel.Kind.CONFIRMATION,true);
    }

    private static void verifyConfirmationButtons(DialogInstancesProvider provider, MultiActionType.Builder type,
            List<ActionButton> buttons, boolean hasLeave, boolean paged, int count, int frames) {
        if (!hasLeave && !paged) {
            verify(provider).confirmation(buttons.getFirst(),buttons.get(1));
            verify(provider,never()).multiAction(anyList());
        } else {
            var exit = buttons.get(count-1);
            verify(type,times(frames)).exitAction(exit);
            verify(provider,times(frames)).multiAction(argThat(main ->
                    main.size() == count-1 + (paged ? 2 : 0) && !main.contains(exit)));
        }
    }

    private static DialogTicket confirmationTicket(boolean page, Player player, UiBackend.BackendCallbacks<Boolean> callbacks) {
        var logger = mock(Logger.class);
        if (page) return new DialogTicket(player.getUniqueId(),"probe",logger,
                new AtomicReference<>(() -> callbacks.closed(CloseReason.PLAYER)),
                (role,view) -> { throw new AssertionError("unexpected answer"); },callbacks::interrupted,null);
        @SuppressWarnings("unchecked") UiSession<Boolean> session = mock(UiSession.class);
        when(session.viewer()).thenReturn(player);
        when(session.intent()).thenReturn(Confirm.builder(Text.plain("Delete")).build());
        return new DialogTicket(session,callbacks,new DialogAnswers(logger),logger,"probe",null,
                () -> { throw new AssertionError("unexpected mapper error"); });
    }

    @Test void failedRenderClosesConfirmationWithoutLoggingContentOrAcceptingAnAnswer() {
        var viewer = mock(Player.class);
        when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
        @SuppressWarnings("unchecked") UiSession<Boolean> session = mock(UiSession.class);
        when(session.viewer()).thenReturn(viewer);
        when(session.intent()).thenReturn(Confirm.builder(Text.plain("Save?")).build());
        @SuppressWarnings("unchecked") UiBackend.BackendCallbacks<Boolean> callbacks = mock(UiBackend.BackendCallbacks.class);
        var logger = mock(Logger.class);
        var ticket = new DialogTicket(session,callbacks,new DialogAnswers(logger),logger,"probe",null,() -> {});
        ticket.shown();
        var token = ticket.turnToken(() -> { throw new IllegalStateException("private body"); });
        ticket.turn(token);
        ticket.turn(token);
        ticket.accept(new ButtonRole.Yes(),null,viewer);
        verify(callbacks).closed(CloseReason.UNSUPPORTED);
        verifyNoMoreInteractions(callbacks);
        verify(logger).warning(argThat((String line) -> line.contains("probe") && line.contains("MessagePagingTest.java:")
                && line.contains("IllegalStateException") && !line.contains("private body")));
        assertThat(ticket.invalidate()).isTrue();
    }

    @Test void pageTurnPropagatesFatalErrors() {
        @SuppressWarnings("unchecked") UiBackend.BackendCallbacks<Boolean> callbacks = mock(UiBackend.BackendCallbacks.class);
        var ticket = confirmationTicket(true,mock(Player.class),callbacks);
        ticket.shown();
        var fatal = new InternalError();
        var token = ticket.turnToken(() -> { throw fatal; });
        assertThatThrownBy(() -> ticket.turn(token)).isSameAs(fatal);
        verifyNoInteractions(callbacks);
    }

    @Test void turnsAreSingleUseAndKeepTheSameAnswerAndExit() {
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var events = new ArrayList<ButtonRole>();
        var ticket = new DialogTicket(player.getUniqueId(),"probe",mock(Logger.class),
                new AtomicReference<>(() -> events.add(new ButtonRole.Cancel())),
                (role,view) -> events.add(role),ignored -> {},null);
        var ok = new DialogModel.Button(Component.text("OK"),null,new ButtonRole.Ack());
        var exit = new DialogModel.Button(Component.text("Leave"),null,new ButtonRole.Cancel());
        var model = new DialogModel(Component.text("Town"),List.of(Component.text("row\n".repeat(17)+"end")),
                List.of(),List.of(ok),exit,DialogModel.Kind.MULTI_ACTION,true);
        var provider = mock(DialogInstancesProvider.class);
        var base = mock(DialogBase.Builder.class,RETURNS_SELF);
        var button = mock(ActionButton.Builder.class,RETURNS_SELF);
        var type = mock(MultiActionType.Builder.class,RETURNS_SELF);
        when(provider.dialogBaseBuilder(any())).thenReturn(base);
        when(provider.plainMessageDialogBody(any(),anyInt())).thenReturn(mock(io.papermc.paper.registry.data.dialog.body.PlainMessageDialogBody.class));
        when(provider.actionButtonBuilder(any())).thenReturn(button);
        when(provider.multiAction(anyList())).thenReturn(type);
        var dialog = mock(Dialog.class);
        try (var factory = mockStatic(DialogInstancesProvider.class); var dialogs = mockStatic(Dialog.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            dialogs.when(() -> Dialog.create(any())).thenReturn(dialog);
            assertThat(new PanelPresenter(PanelTheme.read(Map.of(),ignored -> {})).tryShow(player,model,ticket)).isNull();
            ticket.shown();
            var first = tokens(provider,4);
            ticket.turn(first.getLast());
            ticket.turn(first.getLast());
            ticket.turn(first.get(2));
            verify(player,times(2)).showDialog(dialog);
            var second = tokens(provider,6);
            ticket.turn(second.get(4));
            verify(player,times(3)).showDialog(dialog);
            verify(type,times(3)).columns(3);
            verify(base,times(3)).afterAction(DialogBase.DialogAfterAction.NONE);
            assertThat(events).isEmpty();
            assertThat(ticket.button(first.get(1))).isEqualTo(exit.role());
            var third = tokens(provider,8);
            ticket.accept(ticket.button(first.getFirst()),null,player);
            ticket.accept(ticket.button(first.getFirst()),null,player);
            ticket.turn(third.getLast());
            ticket.invalidate();
            ticket.turn(third.getLast());
            verify(player,times(3)).showDialog(dialog);
            assertThat(events).containsExactly(ok.role());
        }
    }

    private static List<String> tokens(DialogInstancesProvider provider, int count) {
        var payload = ArgumentCaptor.forClass(BinaryTagHolder.class);
        verify(provider,times(count)).customClick(eq(LayoutHits.KEY),payload.capture());
        return payload.getAllValues().stream().map(tag -> tag.string().split("\"")[1]).toList();
    }
}
