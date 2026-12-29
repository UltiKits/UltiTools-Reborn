package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.ui.layout.FormPage;
import com.ultikits.ultitools.ui.layout.Node;
import io.papermc.paper.dialog.DialogResponseView;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DialogSafetyTest implements DialogPresenter.Capture {
    private final Text title = Text.plain("Shop");
    private final Form form = Form.builder(title).input(TextInput.builder("note", title).build()).build();
    private final List<String> actions = new ArrayList<>();
    private final DialogResponseView response = mock(DialogResponseView.class);
    private RuntimeFixture fixture;
    private Player viewer;
    private UiService service;
    private DialogTicket ticket;
    private DialogModel model;
    private int sent;
    private int dismissed;
    private long now;
    private Runnable whileSending = () -> { };

    @BeforeEach void setup() {
        viewer = MockBukkit.mock().addPlayer("Reader");
        fixture = new RuntimeFixture();
        service = fixture.service("Shop");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Shop"));
        fixture.register(ClockedDialogs.create(messages, this, mock(Logger.class), service.owner(), () -> now));
        when(response.getText("i0")).thenReturn("draft");
    }

    @AfterEach void cleanup() {
        try { fixture.close(); } finally { MockBukkit.unmock(); }
    }

    @Override public void present(Player p, DialogModel m, DialogTicket t, UiIntent<?> intent) { show(p, m, t); }
    @Override public void show(Player p, DialogModel m, DialogTicket t) {
        sent++;
        model = m;
        ticket = t;
        whileSending.run();
    }
    @Override public void dismiss(Player p) { dismissed++; }

    @Test void closeDuringFirstSendDismissesOnce() {
        var session = UiPage.of(0).view(i -> button(form)).on((i, a) -> UiPage.end()).show(service, viewer);
        whileSending = () -> CompletableFuture.runAsync(session::close).join();
        fixture.advanceTicks(4);
        assertEquals(1, sent);
        assertFalse(session.isOpen());
        assertEquals(1, dismissed);
        assertFalse(ticket.showing());
    }

    private Layout<String> button(Form current) {
        return FormPage.of(current, r -> "submit").below("buy", Controls.button(title, "buy")).build();
    }

    @ParameterizedTest @ValueSource(ints = {0, 1})
    void pendingActionDiscardsEarlierAndLaterClicks(int index) {
        var purchase = new CompletableFuture<Optional<Integer>>();
        UiPage.of(0).view(i -> button(form)).onAsync((i, action) -> {
            actions.add(action);
            return i == 0 ? purchase.minimalCompletionStage() : CompletableFuture.completedFuture(UiPage.end());
        }).show(service, viewer);
        fixture.advanceTicks(2);
        var old = ticket;
        var role = model.buttons().get(index).role();
        var buy = model.buttons().get(1).role();
        old.accept(role, response, viewer);
        old.accept(buy, response, viewer);
        fixture.advanceTicks(2);
        old.accept(buy, response, viewer);
        old.accept(role, response, viewer);
        assertEquals(List.of(index == 0 ? "submit" : "buy"), actions);
        purchase.complete(UiPage.next(1));
        fixture.advanceTicks(3);
        assertEquals(2, sent);
        assertEquals(1, actions.size());
        ticket.accept(buy, response, viewer);
        fixture.advanceTicks(2);
        assertEquals(1, actions.size());
        now += 300_000_000L;
        old.accept(buy, response, viewer);
        fixture.advanceTicks(2);
        assertEquals(1, actions.size());
        ticket.accept(buy, response, viewer);
        fixture.advanceTicks(2);
        assertEquals(2, actions.size());
    }

    @Test void pendingActionResetsStableLayoutTargets() {
        var pending = new CompletableFuture<Optional<Integer>>();
        var layout = Layout.<String>builder(title).root(Node.target(title, "buy", Node.<String>text(title)).key("buy")).build();
        UiPage.of(0).view(i -> layout).onAsync((i, action) -> {
            actions.add(action);
            return pending;
        }).show(service, viewer);
        fixture.advanceTicks(2);
        var pick = new ButtonRole.Pick(0);
        var original = ticket;
        original.accept(pick, null, viewer);
        original.accept(pick, null, viewer);
        for (int i = 0; i < 5; i++) {
            fixture.advanceTicks(1);
            original.accept(pick, null, viewer);
        }
        assertEquals(List.of("buy"), actions);
        pending.complete(UiPage.next(1));
        fixture.advanceTicks(2);
        assertEquals(2, sent);
        ticket.accept(pick, null, viewer);
        fixture.advanceTicks(2);
        assertEquals(List.of("buy"), actions);
        now += 300_000_000L;
        original.accept(pick, null, viewer);
        fixture.advanceTicks(1);
        assertEquals(List.of("buy"), actions);
        ticket.accept(pick, null, viewer);
        fixture.advanceTicks(2);
        assertEquals(List.of("buy", "buy"), actions);
    }

    @Test void synchronousRepeatsRedrawOncePerTickAndStopAtANewForm() {
        var other = Form.builder(title).input(TextInput.builder("note", title).build()).build();
        UiPage.of(0).view(i -> button(i < 4 ? form : other)).on((i, action) -> {
            actions.add(action);
            return UiPage.next(i + 1);
        }).show(service, viewer);
        fixture.advanceTicks(2);
        var buy = model.buttons().get(1).role();
        for (int i = 0; i < 64; i++) ticket.accept(buy, response, viewer);
        for (int tick = 1; tick <= 4; tick++) {
            fixture.advanceTicks(1);
            assertEquals(tick + 1, sent);
        }
        fixture.advanceTicks(4);
        assertEquals(4, actions.size());
    }
}
