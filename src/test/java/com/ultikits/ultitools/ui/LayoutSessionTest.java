package com.ultikits.ultitools.ui;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.*;
import com.ultikits.ultitools.ui.layout.*;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.*;
import org.mockbukkit.mockbukkit.MockBukkit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class LayoutSessionTest implements DialogPresenter {
    private final List<DialogTicket> tickets = new ArrayList<>();
    private final List<Integer> values = new ArrayList<>();
    private Player viewer;
    private RuntimeFixture fixture;
    private UiService service;
    private long now;

    @BeforeEach void setup() {
        viewer = MockBukkit.mock().addPlayer("Reader");
        fixture = new RuntimeFixture();
        service = fixture.service("LayoutOwner");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("label"));
        fixture.register(ClockedDialogs.create(messages, this, mock(Logger.class), service.owner(), () -> now));
    }

    @AfterEach void cleanup() {
        try { fixture.close(); } finally { MockBukkit.unmock(); }
    }

    @Override public void show(Player player, DialogModel model, DialogTicket ticket) { tickets.add(ticket); }
    @Override public void dismiss(Player player) { /* No client window in this fixture. */ }

    @Test void sellingTheLastItemKeepsThePageUsable() {
        var label = Text.plain("Stock");
        var session = UiPage.of(1).view(count -> {
            var stock = java.util.Collections.nCopies(count, label);
            return Layout.<Integer>builder(label).root(Node.column(1,
                    Controls.tabs(stock, 0, i -> i), Controls.radio(stock, -1, i -> i),
                    StepBar.of(stock, 0), ProgressBar.of((double) count / count),
                    BarChart.of(java.util.Collections.nCopies(count, BarChart.Bar.of(label, count))),
                    PopupMenu.builder(label, java.util.Collections.nCopies(count, SelectCard.of(label, 1)))
                            .dismiss(label, 2).build()))
                    .fallback(Choice.<Integer>builder(label).option(42, label).build()).build();
        }).on((count, action) -> count == 1 ? UiPage.next(0) : UiPage.end()).show(service, viewer);
        fixture.advanceTicks(3);
        tickets.getFirst().accept(new ButtonRole.Pick(0), null, viewer);
        fixture.advanceTicks(3);
        assertThat(session.isOpen()).isTrue();
        assertThat(tickets).hasSize(2);
        now += java.time.Duration.ofSeconds(1).toNanos();
        tickets.getLast().accept(new ButtonRole.Pick(0), null, viewer);
        fixture.advanceTicks(3);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
    }

    @Test void fallbackEntersTheOrdinaryFrameAndStillAcceptsOnlyOneAnswer() {
        var label = Text.plain("Choose");
        var layout = Layout.<Integer>builder(label).root(Node.text(label))
                .fallback(Choice.<Integer>builder(label).option(42, label).build()).build();
        var session = UiPage.of(0).view(i -> layout).on((i, a) -> {
            values.add(a);
            return UiPage.end();
        }).show(service, viewer);
        fixture.advanceTicks(2);
        assertThat(tickets).hasSize(1);
        for (int i = 0; i < 2; i++) tickets.getFirst().accept(new ButtonRole.Pick(0), null, viewer);
        fixture.advanceTicks(3);
        assertThat(values).containsExactly(42);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
    }
}
