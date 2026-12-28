package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.UiIcon;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.DialogInstancesProvider;
import io.papermc.paper.registry.data.dialog.type.MultiActionType;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PaperDialogPresenterTest {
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
    @CsvSource({"1,false,false", "2,false,false", "3,false,false", "1,true,false", "2,true,true", "3,true,true"})
    void showPassesTextAndLayoutToPaper(int columns, boolean page, boolean guarded) {
        var title = Component.text("Pick");
        var status = Component.text("Done");
        var summary = Component.text("1/3");
        var detail = Component.text("World");
        var pick = new DialogModel.Button(title, null, new ButtonRole.Pick(0), Tone.DEFAULT, null, detail);
        var exit = new DialogModel.Button(title, null, new ButtonRole.Cancel(), Tone.DEFAULT, null, null);
        var model = new DialogModel(title, List.of(), List.of(), List.of(pick), exit, DialogModel.Kind.MULTI_ACTION,
                false, null, summary, status, columns);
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
        when(ticket.guardsAnswers()).thenReturn(guarded);
        try (var factory = mockStatic(DialogInstancesProvider.class)) {
            factory.when(DialogInstancesProvider::instance).thenReturn(provider);
            assertThatThrownBy(() -> new PaperDialogPresenter().show(mock(Player.class), model, ticket))
                    .isSameAs(stop);
        }
        verify(base).afterAction(page ? DialogBase.DialogAfterAction.NONE : DialogBase.DialogAfterAction.CLOSE);
        var options = ArgumentCaptor.forClass(ClickCallback.Options.class);
        verify(provider, times(2)).register(any(), options.capture());
        assertThat(options.getAllValues()).extracting(ClickCallback.Options::uses)
                .containsExactly(guarded ? ClickCallback.UNLIMITED_USES : 1, 1);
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
}
