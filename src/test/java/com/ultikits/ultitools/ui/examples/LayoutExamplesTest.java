package com.ultikits.ultitools.ui.examples;

import com.ultikits.ultitools.ui.layout.Controls;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiPage;
import com.ultikits.ultitools.ui.layout.BuildScope;
import com.ultikits.ultitools.ui.layout.Node;
import com.ultikits.ultitools.ui.layout.Style;
import com.ultikits.ultitools.ui.layout.Theme;
import com.ultikits.ultitools.ui.layout.UiComponent;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LayoutExamplesTest {
    sealed interface Action permits Invite {}
    record Invite(String friend) implements Action {}

    @Test void subtypeListsComposeIntoSealedActionPages() {
        var buttons = List.of("Sam", "Alex").stream().map(n -> Controls.button(Text.plain(n), new Invite(n)).style(com.ultikits.ultitools.ui.layout.ButtonPart.BODY, (s,x) -> s.width(0))).toList();
        Node<Action> column = Node.column(4, buttons);
        Node<Action> row = Node.row(4, buttons);
        Node<Action> grid = Node.grid(2, 4, buttons);
        for (var flow : List.of(column, row, grid)) {
            assertEquals(buttons, assertInstanceOf(Node.Flow.class, flow).children());
        }
    }

    @Test
    void plainComponentsAndCrossAxisDefaults() {
        Node<String> label = Node.text(Text.plain("Name"));
        UiComponent<String> component = scope -> label;
        var scope = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), Locale.ENGLISH,
                (runs, size) -> 4, text -> ((Text.Literal) text).component());
        assertSame(label, component.buildPlain(scope));
        assertEquals(Node.Alignment.CENTER, assertInstanceOf(Node.Flow.class, Node.row(0, label)).crossAxis());
        assertEquals(Node.Alignment.START, assertInstanceOf(Node.Flow.class, Node.column(0, label)).crossAxis());
    }

    @Test
    void friendsPage() {
        UiPage<List<String>, Invite> page = UiPage.of(List.of("Alex", "Sam"))
                .view(names -> Layout.<Invite>builder(Text.plain("Friends"))
                        .root(Node.column(4, names.stream().map(name -> Node.row(6,
                                Node.fill(Node.text(Text.plain(name))),
                                Controls.button(Text.plain("Invite " + name), new Invite(name)).style(com.ultikits.ultitools.ui.layout.ButtonPart.BODY, (s,x) -> s.width(0)))).toList()))
                        .theme(Theme.DARK).build())
                .on((names, invite) -> UiPage.next(names.stream()
                        .filter(name -> !name.equals(invite.friend())).toList()));
        var view = assertInstanceOf(Layout.class, page.view(page.initial()));
        assertEquals(Layout.Appearance.PANEL, view.appearance());
        assertEquals(List.of("Sam"), page.on(page.initial(), new Invite("Alex"))
                .toCompletableFuture().join().orElseThrow());
    }

    record Card<A>(int padding, Node<A> content) implements UiComponent<A> {
        @Override public Node<A> build(BuildScope scope) {
            return Node.box(Style.builder().padding(padding).fill(scope.theme().surface()).build(), content);
        }
    }

    @Test
    void nestedCardsPreserveTheActionType() {
        var inner = new Card<>(2, Controls.button(Text.plain("Invite Alex"), new Invite("Alex")));
        var outer = new Card<>(4, inner);
        Layout<Invite> page = Layout.<Invite>builder(Text.plain("Team")).root(outer).build();
        var scope = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), Locale.ENGLISH,
                (runs, size) -> runs.stream().mapToInt(r -> r.text().length() * 6).sum(),
                text -> ((Text.Literal) text).component());
        assertSame(outer, page.root());
        assertSame(inner, assertInstanceOf(Node.Box.class, outer.build(scope)).child());
        assertSame(inner.content(), assertInstanceOf(Node.Box.class, inner.build(scope)).child());
    }
}
