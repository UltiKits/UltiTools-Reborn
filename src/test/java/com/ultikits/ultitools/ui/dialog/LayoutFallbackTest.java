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
            (runs, size) -> runs.stream().mapToInt(run -> run.text().length()).sum(), text -> ((Text.Literal) text).component());

    @Test void transparentImageKeepsItsAlternativeWithoutAPlate() {
        var label = Text.plain("Star");
        var art = new PixelArt<String>(new int[][]{{PixelArt.TRANSPARENT}},4,label);
        var layout = Layout.<String>builder(title).appearance(Layout.Appearance.FULL)
                .contentFill(false).backgroundImage("bay").root(art).build();
        var page = (Choice<?>) LayoutFallback.pages(layout, scope).getFirst();
        assertEquals(List.of(label), page.body());
    }

    @Test void plainPageIgnoresBoxDecorationAndConstraints() {
        var style = Style.builder().minWidth(288).margin(4).paddingLeft(5)
                .verticalGradient(1,2).border(4).borderWidth(3).shadowColor(5).topRightRadius(4).build();
        var layout = Layout.<String>builder(title).root(Node.box(style, Controls.button(title,"go"))).build();
        var page = (Choice<?>) LayoutFallback.pages(layout, scope).getFirst();
        assertEquals(title, page.options().getFirst().label());
    }

    @Test void plainBuildIncludesFooterInOrderAndSkipsImages() {
        UiComponent<String> custom = new UiComponent<>() {
            @Override public Node<String> build(BuildScope unused) { throw new AssertionError(); }
            @Override public Node<String> buildPlain(BuildScope current) {
                return Node.text(Text.plain(current.locale().getLanguage()));
            }
        };
        var longLine = Text.plain("abc".repeat(200));
        var layout = Layout.<String>builder(title).root(Node.column(0, custom, new Node.Image<>("path", 9, 9),
                Node.row(0, Node.text(longLine), Controls.button(Text.plain("保存"), "save"))))
                .footer(Node.column(0, Node.text(title), Controls.button(title, "save"))).build();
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
                .footer(Controls.button(title, "value")).build();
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
    @Test void nestedActionsAndHintsSurvive() {
        var root = Node.<String>column(0,
                new Node.Target<>(Text.plain("Open Alex"), "open", null, null,
                        Node.row(0, Node.text(Text.plain("Alex, level 12")), Controls.button(Text.plain("Remove"), "remove"))),
                new Node.Target<>(Text.plain("Buy sword"), "buy", null, null,
                        Node.column(0, Node.text(Text.plain("Iron sword")), Node.text(Text.plain("250 coins")))),
                new Node.Target<>(Text.plain("Capacity"), null, Text.plain("12 of 20"), null,
                        new Node.Image<>("icon", 8, 8)));
        var page = (Choice<?>) LayoutFallback.pages(Layout.<String>builder(title).root(root).build(), scope).getFirst();
        assertEquals(List.of(Text.plain("Open Alex"), Text.plain("Remove"), Text.plain("Buy sword")),
                page.options().stream().map(ChoiceOption::label).toList());
        assertEquals(Text.plain("Alex, level 12"), page.options().getFirst().tooltip());
        assertEquals("Iron sword 250 coins", plain(page.options().getLast().tooltip()));
        assertEquals(List.of(Text.plain("Capacity"), Text.plain("12 of 20")), page.body());
    }

    private static String plain(Text value) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(((Text.Literal) value).component());
    }

    @Test void rowsCardsAndIconsKeepTheirStyledContent() {
        var red = Component.text("VIP", net.kyori.adventure.text.format.NamedTextColor.RED);
        var blue = Component.text("说明", net.kyori.adventure.text.format.NamedTextColor.BLUE);
        var root = Node.<String>column(0,
                new Node.Target<>(Text.plain("Steve"), "row", null, null, Node.text(Text.plain("* Steve | 12 |\nOnline"))),
                new Node.Target<>(Text.plain("VIP"), "card", null, null, Node.column(0,
                        Node.text(Text.plain("[x]")), Node.text(Text.literal(red)), Node.text(Text.literal(blue)))),
                new Node.Target<>(Text.plain("关闭"), "close", Text.literal(red), null, Node.text(Text.plain("×"))));
        var options = ((Choice<?>) LayoutFallback.pages(Layout.<String>builder(title).root(root).build(), scope)
                .getFirst()).options();
        assertEquals("* Steve | 12 | Online", plain(options.getFirst().label()));
        assertEquals("[x] VIP 说明", plain(options.get(1).label()));
        var children = ((Text.Literal) options.get(1).label()).component().children();
        assertTrue(children.containsAll(List.of(red, blue)));
        assertEquals("关闭", plain(options.getLast().label()));
        assertTrue(((Text.Literal) options.getLast().tooltip()).component().children().contains(red));
        assertTrue(plain(options.getLast().tooltip()).contains("×"));
    }

    @Test void styledBodyAndButtonKeepBothColorsWithoutSyntheticHover() {
        var red = Component.text("VIP", net.kyori.adventure.text.format.NamedTextColor.RED)
                .decorate(net.kyori.adventure.text.format.TextDecoration.BOLD);
        var blue = Component.text(" status".repeat(40), net.kyori.adventure.text.format.NamedTextColor.BLUE);
        var text = Text.literal(red.append(blue));
        var root = Node.<String>column(0, Node.text(text), Controls.button(text, "open"));
        var page = (Choice<?>) LayoutFallback.pages(Layout.<String>builder(title).root(root).build(), scope).getFirst();
        assertEquals(List.of(text), page.body());
        assertEquals(text, page.options().getFirst().label());
        assertNull(page.options().getFirst().tooltip());
    }

    @Test void plainTraversalSharesTheDepthLimitAndReportsTheOffendingPath() {
        record Loop() implements UiComponent<String> {
            public Node<String> build(BuildScope scope) { return this; }
        }
        var recursive = Layout.<String>builder(title).root(Node.text(title)).footer(new Loop()).build();
        var failure = assertThrows(IllegalArgumentException.class, () -> LayoutFallback.pages(recursive,scope));
        assertTrue(failure.getMessage().startsWith("footer/Loop/Loop"));
        assertTrue(failure.getMessage().contains("depth 64"));
        Node<String> node = Node.text(title);
        for (int i=1; i<64; i++) node = Node.column(0,node);
        assertEquals(1,LayoutFallback.pages(Layout.<String>builder(title).root(node).build(),scope).size());
    }
}
