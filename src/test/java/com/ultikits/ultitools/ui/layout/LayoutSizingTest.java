package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

import static com.ultikits.ultitools.ui.layout.Node.Alignment.*;
import static org.junit.jupiter.api.Assertions.*;

class LayoutSizingTest {
    private static final BuildScope SCOPE = BuildScope.of(Theme.LIGHT, 288, Locale.ROOT,
            (runs, size) -> runs.stream().mapToInt(r -> r.text().length()).sum() * 5,
            t -> ((Text.Literal) t).component());
    private static final Text CLOSE = Text.plain("Close");

    private static Node<String> label(String value) { return Node.text(Text.plain(value)); }

    private static Node<String> button(String value) {
        return Controls.button(Text.plain(value), value).style(ButtonPart.BODY, (s,x) -> s.padding(4).width(0));
    }

    private static Style.Builder card() { return Style.builder().fill(7).padding(4).textAlign(CENTER); }

    private static <C> List<C> commands(Node<String> node, Class<C> type) {
        return Drawing.record(node, SCOPE, 148).commands().stream().filter(type::isInstance).map(type::cast).toList();
    }

    private static List<Integer> positions(Node<String> node) {
        return commands(node, DrawCommand.Line.class).stream().map(DrawCommand.Line::x).toList();
    }

    private static List<Rect> boxes(Node<String> node) {
        return commands(node, DrawCommand.Box.class).stream().map(DrawCommand.Box::rect).toList();
    }

    @Test void adjacentCardsMeasureTheirOwnColumnsBeforeAligningLines() {
        var column = Node.column(2, label("Title"), label("sub"));
        var c = Node.box(card().build(), column);
        var row = Node.row(4, c, c);
        assertEquals(List.of(new Rect(0, 0, 33, 26), new Rect(37, 0, 33, 26)), boxes(row));
        assertEquals(List.of(4, 9, 41, 46), positions(row));
        assertEquals(List.of(4, 9, 37), positions(Node.box(card().build(), Node.row(4, column, button("Go")))));
        assertEquals(List.of(58, 63, 204, 209), positions(Node.row(4, Node.fill(c), Node.fill(c))));
    }

    @Test void stepperKeepsRoomForItsSibling() {
        var steps = Controls.stepper(Text.plain("Count"), 3, 1, 9, n -> "s" + n);
        var row = Node.row(4, steps, button("Buy"));
        var plain = Drawing.record(Node.box(card().textAlign(null).build(), row), SCOPE, 148);
        var centered = Drawing.record(Node.box(card().build(), row), SCOPE, 148);
        assertEquals(List.of("s2", "s4", "Buy"), centered.actions());
        assertEquals(plain.height(), centered.height());
    }

    @Test void textAlignmentDoesNotResizeButtonsOrOverrideExplicitAlignment() {
        var fixed = card().width(120).build();
        var col = Node.column(4, label("Title"), button("Go"));
        assertEquals(new Rect(4, 16, 18, 16), boxes(Node.box(fixed, col)).getLast());
        assertEquals(List.of(47, 8), positions(Node.box(fixed, col)));
        assertEquals(List.of(106), positions(Node.box(fixed, Node.align(END, START, label("ab")))));
    }

    @Test void minimumWidthAndFixedWidthCenterIdentically() {
        var style = card().minWidth(60).build();
        var ok = Node.box(style, label("OK"));
        assertEquals(List.of(25, 79), positions(Node.row(4, ok, Node.box(style, label("Cancel")))));
        assertEquals(List.of(25), positions(Node.column(4, ok)));
        assertEquals(List.of(25), positions(Node.row(4, Node.box(card().width(60).build(), label("OK")))));
    }

    @Test void fixedParentsGiveTextTheCellWidthWithoutInflatingNestedRows() {
        var centered = Style.builder().textAlign(CENTER).build();
        var stack = Node.stack(40, 20, List.of(Node.at(0, 0, label("ab"))));
        assertEquals(List.of(19, 52), positions(Node.row(4, Node.box(card().build(), stack), label("z"))));
        var grid = Node.grid(2, 4, label("ab"), label("x"));
        assertEquals(List.of(66, 214), positions(Node.box(centered, grid)));
        var badges = Node.row(4, Node.column(0, label("HP"), label("20")), Node.column(0, label("MP"), label("7")));
        assertEquals(List.of(0, 0, 14, 16), positions(Node.box(centered.toBuilder().width(120).build(), badges)));
        var end = Node.box(Style.builder().textAlign(END).build(), Node.column(1, label("MP"), label("7")));
        assertEquals(List.of(64, 69), positions(Node.row(4, Node.<String>space(60, 1), end)));
    }

