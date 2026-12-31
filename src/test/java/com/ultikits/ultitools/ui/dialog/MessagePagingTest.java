package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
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
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class MessagePagingTest {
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
