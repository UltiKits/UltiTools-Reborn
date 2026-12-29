package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CoreNodesTest {
    private static final Text NAME = Text.plain("Badge");
    private static final BuildScope SCOPE = BuildScope.of(Theme.LIGHT, 30, Locale.ROOT,
            (runs, size) -> runs.stream().mapToInt(r -> r.text().length()).sum(),
            t -> ((Text.Literal) t).component());

    private static List<Rect> boxes(Node<?> node) {
        return Drawing.record(node, SCOPE, 40).commands().stream()
                .filter(DrawCommand.Box.class::isInstance).map(DrawCommand.Box.class::cast)
                .map(DrawCommand.Box::rect).toList();
    }

    @Test void frameworkOnlyHelpersStayOutOfNodeFactories() {
        var methods = java.util.Arrays.stream(Node.class.getMethods()).map(java.lang.reflect.Method::getName).toList();
        assertTrue(methods.contains("target"));
        assertFalse(methods.contains("checkedKey"));
        assertFalse(methods.contains("sprite"));
        assertFalse(methods.contains("nativeControl"));
    }

    @Test void factoriesOwnConstruction() {
        for (var type : List.of(Layout.class, BuildScope.class, Node.Label.class, Node.Flow.class, Node.Grid.class,
                Node.Space.class, Node.Align.class, Node.Fill.class, Node.Flexible.class, Node.Target.class,
                Node.Stack.class, Node.At.class, Node.Box.class, Node.Icon.class, Node.Image.class,
                Node.Overlay.class, Node.Sprite.class, Node.NativeControl.class)) {
            assertFalse(type.isRecord(), type.getName());
            assertEquals(0, type.getConstructors().length, type.getName());
        }
        assertThrows(NoSuchMethodException.class, () -> Node.Flow.class.getMethod("columns"));
    }

    @Test void fillsExpandAutoBoxes() {
        var box = Node.box(Style.builder().fill(7).build(), Node.space(5, 3));
        assertEquals(List.of(new Rect(0, 0, 20, 3), new Rect(20, 0, 10, 3)),
                boxes(Node.row(0, Node.fill(box).weight(2), Node.fill(box))));
        assertEquals(List.of(new Rect(0, 0, 5, 40)), boxes(Node.column(0, Node.fill(box))));
    }

    @Test void explicitVerticalAlignmentUsesActualRowHeight() {
        for (var align : List.of(Node.Alignment.START, Node.Alignment.CENTER, Node.Alignment.END)) {
            var box = Node.box(Style.builder().fill(7).build(), Node.space(5, 4));
            var cell = Node.align(Node.Alignment.START, align, box);
            var taller = Node.space(8, 20);
            var expected = List.of(new Rect(0, align.ordinal() * 8, 5, 4));
            assertEquals(expected, boxes(Node.row(0, Node.fill(cell), taller)));
            assertEquals(expected, boxes(Node.grid(2, 0, cell, taller)));
        }
    }

    @Test void rejectsInvalidImageReferencesImmediately() {
        assertThrows(IllegalArgumentException.class, () -> Node.image("Typo Name!", 1, 1, NAME));
        assertThrows(NullPointerException.class, () -> Node.image("badge", 1, 1, null));
        assertThrows(IllegalArgumentException.class, () -> Node.image("badge", 0, 1, NAME));
        assertThrows(IllegalArgumentException.class, () -> Layout.builder(NAME).backgroundImage("Typo Name!"));
    }

    @Test void shapeRadiusClampsAndPaintNamesAreUnambiguous() {
        var shape = Shape.rectangle().size(10).radius(99).build();
        var box = (DrawCommand.Box) Drawing.record(shape, SCOPE, 10).commands().getFirst();
        assertEquals(5, box.topLeftRadius());
        assertThrows(IllegalArgumentException.class, () -> Shape.rectangle().color(7));
        assertThrows(IllegalArgumentException.class, () -> Shape.polyline().fill(7));
    }

    @Test void immutableFactoriesCanBeChained() {
        var plain = Node.<String>text(NAME);
        var strong = plain.bold(true);
        var card = Node.target(NAME, "go", strong).key("badge").hint(NAME);
        var row = Node.row(1, card, Node.<String>space(1, 10)).crossAxis(Node.Alignment.END);
        var page = Layout.<String>builder(NAME).root(row).build();
        assertEquals(page, page.toBuilder().build());
        assertNull(plain.bold());
        assertTrue(strong.bold());
        assertEquals("badge", card.key());
        assertEquals(2, Node.grid(2, 1, strong).crossAxis(Node.Alignment.END).columns());
        assertThrows(UnsupportedOperationException.class, () -> row.children().clear());
        assertEquals(2, ((DrawCommand.Hit) Drawing.record(row, SCOPE, 10).commands().getFirst()).rect().y());
    }

    @Test void stretchingKeepsMarginsAndUpdatesHitAreasWithoutRebuilding() {
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        UiComponent<String> item = local -> {
            calls.incrementAndGet();
            assertEquals(40, local.height());
            assertEquals(15, local.width());
            return Node.box(Style.builder().margin(1).fill(8).build(), Node.space(3, 4));
        };
        var row = Node.row(0, Node.fill(Node.target(NAME, "go", item)), Node.<String>space(15, 20))
                .crossAxis(Node.Alignment.STRETCH);
        var commands = Drawing.record(row, SCOPE, 40).commands();
        var expected = new Rect(1, 1, 13, 18);
        assertEquals(expected, ((DrawCommand.Hit) commands.getFirst()).rect());
        assertEquals(expected, ((DrawCommand.Box) commands.getLast()).rect());
        assertEquals(1, calls.get());
        var box = Node.box(Style.builder().fill(7).build(), Node.space(5, 4));
        assertEquals(List.of(new Rect(0, 0, 18, 4)),
                boxes(Node.column(0, box, Node.space(18, 3)).crossAxis(Node.Alignment.STRETCH)));
    }

    @Test void perLineAlignmentAndLimitInheritAndPreserveHiddenText() {
        var style = Style.builder().width(8).textAlign(Node.Alignment.CENTER).maxLines(2).build();
        var label = Node.text(Text.plain("ABCD\nXY\nZ")).bold(true);
        var drawing = Drawing.record(Node.box(style, Node.box(Style.builder().textColor(12).build(), label)), SCOPE, 16);
        var lines = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).toList();
        assertEquals(List.of(2, 2), lines.stream().map(DrawCommand.Line::x).toList());
        assertEquals("XY…", lines.getLast().runs().getFirst().text());
        assertTrue(lines.getLast().runs().getFirst().bold());
        assertEquals(12, lines.getFirst().runs().getFirst().color());
        var hint = (DrawCommand.Hit) drawing.commands().getFirst();
        assertTrue(SCOPE.plain(hint.hint()).contains("Z"));
        assertEquals(2, hint.rect().x());
        var inner = style.toBuilder().textAlign(Node.Alignment.END).maxLines(1).build();
        var nested = Drawing.record(Node.box(style, Node.box(inner, label)), SCOPE, 8);
        assertEquals(3, ((DrawCommand.Line) nested.commands().getLast()).x());
        assertThrows(IllegalArgumentException.class, () -> Style.builder().maxLines(0).build());
        assertThrows(IllegalArgumentException.class, () -> Style.builder().textAlign(Node.Alignment.STRETCH).build());
    }

    @Test void wrapsBeforeTruncatingAndCentersEachLine() {
        var style = Style.builder().width(5).maxLines(2).textAlign(Node.Alignment.CENTER).build();
        var d = Drawing.record(Node.box(style, Node.text(Text.plain("abcdeFG"))), SCOPE, 16);
        assertEquals(1, ((DrawCommand.Line) d.commands().getLast()).x());
        var clipped = Drawing.record(Node.box(style, Node.text(Text.plain("abcdefghijk"))), SCOPE, 16);
        assertEquals("fghi…", ((DrawCommand.Line) clipped.commands().getLast()).runs().getFirst().text());
        assertEquals(16, clipped.height());
    }
}
