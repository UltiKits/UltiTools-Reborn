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
import org.junit.jupiter.params.provider.ValueSource;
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

    @Test void firstPageAndBothNavigationLabelsAreCheckedBeforeCreatingPaperButtons() {
        var presenter = new PaperDialogPresenter();
        var player = mock(Player.class);
        var ticket = mock(DialogTicket.class);
        for (var first : List.of(message(BIG,OK,OK),message(OK,BIG,OK),message(OK,OK,BIG))) {
            assertThatThrownBy(() -> presenter.showPages(player,List.of(first,message(OK,OK,OK)),ticket))
                    .isInstanceOf(DialogTextLimit.class).hasMessageContaining("65538");
        }
        verifyNoInteractions(player,ticket);
    }

    @ParameterizedTest @ValueSource(booleans = {false,true})
    void oversizedSecondPageNeverReachesPaperOrLeavesAStuckTicket(boolean flow) {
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
            new PaperDialogPresenter().showPages(player,List.of(message(OK,OK,OK),message(BIG,OK,OK)),ticket);
            ticket.shown();
            ticket.turn(tokens(provider,3).getLast());
            verify(player).showDialog(dialog);
            verify(provider,times(3)).actionButtonBuilder(any());
            if (flow) verify(callbacks).interrupted(CloseCause.OTHER);
            else verify(callbacks).closed(CloseReason.UNSUPPORTED);
            verifyNoMoreInteractions(callbacks);
            verify(logger).warning(argThat((String line) -> line.contains("probe") && line.contains("65538") && !line.contains("汉")));
            assertThat(ticket.invalidate()).isTrue();
        }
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
