package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChartTest {
    private static final BuildScope SCOPE = BuildScope.of(Theme.LIGHT, 288, Locale.US,
            (runs, f) -> runs.stream().mapToInt(r -> r.text().length() * 5).sum(), t -> ((Text.Literal)t).component());

    private String text(DrawCommand.Line line) {
        return line.runs().stream().map(DrawCommand.Run::text).collect(java.util.stream.Collectors.joining());
    }

    private Chart.Entry entry(double value) {
        return Chart.Entry.of(Text.plain("周一 Monday".repeat(10)), value, 0x123456);
    }

    @Test void linesFitEvenOnSteepReversals() {
        for (int n = 2; n <= 30; n++) {
            var data = IntStream.range(0,n).mapToObj(i -> entry(i % 2 == 0 ? -Double.MAX_VALUE : Double.MAX_VALUE)).toList();
            var stack = (Node.Stack<?>) Chart.line(data).build(SCOPE);
            assertEquals(n, stack.layers().stream().filter(at -> at.child() instanceof Node.Target).count());
            var commands = Drawing.record(stack, SCOPE, 74).commands();
            assertTrue(commands.stream().noneMatch(DrawCommand.Box.class::isInstance));
            for (var c : commands) {
                if (c instanceof DrawCommand.Sprite sprite) {
                    var r = sprite.rect();
                    assertTrue(r.x() >= 0 && r.y() >= 0);
                    assertTrue(r.x()+r.width() <= stack.width() && r.y()+r.height() <= stack.height());
                }
            }
        }
    }

    @Test void fullCircleUsesAlignedRunsAndKeepsTheHoleClear() {
        var row = (Node.Flow<?>) Chart.ring(List.of(entry(1))).build(SCOPE);
        var stack = (Node.Stack<?>) row.children().getFirst();
        assertEquals(java.util.Collections.nCopies(45, "8"), Drawing.record(stack, SCOPE, 64).commands().stream()
                .filter(DrawCommand.Sprite.class::isInstance)
                .map(s -> ((DrawCommand.Sprite)s).id().split("/")[3]).toList());
        var hits = Drawing.record(Chart.ring(List.of(entry(1))), SCOPE, 74).commands().stream()
                .filter(DrawCommand.Hit.class::isInstance).map(c -> ((DrawCommand.Hit)c).rect()).toList();
        for (int x : List.of(12, 13, 50, 51)) {
            assertEquals(x == 12 || x == 51, hits.stream().anyMatch(r -> r.y() == 32 && r.x() <= x && x < r.x()+r.width()));
        }
        for (var at : stack.layers()) {
            if (at.child() instanceof Node.Target<?> t) {
                var region = (Node.Space<?>) t.child();
                assertFalse(at.x() <= 32 && at.x()+region.width() > 32 && at.y() <= 32 && at.y()+region.height() > 32);
                assertNull(t.action());
            }
        }
    }

    /** Slices start at the top and run clockwise: A is the right upper quarter, B the right lower one, C the left half. */
    @Test void eachSliceShowsItsOwnHint() {
        var data = List.of(Chart.Entry.of(Text.plain("A"), 1, 1), Chart.Entry.of(Text.plain("B"), 1, 2),
                Chart.Entry.of(Text.plain("C"), 2, 3));
        for (var chart : List.of(Chart.pie(data), Chart.ring(data))) {
            var hits = Drawing.record(chart, SCOPE, 74).commands().stream()
                    .filter(DrawCommand.Hit.class::isInstance).map(DrawCommand.Hit.class::cast).toList();
            assertEquals("A 1 (25%)", hintAt(hits, 52, 18));
            assertEquals("B 1 (25%)", hintAt(hits, 52, 46));
            assertEquals("C 2 (50%)", hintAt(hits, 12, 46));
            assertEquals("C 2 (50%)", hintAt(hits, 12, 18));
        }
    }

    private static String hintAt(List<DrawCommand.Hit> hits, int x, int y) {
        var found = hits.stream().filter(h -> x >= h.rect().x() && x < h.rect().x() + h.rect().width()
                && y >= h.rect().y() && y < h.rect().y() + h.rect().height()).toList();
        assertEquals(1, found.size(), "hints at " + x + "," + y);
        return SCOPE.plain(found.getFirst().hint());
    }

    @Test void canvasKeepsCommandsInBoundsAndRetainsOneDegreeAndLegendColors() {
        var small = Chart.Entry.of(Text.plain("A"), 1, 0xff3300);
        var data = List.of(small, entry(359));
        for (var chart : List.of(Chart.line(data), Chart.pie(data), Chart.ring(data))) {
            var drawing = Drawing.record(chart, SCOPE, 74);
            assertTrue(drawing.actions().isEmpty());
            assertFalse(drawing.commands().isEmpty());
            for (var command : drawing.commands()) {
                Rect r = switch (command) {
                    case DrawCommand.Sprite s -> s.rect();
                    case DrawCommand.Hit h -> h.rect();
                    case DrawCommand.Line l -> new Rect(l.x(), l.y(), text(l).length()*5, l.size().pixels());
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
        var a = Chart.Entry.of(Text.plain("A"), 0, 1);
        var b = Chart.Entry.of(Text.plain("周五"), 3, 2);
        var narrow = BuildScope.of(Theme.LIGHT, 90, Locale.CHINA, SCOPE.measure(), SCOPE.resolve());
        var pie = Chart.pie(List.of(a, b));
        assertEquals(Node.column(0, Node.text(Text.plain("A 0 (0%)")), Node.text(Text.plain("周五 3 (100%)"))),
                pie.buildPlain(SCOPE));
        assertTrue(Drawing.record(pie, narrow, 74).commands().stream().anyMatch(c -> c instanceof DrawCommand.Line l
                && text(l).equals("周五 3 (100%)")));
        assertTrue(Drawing.record(Chart.ring(List.of(a)), SCOPE, 74).commands().stream()
                .anyMatch(c -> c instanceof DrawCommand.Line l && text(l).equals("A 0")));
        assertEquals(Node.text(Text.plain("—")), Chart.line(List.of()).build(SCOPE));
        var line = Chart.line(List.of(a,a));
        assertEquals(2, Drawing.record(line, narrow, 74).commands().stream().filter(DrawCommand.Line.class::isInstance).count());
        assertEquals(2, Drawing.record(line, SCOPE, 74).commands().stream()
                .filter(c -> c instanceof DrawCommand.Hit h && h.rect().y() == 26).count());
    }

    @Test void maximumSeriesFitInThePageBody() {
        var line = Chart.line(Collections.nCopies(30, entry(123)));
        var pair = Node.row(4, Node.fill(line), Node.fill(line));
        var lines = Drawing.record(pair, SCOPE, 148).commands().stream()
                .filter(DrawCommand.Line.class::isInstance).map(DrawCommand.Line.class::cast).toList();
        assertEquals(60, lines.size());
        assertTrue(lines.stream().allMatch(l -> text(l).endsWith("123")));
        for (boolean ring : List.of(true, false)) {
            var data = Collections.nCopies(16, entry(1));
            Drawing.record(ring ? Chart.ring(data) : Chart.pie(data), SCOPE, 148);
        }
    }

    @Test void narrowLegendKeepsFiguresAndTinyShares() {
        var scope = BuildScope.of(Theme.LIGHT, 142, Locale.US, SCOPE.measure(), SCOPE.resolve());
        var pie = Chart.pie(List.of(entry(1), entry(1000000)));
        assertTrue(Drawing.record(pie, scope, 74).commands().stream()
                .anyMatch(c -> c instanceof DrawCommand.Line l && text(l).endsWith("1 (<0.01%)")));
    }

    @Test void aSinglePointHasAHint() {
        var drawing = Drawing.record(Chart.line(List.of(entry(7))), SCOPE, 74);
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Hit h
                && SCOPE.plain(h.hint()).endsWith(" 7")));
        assertEquals(1, drawing.commands().stream().filter(DrawCommand.Sprite.class::isInstance).count());
    }

    @Test void lineTilesAreRegisteredAcrossSlopes() {
        for (int n = 2; n <= 30; n++) {
            for (int rise = 0; rise <= 52; rise++) {
                int step = rise;
                var data = IntStream.range(0, n).mapToObj(i -> entry(switch (i % 4) {
                    case 0, 2 -> 0;
                    case 1 -> 52;
                    default -> step;
                })).toList();
                for (var c : Drawing.record(Chart.line(data), SCOPE, 74).commands()) {
                    if (c instanceof DrawCommand.Sprite s) assertNotNull(LayoutSprites.INSTANCE.tile(s.id(), 4));
                }
            }
        }
    }

    @Test void legendPlainViewAndHintsKeepBothColorsAndBold() {
        var label = Text.literal(Component.text("A", NamedTextColor.RED).decorate(TextDecoration.BOLD)
                .append(Component.text("B", NamedTextColor.BLUE)));
        var chart = Chart.pie(List.of(Chart.Entry.of(label, 5, 1)));
        var expected = List.of(new DrawCommand.Run("A", NamedTextColor.RED.value(), true),
                new DrawCommand.Run("B", NamedTextColor.BLUE.value(), true));
        for (var node : List.of(chart, chart.buildPlain(SCOPE))) {
            var commands = Drawing.record(node, SCOPE, 74).commands();
            var line = commands.stream().filter(DrawCommand.Line.class::isInstance)
                    .map(DrawCommand.Line.class::cast).findFirst().orElseThrow();
            assertEquals(expected, line.runs().subList(0, 2));
            assertFalse(line.runs().getLast().bold());
            for (var c : commands) {
                if (c instanceof DrawCommand.Hit h) {
                    var hint = StyledText.read(SCOPE.resolve().apply(h.hint()));
                    assertEquals(expected, hint.runs(0, 2, 0, false, false));
                    assertEquals("AB 5 (100%)", hint.text());
                }
            }
        }
    }

    @Test void oversizedSeriesListEveryValue() {
        assertEquals(31, ((Node.Flow<?>) Chart.line(Collections.nCopies(31, entry(1))).build(SCOPE)).children().size());
        assertEquals(17, ((Node.Flow<?>) Chart.pie(Collections.nCopies(17, entry(1))).build(SCOPE)).children().size());
        assertEquals(17, ((Node.Flow<?>) Chart.ring(Collections.nCopies(17, entry(1))).build(SCOPE)).children().size());
    }

    @Test void normalizesDataButRejectsInvalidColors() {
        assertEquals(0, entry(Double.NaN).value());
        assertEquals(0, entry(Double.POSITIVE_INFINITY).value());
        var negative = Chart.Entry.of(Text.plain("loss"), -1, 0);
        var plain = (Node.Flow<?>) Chart.pie(List.of(negative)).buildPlain(SCOPE);
        assertTrue(SCOPE.plain(((Node.Label<?>) plain.children().getFirst()).text()).startsWith("loss 0"));
        assertEquals(-1, negative.value());
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Chart.Entry.of(Text.plain("bad"), 1, 0xff112233))
                .getMessage().contains("ff112233"));
    }
}
