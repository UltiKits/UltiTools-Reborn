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

class LayoutOverflowTest implements DialogPresenter.Capture {
    private final Logger logger = mock(Logger.class);
    private final Text title = Text.plain("List");
    private final List<Integer> answers = new ArrayList<>();
    private RuntimeFixture fixture;
    private Player viewer;
    private UiService service;
    private UiIntent<?> shown;
    private DialogTicket ticket;
    private long now;

    @BeforeEach void setup() {
        viewer = MockBukkit.mock().addPlayer("Reader");
        fixture = new RuntimeFixture();
        service = fixture.service("Rows");
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), any(Audience.class))).thenReturn(Component.text("Row"));
        fixture.register(ClockedDialogs.create(messages, this, logger, service.owner(), () -> now));
    }

    @AfterEach void cleanup() {
        try { fixture.close(); } finally { MockBukkit.unmock(); }
    }

    @Override public void present(Player player, DialogModel model, DialogTicket current, UiIntent<?> content) {
        shown = content;
        ticket = current;
    }

    @Override public void show(Player player, DialogModel model, DialogTicket current) {
        throw new AssertionError("Expected capture");
    }

    @Override public void dismiss(Player player) { ticket = null; }

    private Layout<Integer> rows(int count) {
        var items = new ArrayList<Node<Integer>>();
        for (int i = 0; i < count; i++) items.add(Node.target(title, i, Node.space(80, 21)));
        return Layout.<Integer>builder(title).root(Node.column(0, items)).build();
    }

    private void pick(int index) {
        now += 1_000_000_000L;
        ticket.accept(new ButtonRole.Pick(index), null, viewer);
        fixture.advanceTicks(4);
    }

    @Test void directOverflowKeepsTheLastActionAndReportsTheActualBoundsOnce() {
        for (int i = 0; i < 2; i++) {
            var session = service.show(viewer, rows(8));
            fixture.advanceTicks(3);
            assertThat(session.isOpen()).isTrue();
            assertThat(shown).isInstanceOf(Choice.class);
            pick(7);
            assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(7));
        }
        verify(logger).warning(contains("root/column[7]/Target needs height 168, available 148"));
        verify(logger).warning(anyString());
    }

    @Test void pageOverflowPrefersTheExplicitAlternative() {
        var alternative = Choice.<Integer>builder(title).option(42, title).build();
        var page = rows(8).toBuilder().fallback(alternative).build();
        var session = UiPage.of(0).view(i -> page).on((i, value) -> {
            answers.add(value);
            return UiPage.end();
        }).show(service, viewer);
        fixture.advanceTicks(3);
        assertThat(session.isOpen()).isTrue();
        assertThat(shown).isSameAs(alternative);
        pick(0);
        assertThat(answers).containsExactly(42);
        verify(logger).warning(anyString());
    }

    @Test void extraRowDuringRedrawKeepsTheSameSessionUsable() {
        var session = UiPage.of(7).view(this::rows).on((count, value) -> {
            answers.add(value);
            return count == 7 ? UiPage.next(8) : UiPage.end();
        }).show(service, viewer);
        fixture.advanceTicks(3);
        assertThat(shown).isInstanceOf(Layout.class);
        pick(0);
        assertThat(session.isOpen()).isTrue();
        assertThat(shown).isInstanceOf(Choice.class);
        pick(7);
        assertThat(answers).containsExactly(0, 7);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(Ack.ACK));
        verify(logger).warning(anyString());
    }

    @Test void warningsIgnoreRowIndicesButDistinguishComponentPaths() {
        for (int i = 0; i < 100; i++) {
            var nodes = new ArrayList<Node<Integer>>();
            for (int j = 0; j < i; j++) nodes.add(Node.space(0, 0));
            nodes.add(Node.space(300 + i, 20));
            var alternative = Choice.<Integer>builder(title).option(42, title).build();
            var layout = Layout.<Integer>builder(title).root(Node.column(0, nodes)).fallback(alternative).build();
            var session = service.show(viewer, layout);
            fixture.advanceTicks(2);
            assertThat(shown).isSameAs(alternative);
            session.close();
            fixture.advanceTicks(2);
        }
        service.show(viewer, Layout.<Integer>builder(title).root(Node.row(0, Node.space(300, 20))).build());
        fixture.advanceTicks(2);
        verify(logger, times(2)).warning(anyString());
        verify(logger).warning(contains("root/column[0]/Space needs width 300, available 288"));
        verify(logger).warning(contains("root/row[0]/Space needs width 300, available 288"));
    }

    @Test void linkageErrorDuringBuildUsesTheComponentsPlainView() {
        UiComponent<Integer> component = new UiComponent<>() {
            @Override public Node<Integer> build(BuildScope scope) { throw new NoClassDefFoundError("optional"); }
            @Override public Node<Integer> buildPlain(BuildScope scope) { return Node.target(title, 9, Node.text(title)); }
        };
        var session = service.show(viewer, Layout.<Integer>builder(title).root(component).build());
        fixture.advanceTicks(3);
        assertThat(shown).isInstanceOf(Choice.class);
        pick(0);
        assertThat(session.result().toCompletableFuture()).isCompletedWithValue(new UiResult.Completed<>(9));
    }
}