    @Test void customPopupUsesItsOwnWidthEvenNearTheRightEdge() {
        var menu = Node.box(card().build(), label("Item"));
        var overlay = Node.overlay(button("Menu"), menu, CLOSE, "x");
        var row = Node.row(4, Node.<String>space(100, 10), overlay);
        assertEquals(new Rect(108, 20, 28, 16), boxes(Node.box(card().build(), row)).getLast());
        var anchor = Node.box(Style.builder().width(30).fill(1).build(), label("Menu"));
        var popup = Node.overlay(anchor, Node.box(Style.builder().fill(2).build(), label("Item")), CLOSE, "x");
        var edge = Node.row(4, Node.fill(label("Name")), popup);
        assertEquals(new Rect(258, 8, 20, 8), boxes(Node.box(Style.builder().textAlign(CENTER).build(), edge)).getLast());
    }

    @Test void openingPopupMenuPreservesStretchAndMovesThePopupBelowTheAnchor() {
        for (boolean open : List.of(false, true)) {
            var menu = PopupMenu.builder(Text.plain("Day"), List.of(SelectCard.of(Text.plain("Day"), "day")))
                    .open(open).openAction("o").dismiss(CLOSE, "x").build();
            var row = Node.row(4, Node.fill(menu), Node.fill(Node.<String>box(card().build(), Node.space(10, 40))))
                    .crossAxis(STRETCH);
            var boxes = boxes(row);
            assertEquals(new Rect(0, 0, 142, 48), boxes.getFirst());
            if (open) assertEquals(new Rect(0, 48, 142, 20), boxes.get(2));
        }
    }

    @Test void overlaysPreserveFilledButtonsAndAlignedAnchors() {
        for (boolean open : List.of(false, true)) {
            var anchor = button("Menu");
            var menu = Node.box(card().build(), label("Item"));
            var button = open ? Node.overlay(anchor, menu, CLOSE, "x") : anchor;
            assertEquals(264, boxes(Node.row(4, Node.fill(button), Node.<String>space(20, 10))).getFirst().width());
            var end = Node.align(START, END, label("a"));
            var aligned = open ? Node.overlay(end, label("P"), CLOSE, "x") : end;
            var lines = commands(Node.row(0, Node.fill(aligned), Node.<String>space(10, 40)), DrawCommand.Line.class);
            assertEquals(32, lines.getFirst().y());
            if (open) assertEquals(40, lines.getLast().y());
        }
    }

    @Test void stretchedCardReservesMarginsOutsideItsVisibleAndClickableBounds() {
        for (int side : List.of(0, 1)) {
            var first = SelectCard.of(Text.plain("A"), "a").parts().style(SelectCardPart.CARD,
                    (s, state) -> s.margin(side).marginTop(1));
            var other = SelectCard.of(Text.plain("B"), "b").detail(Text.plain("detail"));
            var row = Node.row(4, Node.fill(first), Node.fill(other)).crossAxis(STRETCH);
            var expected = new Rect(side, 1, 142 - side * 2, 24 - side);
            assertEquals(expected, boxes(row).getFirst());
            assertEquals(expected, commands(row, DrawCommand.Hit.class).getFirst().rect());
        }
    }

    @Test void wrappedLabelsAndHintsUseTheFinalFillWidth() {
        var longLine = label("alpha beta gamma delta epsilon zeta eta theta iota kappa");
        var left = Node.box(card().maxLines(2).build(), longLine);
        var right = Node.box(Style.builder().fill(1).textAlign(CENTER).build(), label("ok"));
        var row = Node.row(4, Node.fill(left), Node.fill(right)).crossAxis(STRETCH);
        assertEquals(List.of(16, 6, 212), positions(row));
        assertEquals(new Rect(6, 12, 130, 8), commands(row, DrawCommand.Hit.class).getFirst().rect());
    }

    @Test void overlayRetainsTheInnerBoxForAnOuterClickTarget() {
        var anchor = Node.box(card().margin(2).build(), label("M"));
        var open = Node.overlay(anchor, label("P"), CLOSE, "x");
        var row = Node.row(4, Node.fill(Node.target(CLOSE, "a", open)), Node.<String>space(20, 40)).crossAxis(STRETCH);
        assertEquals(new Rect(2, 2, 260, 36), commands(row, DrawCommand.Hit.class).getFirst().rect());
    }

    @Test void moreMenuInACenteredRowUsesItsNaturalAnchorWidth() {
        var menu = PopupMenu.builder(Text.plain("Day"), List.of(SelectCard.of(Text.plain("Day"), "day")))
                .trigger(PopupMenu.Trigger.MORE).open(true).openAction("o").dismiss(CLOSE, "x").build();
        var row = Node.box(card().build(), Node.row(4, Node.fill(label("Name")), menu));
        assertEquals(new Rect(271, 4, 13, 16), boxes(row).get(1));
        assertEquals(new Rect(172, 20, 112, 20), boxes(row).get(2));
    }

    @Test void documentedChainsCompileInTypedPages() {
        var t = Text.plain("Title");
        Layout<String> page = Layout.<String>builder(t).root(Node.row(4, Node.<String>text(t).bold(true),
                Node.fill(Node.<String>text(t)).weight(2), button("Go"))).build();
        assertEquals(List.of("Go"), Drawing.record(page.root(), SCOPE, 148).actions());
    }
}
