package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChartTest {
    private static final BuildScope SCOPE = new BuildScope(Theme.LIGHT, 288, Locale.US,
            (s, f, b) -> s.length() * 5, t -> ((TextComponent) ((Text.Literal)t).component()).content());

    private Chart.Entry entry(double value) {
        return new Chart.Entry(Text.plain("周一 Monday".repeat(10)), value, 0x123456);
    }

    @Test void linesFitEvenOnSteepReversals() {
        for (int n = 2; n <= 30; n++) {
            var data = IntStream.range(0,n).mapToObj(i -> entry(i % 2 == 0 ? -Double.MAX_VALUE : Double.MAX_VALUE)).toList();
            var stack = (Node.Stack<?>) Chart.line(data).build(SCOPE);
            assertEquals(n, stack.layers().stream().filter(at -> at.child() instanceof Node.Target).count());
            for (var at : stack.layers()) {
                if (at.child() instanceof Node.Sprite<?> s) {
                    assertTrue(at.x() >= 0 && at.y() >= 0);
                    assertTrue(at.x()+s.width() <= stack.width() && at.y()+s.height() <= stack.height());
                }
            }
        }
    }

    @Test void fullCircleUsesAlignedRunsAndKeepsTheHoleClear() {
        var row = (Node.Flow<?>) Chart.ring(List.of(entry(1))).build(SCOPE);
        var stack = (Node.Stack<?>) row.children().getFirst();
        assertEquals(java.util.Collections.nCopies(45, "8"), stack.layers().stream()
                .map(Node.At::child).filter(Node.Sprite.class::isInstance)
                .map(s -> ((Node.Sprite<?>)s).id().split("/")[3]).toList());
        for (var at : stack.layers()) {
            if (at.child() instanceof Node.Target<?> t) {
                var region = (Node.Space<?>) t.child();
                assertFalse(at.x() <= 32 && at.x()+region.width() > 32 && at.y() <= 32 && at.y()+region.height() > 32);
                assertNull(t.action());
            }
        }
    }

    @Test void canvasKeepsCommandsInBoundsAndRetainsOneDegreeAndLegendColors() {
        var small = new Chart.Entry(Text.plain("A"), 1, 0xff3300);
        var data = List.of(small, entry(359));
        for (var chart : List.of(Chart.line(data), Chart.pie(data), Chart.ring(data))) {
            var drawing = Drawing.record(chart, SCOPE, 74);
            assertTrue(drawing.actions().isEmpty());
            assertFalse(drawing.commands().isEmpty());
            for (var command : drawing.commands()) {
                Rect r = switch (command) {
                    case DrawCommand.Sprite s -> s.rect();
                    case DrawCommand.Hit h -> h.rect();
                    case DrawCommand.Line l -> new Rect(l.x(), l.y(), l.text().length()*5, l.size().pixels());
                    default -> throw new AssertionError(command);
                };
                assertTrue(r.x() >= 0 && r.y() >= 0 && r.x()+r.width() <= 288 && r.y()+r.height() <= 74);
            }
            var sprites = drawing.commands().stream().filter(DrawCommand.Sprite.class::isInstance)
                    .map(DrawCommand.Sprite.class::cast).toList();
            assertTrue(sprites.stream().anyMatch(s -> s.id().equals("chart/dot") && s.tint() == small.color()));
            if (chart.build(SCOPE) instanceof Node.Flow) {
                assertTrue(sprites.stream().anyMatch(s -> s.id().endsWith("/0") && s.tint() == small.color()));
                assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Hit h
                        && h.rect().x() >= 64 && Text.plain("A 1 (0.28%)").equals(h.hint())));
            }
        }
    }

    @Test void fallbackPreservesValuesAndPercentagesAndHandlesZeroAndEmpty() {
        var a = new Chart.Entry(Text.plain("A"), 0, 1);
        var b = new Chart.Entry(Text.plain("周五"), 3, 2);
        var narrow = new BuildScope(Theme.LIGHT, 90, Locale.CHINA, SCOPE.measure(), SCOPE.resolve());
        var pie = Chart.pie(List.of(a, b));
        assertEquals(Node.column(0, Node.text(Text.plain("A 0 (0%)")), Node.text(Text.plain("周五 3 (100%)"))),
                pie.buildPlain(SCOPE));
        assertEquals(pie.buildPlain(SCOPE), pie.build(narrow));
        assertEquals(Node.column(0, Node.text(Text.plain("A 0"))), Chart.ring(List.of(a)).build(SCOPE));
        assertEquals(Node.text(Text.plain("—")), Chart.line(List.of()).build(SCOPE));
        var line = Chart.line(List.of(a,a));
        assertEquals(line.buildPlain(SCOPE), line.build(narrow));
        assertEquals(2, Drawing.record(line, SCOPE, 74).commands().stream()
                .filter(c -> c instanceof DrawCommand.Hit h && h.rect().y() == 26).count());
    }

    @Test void rejectsInvalidData() {
        assertThrows(IllegalArgumentException.class, () -> entry(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> Chart.pie(List.of(entry(-1))));
        assertThrows(IllegalArgumentException.class, () -> Chart.line(List.of(entry(1))));
        assertThrows(IllegalArgumentException.class, () -> Chart.line(java.util.Collections.nCopies(31, entry(0))));
    }
}
