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

    private Drawing<?> draw(Node<?> node, int width, int height) {
        Drawing<?> drawing = Drawing.record(node, scope(width), height);
        assertFalse(drawing.commands().isEmpty());
        for (var command : drawing.commands()) {
            Rect rect = switch (command) {
                case DrawCommand.Box b -> b.rect();
                case DrawCommand.Hit h -> h.rect();
                case DrawCommand.Line l -> new Rect(l.x(), l.y(), l.text().length() * 5, l.size().pixels());
                default -> throw new AssertionError(command);
            };
            assertTrue(rect.x() >= 0 && rect.y() >= 0 && rect.x() + rect.width() <= width
                    && rect.y() + rect.height() <= height, command.toString());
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
        var drawing = draw(table, 101, 38);
        var boxes = drawing.commands().stream().filter(DrawCommand.Box.class::isInstance)
                .map(DrawCommand.Box.class::cast).map(DrawCommand.Box::rect).toList();
        var labels = lines(drawing);
        assertEquals(9, boxes.size());
        assertEquals(9, labels.size());
        int[] edges = {0, 25, 50, 101};
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                int index = row * 3 + col;
                Rect cell = new Rect(edges[col], row * 13, edges[col + 1] - edges[col], 12);
                assertEquals(cell, boxes.get(index));
                var label = labels.get(index);
                assertEquals(cell.x() + 2, label.x());
                assertEquals(cell.y() + 2, label.y());
                assertTrue(label.text().length() * 5 <= cell.width() - 4);
            }
            assertTrue(labels.get(row * 3 + 2).text().endsWith("…"));
        }
        assertEquals("姓名", labels.getFirst().text());
        assertEquals("Cou…", labels.get(1).text());
        assertEquals(THEME.accent(), labels.get(3).color());
        assertEquals(List.of("pick"), drawing.actions());
        var hit = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).findFirst().orElseThrow();
        assertEquals(NAME, hit.name());
        assertEquals(new Rect(0, 13, 101, 12), hit.rect());
        assertEquals(THEME.muted(), lines(drawing).get(6).color());
        assertEquals("Empty", lines(draw(table(List.of()), 101, 21)).getLast().text());
    }

    private List<Integer> fills(Node<?> node, int width) {
        return draw(node, width, node instanceof BarChart<?> chart ? 20 * chart.bars().size() - 4 : 6).commands().stream().filter(DrawCommand.Box.class::isInstance)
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
        assertEquals(List.of(0, 34, 68), lines(draw(new StepBar<>(List.of(NAME, COUNT, LONG), 1), 102, 12))
                .stream().map(DrawCommand.Line::x).toList());
    }

    @Test void multilingualLabelsKeepValuesAndStepStates() {
        var steps = new StepBar<>(List.of(NAME, COUNT, LONG), 1);
        var labels = lines(draw(steps, 102, 12));
        assertEquals(List.of("姓名", "Count", "超长超长超…"), labels.stream().map(DrawCommand.Line::text).toList());
        assertEquals(List.of(THEME.success(), THEME.accent(), THEME.muted()),
                labels.stream().map(DrawCommand.Line::color).toList());
        assertTrue(labels.get(1).bold());

        var chart = new BarChart<>(List.of(new BarChart.Bar(NAME, 0), new BarChart.Bar(COUNT, 10),
                new BarChart.Bar(Text.plain("Long".repeat(100)), 3)));
        var values = lines(draw(chart, 44, 56));
        assertEquals(List.of("姓名", "0", "Count", "10", "LongLo…", "3"),
                values.stream().map(DrawCommand.Line::text).toList());
        assertEquals(List.of(39, 34, 39), List.of(values.get(1).x(), values.get(3).x(), values.get(5).x()));
    }

    @Test void narrowLayoutsRejectOrKeepOnePixel() {
        assertThrows(IllegalArgumentException.class, () -> draw(table(List.of()), 48, 21));
        assertThrows(IllegalArgumentException.class, () -> draw(new StepBar<>(List.of(NAME, COUNT), 0), 15, 12));
        var chart = new BarChart<>(List.of(new BarChart.Bar(NAME, 1)));
        assertThrows(IllegalArgumentException.class, () -> draw(chart, 16, 16));
        assertEquals(List.of(1), fills(new ProgressBar<>(Double.MIN_VALUE), 1));
        assertThrows(IllegalArgumentException.class, () -> draw(new ProgressBar<>(1), 0, 6));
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
