package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.TextComponent;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataComponentsTest {
    private static final Text NAME = Text.plain("姓名"), COUNT = Text.plain("Count");
    private static final Text LONG = Text.plain("超长".repeat(100));
    private static final Theme THEME = Theme.LIGHT;

    private BuildScope scope(int width) {
        return new BuildScope(THEME, width, Locale.ENGLISH, (line, size, bold) -> line.length() * 5,
                text -> ((TextComponent) ((Text.Literal) text).component()).content());
    }

    @Test void progressPreservesEndpointsAndSmallValues() {
        assertEquals(0, ProgressBar.pixels(0, 101));
        assertEquals(1, ProgressBar.pixels(Double.MIN_VALUE, 101));
        assertEquals(101, ProgressBar.pixels(1, 101));
        assertThrows(IllegalArgumentException.class, () -> new ProgressBar<>(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new ProgressBar<>(1.1));
    }

    @Test void exactAllocation() {
        var table = table(List.of());
        assertArrayEquals(new int[]{25, 25, 51}, table.widths(101));
        assertThrows(IllegalArgumentException.class, () -> table.widths(27));
        assertThrows(IllegalArgumentException.class, () -> table(List.of(
                new Table.Row<>(NAME, List.of(NAME), null, false))));
    }

    private Table<String> table(List<Table.Row<String>> rows) {
        return new Table<>(List.of(Table.Column.fixed(NAME, 25), Table.Column.weighted(COUNT, 1),
                Table.Column.weighted(LONG, 2)), rows, Text.plain("Empty"));
    }

    @Test void chartLimits() {
        assertThrows(IllegalArgumentException.class, () -> new BarChart.Bar(NAME, -1));
        assertThrows(IllegalArgumentException.class, () -> new BarChart<>(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new StepBar<>(List.of(NAME), 1));
    }

    private Drawing<?> draw(Node<?> node, int width) {
        Drawing<?> drawing = Drawing.record(node, scope(width), 162);
        assertFalse(drawing.commands().isEmpty());
        for (var command : drawing.commands()) {
            Rect rect = switch (command) {
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Hit h -> h.rect();
                case DrawCommand.Line l -> new Rect(l.x(), l.y(), l.text().length() * 5, l.size().pixels());
                default -> throw new AssertionError(command);
            };
            assertTrue(rect.x() >= 0 && rect.y() >= 0 && rect.x() + rect.width() <= width
                    && rect.y() + rect.height() <= 162, command.toString());
        }
        return drawing;
    }

    private List<DrawCommand.Line> lines(Drawing<?> drawing) {
        return drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).toList();
    }

    @Test void alignedRowsAndNamedSelection() {
        var cells = List.of(NAME, Text.plain("3"), LONG);
        var table = table(List.of(new Table.Row<>(NAME, cells, "pick", true),
                new Table.Row<>(COUNT, cells, null, false)));
        var drawing = draw(table, 101);
        assertEquals(List.of(2, 27, 52, 2, 27, 52, 2, 27, 52),
                lines(drawing).stream().map(DrawCommand.Line::x).toList());
        assertEquals(List.of("pick"), drawing.actions());
        var hit = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).findFirst().orElseThrow();
        assertEquals(NAME, hit.name());
        assertEquals(101, hit.rect().width());
        assertEquals(THEME.muted(), lines(drawing).get(6).color());
        assertEquals("Empty", lines(draw(table(List.of()), 101)).getLast().text());
    }

    private List<Integer> fills(Node<?> node, int width) {
        return draw(node, width).commands().stream().filter(DrawCommand.Box.class::isInstance)
                .map(DrawCommand.Box.class::cast).filter(b -> Integer.valueOf(THEME.accent()).equals(b.fill()))
                .map(b -> b.rect().width()).toList();
    }

    @Test void chartAndProgressCoordinates() {
        assertEquals(List.of(), fills(new ProgressBar<>(0), 101));
        assertEquals(List.of(1), fills(new ProgressBar<>(1e-10), 101));
        assertEquals(List.of(101), fills(new ProgressBar<>(1), 101));
        assertEquals(List.of(), fills(new BarChart<>(List.of(new BarChart.Bar(NAME, 0))), 101));
        var chart = new BarChart<>(List.of(new BarChart.Bar(LONG, 1), new BarChart.Bar(COUNT, Long.MAX_VALUE)));
        assertEquals(List.of(1, 201), fills(chart, 201));
        assertEquals(List.of(0, 34, 68), lines(draw(new StepBar<>(List.of(NAME, COUNT, LONG), 1), 102))
                .stream().map(DrawCommand.Line::x).toList());
    }

    private String literal(Node<?> node) {
        return scope(101).resolve().apply(((Node.Label<?>) node).text());
    }

    @Test void plainDataAndActions() {
        var s = scope(101);
        assertEquals("25%", literal(new ProgressBar<>(.25).buildPlain(s)));
        assertEquals("100%", literal(new ProgressBar<>(1).buildPlain(s)));
        var step = new StepBar<>(List.of(NAME, COUNT, LONG), 1);
        var plain = (Node.Flow<?>) step.buildPlain(s);
        assertEquals(List.of("[x] 姓名", "> Count", "[ ] " + "超长".repeat(100)),
                plain.children().stream().map(this::literal).toList());
        var chart = new BarChart<>(List.of(new BarChart.Bar(NAME, Long.MAX_VALUE)));
        assertEquals("姓名: " + Long.MAX_VALUE, literal(((Node.Flow<?>) chart.buildPlain(s)).children().getFirst()));
        var table = table(List.of(new Table.Row<>(NAME, List.of(NAME, COUNT, LONG), "pick", true)));
        var target = (Node.Target<?>) ((Node.Flow<?>) table.buildPlain(s)).children().getLast();
        assertEquals("pick", target.action());
        assertEquals("* 姓名 | Count | " + "超长".repeat(100), literal(target.child()));
        assertThrows(IllegalArgumentException.class, () -> chart.build(scope(10)));
        assertThrows(IllegalArgumentException.class, () -> step.build(scope(10)));
        assertThrows(IllegalArgumentException.class, () -> new ProgressBar<>(1).build(scope(0)));
    }

    @Test void allZeroAndExtremeScales() {
        var chart = new BarChart<>(List.of(new BarChart.Bar(NAME, 0), new BarChart.Bar(COUNT, 0)));
        var rows = (Node.Flow<?>) chart.build(scope(101));
        for (var row : rows.children()) {
            assertEquals(0, ((ProgressBar<?>) ((Node.Flow<?>) row).children().getLast()).fraction());
        }
        var huge = new BarChart<>(List.of(new BarChart.Bar(NAME, 1), new BarChart.Bar(COUNT, Long.MAX_VALUE)));
        var data = (Node.Flow<?>) huge.build(scope(201));
        assertEquals(List.of(1, 201), data.children().stream().map(row ->
                ProgressBar.pixels(((ProgressBar<?>) ((Node.Flow<?>) row).children().getLast()).fraction(), 201)).toList());
    }
}
