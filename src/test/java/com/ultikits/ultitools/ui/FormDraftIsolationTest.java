package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.*;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.*;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.mockbukkit.mockbukkit.MockBukkit;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class FormDraftIsolationTest implements DialogPresenter.Capture {
    private final List<DialogModel> frames = new ArrayList<>();
    private DialogTicket ticket;
    private Player viewer;
    private RuntimeFixture fixture;

    @BeforeEach void setup() { viewer = MockBukkit.mock().addPlayer("Reader"); fixture = new RuntimeFixture(); }
    @AfterEach void cleanup() { try { fixture.close(); } finally { MockBukkit.unmock(); } }
    @Override public void present(Player p, DialogModel m, DialogTicket t, UiIntent<?> i) { show(p,m,t); }
    @Override public void show(Player p, DialogModel m, DialogTicket t) { frames.add(m); ticket = t; }
    @Override public void dismiss(Player p) { ticket = null; }

    /** Each record gets its own form, optionally sharing a field. */
    private String secondPageInitial(boolean shared, int lines) {
        var service = fixture.service("FormOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Note"));
        fixture.register(ClockedDialogs.create(messages, this, mock(Logger.class), service.owner(), () -> 0L));
        var common = TextInput.builder("note", Text.plain("Note")).maxLines(lines).build();
        UiPage.of(0).view(i -> {
            var note = shared ? common : TextInput.builder("note", Text.plain("Note")).maxLines(lines).build();
            var form = Form.builder(Text.plain("Record " + i)).input(note).build();
            return FormPage.of(form, r -> r.get(note)).below("next", Controls.button(Text.plain("Next"), "next")).build();
        }).on((i, a) -> UiPage.next(i + 1)).show(service, viewer);
        fixture.advanceTicks(2);
        var response = mock(DialogResponseView.class);
        when(response.getText("i0")).thenReturn(lines == 1 ? "for record 0" : "for\nrecord 0");
        var previous = ticket;
        var next = frames.getLast().buttons().get(1).role();
        previous.accept(next, response, viewer);
        previous.accept(next, response, viewer);
        fixture.advanceTicks(4);
        assertThat(frames).hasSize(2);
        return ((DialogModel.Text) frames.getLast().inputs().getFirst()).initial();
    }
    @Test void draftOfOneFormMustNotFillAnother() { assertThat(secondPageInitial(false,1)).isEmpty(); }
    @Test void sharedFieldStaysBlank() { assertThat(secondPageInitial(true,1)).isEmpty(); }
    @Test void differentMultilineRecord() { assertThat(secondPageInitial(false,4)).isEmpty(); }
    @Test void sharedMultilineField() { assertThat(secondPageInitial(true,4)).isEmpty(); }
}
