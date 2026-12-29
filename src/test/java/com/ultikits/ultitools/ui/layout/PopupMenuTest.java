package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.UiIcon;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;

import static net.kyori.adventure.text.format.NamedTextColor.BLUE;
import static net.kyori.adventure.text.format.NamedTextColor.RED;
import static net.kyori.adventure.text.format.TextDecoration.BOLD;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

class PopupMenuTest {
    private static final Text NAME = Text.plain("Language");
    private static final Text CLOSE = Text.plain("Close");
    private static final Text HINT = Text.plain("Choose a language");
    private static final BuildScope SCOPE = new BuildScope(Theme.LIGHT, 128, Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(r -> r.text().length() * 5).sum(),
            text -> ((Text.Literal) text).component());
    private static final List<SelectCard<String>> ITEMS = List.of(
            SelectCard.of(Text.plain("中文"), "zh").selected(true).hint(HINT).key("first"),
            SelectCard.of(Text.plain("English".repeat(20)), "en").detail(Text.plain("Detail")),
            SelectCard.of(Text.plain("Unavailable"), null));

    private static final Text STYLED = Text.literal(Component.text("A", RED).decorate(BOLD)
            .append(Component.text("B", BLUE).decoration(BOLD, false)));

    @Test
    void cardAndMenuDrawBothColorsAndExplicitWeights() {
        var card = SelectCard.of(STYLED, "pick").detail(STYLED).selected(true);
        var expected = List.of(new DrawCommand.Run("A", RED.value(), true),
                new DrawCommand.Run("B", BLUE.value(), false));
        for (var trigger : PopupMenu.Trigger.values()) {
            var menu = PopupMenu.builder(STYLED, List.of(card)).trigger(trigger)
                    .openAction("open").dismiss(CLOSE, "close").open(true).build();
            long count = draw(menu).commands().stream().filter(c -> c instanceof DrawCommand.Line line
                    && line.runs().equals(expected)).count();
            assertEquals(trigger == PopupMenu.Trigger.DROPDOWN ? 3 : 2, count);
        }
    }

    @Test
    void plainTriggerAndOptionKeepStyledNamesAndDetail() {
        var card = SelectCard.of(STYLED, "pick").detail(STYLED);
        var menu = PopupMenu.builder(STYLED, List.of(card)).openAction("open").dismiss(CLOSE, "close");
        var button = (Node.Target<String>) menu.build().buildPlain(SCOPE);
        assertEquals(STYLED, button.name());
        var open = (Node.Flow<String>) menu.open(true).build().buildPlain(SCOPE);
        var options = (Node.Flow<String>) open.children().getFirst();
        var option = (SelectCard<String>) options.children().getFirst();
        var target = (Node.Target<String>) option.buildPlain(SCOPE);
        assertEquals(STYLED, target.name());
        assertEquals(Node.column(1, Node.text(STYLED), Node.text(STYLED)), target.child());
    }

    @Test
    void trailingTooltipBlocksCardOnlyWithinItsBounds() {
        var card = SelectCard.of(NAME, "card").trailing(Tooltip.of(NAME, HINT, Node.text(CLOSE)));
        var targets = hits(draw(card));
        assertEquals(0, targets.getFirst().actionId());
        assertEquals(new Rect(99, 4, 25, 8), targets.getLast().rect());
        assertNull(targets.getLast().actionId());
        assertEquals(HINT, targets.getLast().hint());
    }

