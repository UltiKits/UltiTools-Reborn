package com.ultikits.ultitools.ui.dialog;

import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LayoutFallbackTest {
    private final Text title = Text.plain("Title");
    private final BuildScope scope = new BuildScope(Theme.LIGHT, 288, Locale.CHINESE,
            (line, size, bold) -> line.length(), Object::toString);

    @Test void plainBuildIncludesFooterInOrderAndSkipsImages() {
        UiComponent<String> custom = new UiComponent<>() {
            @Override public Node<String> build(BuildScope unused) { throw new AssertionError(); }
            @Override public Node<String> buildPlain(BuildScope current) {
                return Node.text(Text.plain(current.locale().getLanguage()));
            }
        };
        var longLine = Text.plain("abc".repeat(200));
        var layout = Layout.<String>builder(title).root(Node.column(0, custom, new Node.Image<>("path", 9, 9),
                Node.row(0, Node.text(longLine), Node.button(Text.plain("保存"), "save"))))
                .footer(Node.column(0, Node.text(title), Node.button(title, "save"))).build();
        var page = (Choice<?>) LayoutFallback.pages(layout, scope).getFirst();
        assertEquals(List.of(Text.plain("zh"), longLine, title), page.body());
        assertEquals(List.of(Text.plain("保存"), title), page.options().stream().map(ChoiceOption::label).toList());
    }

    @Test void nativeControlNeedsAnExplicitAlternative() {
        var input = ToggleInput.of("test", title, true);
        var builder = Layout.<FormResponse>builder(title).root(new Node.NativeControl<>(input, 20, 20));
        assertThrows(IllegalArgumentException.class, () -> LayoutFallback.pages(builder.build(), scope));
        var form = Form.builder(title).input(input).build();
        assertSame(form, LayoutFallback.pages(builder.fallback(form).build(), scope).getFirst());
    }

    @Test void textOnlyHasAnAcknowledgement() {
        var layout = Layout.<String>builder(title).root(Node.text(title)).build();
        assertEquals(1, ((Choice<?>) LayoutFallback.pages(layout, scope).getFirst()).options().size());
    }

    @Test void navigationPreservesTicketGuardAndForwardsOnlyAction() {
        var player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        var session = mock(UiSession.class);
        when(session.viewer()).thenReturn(player);
        when(session.isOpen()).thenReturn(true);
        when(session.wasShown()).thenReturn(false, true);
        var messages = mock(Messages.class);
        when(messages.render(any(Text.class), eq(player))).thenReturn(Component.text("Label"));
        var presenter = mock(DialogPresenter.class);
        var ticket = new AtomicReference<DialogTicket>();
        doAnswer(call -> {
            DialogModel model = call.getArgument(1);
            assertInstanceOf(ButtonRole.Cancel.class, model.exit().role());
            ticket.set(call.getArgument(2));
            return null;
        }).when(presenter).show(eq(player), any(), any());
        var time = new java.util.concurrent.atomic.AtomicLong();
        var backend = new DialogBackend(messages, presenter, Logger.getAnonymousLogger(), ignored -> "Test", time::get);
        var layout = Layout.<String>builder(title).root(Node.column(0, Collections.nCopies(8, Node.text(title))))
                .footer(Node.button(title, "value")).build();
        var results = new ArrayList<String>();
        LayoutFallback.show(backend, session, layout, new AtomicReference<>(() -> results.add("exit")),
                results::add, mock(UiBackend.BackendCallbacks.class), null, scope, UiPage.Labels.DEFAULT);
        var first = ticket.get();
        first.accept(new ButtonRole.Pick(0), null, player);
        assertNotSame(first, ticket.get());
        ticket.get().accept(new ButtonRole.Pick(1), null, player);
        assertTrue(results.isEmpty());
        time.set(300_000_000);
        ticket.get().accept(new ButtonRole.Pick(1), null, player);
        assertEquals(List.of("value"), results);
    }
}
