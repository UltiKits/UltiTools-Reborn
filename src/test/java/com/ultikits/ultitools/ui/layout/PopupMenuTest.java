package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PopupMenuTest {
    private static final Text NAME = Text.plain("Language");
    private static final Text CLOSE = Text.plain("Close");
    private static final Text HINT = Text.plain("Choose a language");
    private static final BuildScope SCOPE = new BuildScope(Theme.LIGHT, 128, Locale.ENGLISH,
            (line, size, bold) -> line.length() * 5,
            text -> ((TextComponent) ((Text.Literal) text).component()).content());
    private static final List<SelectCard<String>> ITEMS = List.of(
            new SelectCard<>(Text.plain("中文"), "zh", true, null, HINT, "first"),
            new SelectCard<>(Text.plain("English".repeat(20)), "en", false, Text.plain("Detail"), null, null),
            new SelectCard<>(Text.plain("Unavailable"), null, false, null, null, null));

    @Test
    void listRetainsNamesAndSkipsDisabledActions() {
        var drawing = draw(SelectCard.list(ITEMS));
        assertEquals(List.of("zh", "en"), drawing.actions());
        var hits = hits(drawing);
        assertEquals("first", hits.getFirst().key());
        assertEquals(HINT, hits.getFirst().hint());
        assertEquals(ITEMS.get(1).name(), hits.getLast().name());
        assertTrue(hits.getLast().rect().y() > hits.getFirst().rect().y());
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Box b
                && Integer.valueOf(Theme.LIGHT.accent()).equals(b.border())));
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Line l
                && l.color() == Theme.LIGHT.muted() && l.text().equals("Unavailable")));
    }

    @Test
    void tooltipDoesNotAddAnAction() {
        var drawing = draw(new Tooltip<>(NAME, HINT, Node.text(NAME)));
        assertTrue(drawing.actions().isEmpty());
        assertEquals(HINT, hits(drawing).getFirst().hint());
        assertNull(hits(drawing).getFirst().actionId());
    }

    private static List<DrawCommand.Hit> hits(Drawing<String> drawing) {
        return drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).toList();
    }

    private static Drawing<String> draw(Node<String> node) {
        var drawing = Drawing.record(node, SCOPE, 162);
        for (var command : drawing.commands()) {
            Rect rect = switch (command) {
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Hit h -> h.rect();
                case DrawCommand.Line l -> new Rect(l.x(), l.y(),
                        SCOPE.measure().width(l.text(), l.size(), l.bold()), l.size().pixels());
                default -> throw new AssertionError(command);
            };
            assertTrue(rect.x() >= 0 && rect.y() >= 0 && rect.x() + rect.width() <= SCOPE.width()
                    && rect.y() + rect.height() <= 162, command::toString);
        }
        return drawing;
    }

    private static PopupMenu<String> menu(PopupMenu.Trigger trigger, boolean open, String action) {
        return new PopupMenu<>(trigger, NAME, open, action, CLOSE, "close", ITEMS, HINT, "menu");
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
            assertInstanceOf(Node.Box.class, menu(trigger, false, null).build(SCOPE));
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
            var drawing = draw(Node.column(0, menu(trigger, true, "open"), Node.button(NAME, "behind")));
            var active = hits(drawing).stream().filter(h -> h.actionId() != null).toList();
            assertEquals(List.of("behind", "close", "zh", "en"),
                    active.stream().map(h -> drawing.actions().get(h.actionId())).toList());
            assertEquals(new Rect(0, 0, 128, 162), active.get(1).rect());
            assertEquals(anchor.y() + anchor.height() + 2, active.get(2).rect().y());
        }
    }

    @Test
    void popupFlipsAtBottomRight() {
        var menu = menu(PopupMenu.Trigger.MORE, true, "open");
        var drawing = draw(new Node.Stack<>(128, 162, List.of(new Node.At<>(115, 140, menu))));
        var first = hits(drawing).stream().filter(h -> "first".equals(h.key())).findFirst().orElseThrow();
        assertTrue(first.rect().y() + first.rect().height() <= 140);
        assertEquals(126, first.rect().x() + first.rect().width());
    }
}