    @Test
    void friendCardReservesBothSidesAndCentersShorterContent() {
        var avatar = new Node.Icon<String>(UiIcon.head(new UUID(1, 2)), 16);
        var status = Node.<String>text(Text.plain("OK"));
        var card = SelectCard.of(NAME, "profile").leading(avatar).trailing(status)
                .selected(true).detail(NAME).hint(HINT).key("friend");
        var drawing = Drawing.record(card, new BuildScope(SCOPE.theme(), 68, SCOPE.locale(),
                SCOPE.measure(), SCOPE.resolve()), 162);
        assertEquals(List.of("Lang…", "Lang…", "OK"), lines(drawing));
        assertTrue(drawing.commands().contains(new DrawCommand.Icon(avatar.icon(), 4, 4, 16)));
        var labels = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).toList();
        assertEquals(List.of(24, 24, 54), labels.stream().map(DrawCommand.Line::x).toList());
        assertEquals(List.of(4, 14, 8), labels.stream().map(DrawCommand.Line::y).toList());
        assertEquals("friend", hits(drawing).getFirst().key());
        var plain = (Node.Flow<String>) card.buildPlain(SCOPE);
        assertEquals(status, plain.children().getLast());
        assertInstanceOf(Node.Target.class, plain.children().getFirst());
        assertEquals(2, plain.children().size());
    }

    @Test
    void sideButtonsPaintOverCardAndRemainSeparatePlainActions() {
        var left = Controls.button(Text.plain("L"), "left").style(ButtonPart.BODY,(b,v) -> b.width(0).padding(4));
        var right = Controls.button(Text.plain("R"), "right").style(ButtonPart.BODY,(b,v) -> b.width(0).padding(4));
        var card = SelectCard.of(NAME, "card").leading(left).trailing(right);
        var drawing = Drawing.record(card, SCOPE, 162);
        var targets = hits(drawing);
        assertEquals(List.of("card", "left", "right"),
                targets.stream().map(h -> drawing.actions().get(h.actionId())).toList());
        assertEquals(new Rect(0, 0, 128, 24), targets.getFirst().rect());
        assertEquals(new Rect(4, 4, 13, 16), targets.get(1).rect());
        assertEquals(new Rect(111, 4, 13, 16), targets.getLast().rect());
        var plain = (Node.Flow<String>) card.buildPlain(SCOPE);
        assertEquals(List.of(left, SelectCard.of(NAME, "card").buildPlain(SCOPE), right), plain.children());
    }

    @Test
    void noSidesPreservesOriginalTreeAndDrawing() {
        var card = SelectCard.of(NAME, "card");
        var reset = card.leading(Node.text(NAME)).trailing(Node.text(CLOSE)).leading(null).trailing(null);
        var expected = new Node.Target<>(NAME, "card", null, null, Node.<String>text(NAME));
        assertEquals(expected, reset.buildPlain(SCOPE));
        assertEquals(draw(card), draw(reset));
        assertEquals(List.of("Language"), lines(draw(card)));
        assertEquals(new Rect(0, 0, 128, 16), hits(draw(card)).getFirst().rect());
    }

    @Test
    void narrowCardReportsRequiredWidthIncludingPaddingAndGap() {
        var card = SelectCard.of(NAME, "card").trailing(Node.text(Text.plain("OK")));
        var error = assertThrows(IllegalArgumentException.class, () -> draw(card, 26));
        assertTrue(error.getMessage().contains("SelectCard needs width 27"), error::getMessage);
    }

    @Test
    void listRetainsNamesAndSkipsDisabledActions() {
        var drawing = draw(SelectCard.list(ITEMS));
        assertEquals(List.of("zh", "en"), drawing.actions());
        var hits = hits(drawing);
        assertEquals("first", hits.getFirst().key());
        assertEquals(HINT, hits.getFirst().hint());
        assertEquals(Text.plain("English".repeat(20)), hits.getLast().name());
        assertTrue(hits.getLast().rect().y() > hits.getFirst().rect().y());
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Box b
                && Integer.valueOf(Theme.LIGHT.accent()).equals(b.border())));
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Line l
                && l.runs().equals(List.of(new DrawCommand.Run("Unavailable", Theme.LIGHT.muted(), false)))));
    }

    @Test
    void tooltipAndDisabledCardKeepHintsWithoutActions() {
        assertHintOnly(Tooltip.of(NAME, HINT, Node.text(NAME)));
        assertHintOnly(SelectCard.<String>of(NAME, null).hint(HINT));
    }

    private static void assertHintOnly(UiComponent<String> component) {
        var drawing = draw(component);
        assertTrue(drawing.actions().isEmpty());
        assertEquals(HINT, hits(drawing).getFirst().hint());
        assertNull(hits(drawing).getFirst().actionId());
        var plain = assertInstanceOf(Node.Target.class, component.buildPlain(SCOPE));
        assertEquals(HINT, plain.hint());
        assertNull(plain.action());
    }

    private static List<DrawCommand.Hit> hits(Drawing<String> drawing) {
        return drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).toList();
    }

    private static Drawing<String> draw(Node<String> node) {
        return draw(node, SCOPE.width());
    }

    private static Drawing<String> draw(Node<String> node, int width) {
        var scope = new BuildScope(SCOPE.theme(), width, SCOPE.locale(), SCOPE.measure(), SCOPE.resolve());
        var drawing = Drawing.record(node, scope, 162);
        assertFalse(drawing.commands().isEmpty());
        Rect canvas = new Rect(0, 0, width, 162);
        Rect textBounds = canvas;
        for (var command : drawing.commands()) {
            Rect rect = switch (command) {
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Hit h -> h.rect();
                case DrawCommand.Line l -> new Rect(l.x(), l.y(),
                        SCOPE.measure().width(l.runs(), l.size()), l.size().pixels());
                default -> throw new AssertionError(command);
            };
            assertInside(rect, canvas);
            // Text in these components follows its card, trigger or passive hover target.
            if (command instanceof DrawCommand.Line) {
                assertInside(rect, textBounds);
            } else {
                textBounds = rect;
            }
        }
        return drawing;
    }

    private static PopupMenu<String> menu(PopupMenu.Trigger trigger, boolean open, String action) {
        return PopupMenu.builder(NAME, ITEMS).trigger(trigger).open(open).openAction(action)
                .dismiss(CLOSE, "close").hint(HINT).key("menu").build();
    }

    @Test
    void stateControlsTriggerAndPlainView() {
        for (var trigger : PopupMenu.Trigger.values()) {
            var closed = menu(trigger, false, "open");
            var target = assertInstanceOf(Node.Target.class, closed.build(SCOPE));
            assertEquals(NAME, target.name());
            assertEquals("open", target.action());
            assertEquals("menu", target.key());
            assertEquals(HINT, target.hint());
            assertHintOnly(menu(trigger, false, null));
            var open = menu(trigger, true, "open");
            assertInstanceOf(Node.Overlay.class, open.build(SCOPE));
            var plain = (Node.Flow<String>) open.buildPlain(SCOPE);
            assertEquals(ITEMS, ((Node.Flow<String>) plain.children().getFirst()).children());
            var dismiss = (Node.Target<String>) plain.children().getLast();
            assertEquals(CLOSE, dismiss.name());
            assertEquals("close", dismiss.action());
            assertThrows(IllegalArgumentException.class, () -> menu(trigger, true, null));
        }
    }

    @Test
    void rejectsWidthsThatCannotHoldTheMarkerOrCardPadding() {
        var tiny = new BuildScope(SCOPE.theme(), 8, SCOPE.locale(), SCOPE.measure(), SCOPE.resolve());
        assertThrows(IllegalArgumentException.class, () -> ITEMS.getFirst().build(tiny));
        for (var trigger : PopupMenu.Trigger.values()) {
            assertThrows(IllegalArgumentException.class, () -> menu(trigger, false, "open").build(tiny));
        }
    }

    @Test
    void outsideDismissalPrecedesOptionsAndCoversLaterSibling() {
        for (var trigger : PopupMenu.Trigger.values()) {
            var closed = draw(menu(trigger, false, "open"));
            assertEquals(List.of("open"), closed.actions());
            var anchor = hits(closed).getFirst().rect();
            var drawing = draw(Node.column(0, menu(trigger, true, "open"), Controls.button(NAME, "behind")));
            var active = hits(drawing).stream().filter(h -> h.actionId() != null).toList();
            assertEquals(List.of("behind", "close", "zh", "en"),
                    active.stream().map(h -> drawing.actions().get(h.actionId())).toList());
            assertEquals(new Rect(0, 0, 128, 162), active.get(1).rect());
            assertEquals(anchor.y() + anchor.height() + 2, active.get(2).rect().y());
        }
    }

    @ParameterizedTest
    @CsvSource({"0,0", "115,0", "0,146", "115,146"})
    void popupStaysAttachedAtEachCorner(int x, int y) {
        var menu = menu(PopupMenu.Trigger.MORE, true, "open");
        var drawing = draw(new Node.Stack<>(128, 162, List.of(new Node.At<>(x, y, menu))));
        var boxes = drawing.commands().stream().filter(DrawCommand.Box.class::isInstance)
                .map(DrawCommand.Box.class::cast).map(DrawCommand.Box::rect).toList();
        assertEquals(new Rect(x, y, 13, 16), boxes.getFirst());
        Rect popup = boxes.get(1);
        assertEquals(x == 0 ? 0 : 128 - popup.width(), popup.x());
        assertEquals(y == 0 ? 16 : y - popup.height(), popup.y());
        assertEquals(popup, hits(drawing).get(1).rect());
        assertNull(hits(drawing).get(1).actionId());
        var cards = boxes.subList(2, boxes.size());
        assertEquals(ITEMS.size(), cards.size());
        for (var card : cards) {
            assertInside(card, popup);
        }
        var targets = hits(drawing);
        assertEquals(List.of(cards.get(0), cards.get(1)),
                targets.subList(2, targets.size()).stream().map(DrawCommand.Hit::rect).toList());
    }

    private static void assertInside(Rect child, Rect parent) {
        assertTrue(child.x() >= parent.x() && child.y() >= parent.y()
                && child.x() + child.width() <= parent.x() + parent.width()
                && child.y() + child.height() <= parent.y() + parent.height(),
                () -> child + " outside " + parent);
    }

    private static List<String> lines(Drawing<String> drawing) {
        return drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).map(l -> l.runs().stream()
                        .map(DrawCommand.Run::text).collect(Collectors.joining())).toList();
    }

    @ParameterizedTest
    @CsvSource({"中文,中文", "Day,Day", "超长文字超长文字超长文字,超长文…", "Extraordinary,Ext…"})
    void narrowLabelsKeepFullNamesAndHints(String value, String expected) {
        Text name = Text.plain(value);
        var card = SelectCard.of(name, "pick").selected(true).detail(name).hint(name).key("card");
        var cards = draw(SelectCard.list(List.of(card)), 28);
        assertEquals(List.of(expected, expected), lines(cards));
        assertEquals(name, hits(cards).getFirst().name());
        var tip = draw(Tooltip.of(name, name, Node.text(name)), 20);
        assertEquals(value, String.join("", lines(tip)));
        assertEquals(name, hits(tip).getFirst().hint());
        for (var trigger : PopupMenu.Trigger.values()) {
            var menu = PopupMenu.builder(name, List.of(card)).trigger(trigger).openAction("open")
                    .dismiss(CLOSE, "close").hint(HINT).key("key");
            var closed = draw(menu.build(), 36);
            assertEquals(name, hits(closed).getFirst().name());
            boolean cut = trigger == PopupMenu.Trigger.DROPDOWN && !expected.equals(value);
            assertEquals(cut ? value + "\nChoose a language" : "Choose a language",
                    SCOPE.plain(hits(closed).getFirst().hint()));
            assertEquals(trigger == PopupMenu.Trigger.MORE ? List.of("⋯") : List.of(expected, "▼"), lines(closed));
            var opened = draw(menu.open(true).build(), 32);
            var labels = lines(opened);
            assertEquals(List.of(expected, expected), labels.subList(labels.size() - 2, labels.size()));
            assertEquals(name, hits(opened).getLast().name());
        }
    }
}
