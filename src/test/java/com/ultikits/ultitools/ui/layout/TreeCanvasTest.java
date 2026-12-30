package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TreeCanvasTest {
    private static final BuildScope SCOPE = BuildScope.of(Theme.LIGHT, 80, Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(run -> run.text().length() * 6).sum(),
            t -> ((Text.Literal) t).component());
    private static final Text NAME = Text.plain("文件");
    private static final TreeList.Entry<String> LEAF = TreeList.Entry.of("child", NAME, "pick", List.of());
    private static final TreeList.Entry<String> ROOT = TreeList.Entry.of("root", NAME, "toggle", List.of(LEAF));

    @Test void hiddenDuplicatesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> TreeList.of(List.of(ROOT, LEAF), Set.of(), null, 1, 2));
    }

    @Test void pageClampsAfterCollapseAndNamesNeedNotBeUnique() {
        var tree = TreeList.of(List.of(ROOT), Set.of("root"), "child", 2, 1);
        assertEquals(2, tree.pageCount());
        assertEquals(2, tree.page());
        var closed = TreeList.of(List.of(ROOT), Set.of(), null, tree.page(), 1);
        assertEquals(1, closed.page());
        assertEquals(1, closed.pageCount());
        var plain = (Node.Flow<String>) tree.buildPlain(SCOPE);
        var target = (Node.Target<String>) plain.children().getFirst();
        assertEquals("child", target.key());
        assertEquals("pick", target.action());
        assertTrue(SCOPE.plain(target.name()).contains("文件"));
    }

    @Test void pagesStartAtOneAndClampAtBothEnds() {
        for (int request : new int[]{Integer.MIN_VALUE, 0, 1, 2, Integer.MAX_VALUE}) {
            var tree = TreeList.of(List.of(ROOT), Set.of("root"), null, request, 1);
            assertEquals(request <= 1 ? 1 : 2, tree.page());
            assertEquals(List.of(request <= 1 ? "toggle" : "pick"), Drawing.record(tree, SCOPE, 14).actions());
        }
        var empty = TreeList.of(List.of(), Set.of(), null, 7, 1);
        assertEquals(1, empty.page());
        assertEquals(1, empty.pageCount());
    }

    @Test void rejectsInvalidDimensionsOriginsAndTreeEntries() {
        assertThrows(IllegalArgumentException.class, () -> Canvas.builder(0, 1));
        assertThrows(IllegalArgumentException.class, () -> Canvas.builder(1, 0));
        var canvas = Canvas.<String>builder(2, 3);
        for (int[] point : new int[][]{{-1, 0}, {0, -1}, {2, 0}, {0, 3}}) {
            assertThrows(IllegalArgumentException.class, () -> canvas.at(point[0], point[1], Node.text(NAME)));
        }
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[1][1], 0, NAME));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[1][32], 10, NAME));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[32][1], 6, NAME));
        assertThrows(IllegalArgumentException.class, () -> TreeList.of(List.of(ROOT), Set.of(), null, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> TreeList.Entry.of(" ", NAME, "pick", List.of()));
        var blank = TreeList.Entry.of("blank", Text.plain(" "), "pick", List.of());
        var tree = TreeList.of(List.of(blank), Set.of(), null, 1, 1);
        assertEquals(List.of("pick"), Drawing.record(tree, SCOPE, 180).actions());
        assertEquals(List.of("pick"), Drawing.record(tree.buildPlain(SCOPE), SCOPE, 180).actions());
    }

    @Test void measuredTreeAndChartTextGrowsLinearly() {
        var units = new java.util.concurrent.atomic.AtomicInteger();
        var narrow = BuildScope.of(Theme.DARK, 40, SCOPE.locale(), (runs, size) -> {
            int width = 0;
            for (var run : runs) {
                units.addAndGet(run.text().length());
                width += run.text().replace("\u200b","").length() * 5;
            }
            return width;
        }, SCOPE.resolve());
        var label = Text.plain("\u200b".repeat(512) + "Long enough to clip");
        var row = TreeList.Entry.of("key", label, "pick", List.of());
        var tree = TreeList.of(List.of(row), Set.of(), null, 1, 1);
        assertNotNull(tree.build(narrow));
        assertTrue(units.get() < 512 * 10, units::toString);
        units.set(0);
        var chart = Chart.<String>line(List.of(Chart.Entry.of(label,1,123)));
        assertNotNull(chart.build(narrow));
        assertTrue(units.get() < 512 * 10, units::toString);
    }

    @Test void canvasSnapshots() {
        var builder = Canvas.<String>builder(80, 32).at(4, 5, Node.text(NAME));
        var first = (Node.Stack<String>) builder.build();
        var second = (Node.Stack<String>) builder.at(4, 5, Node.text(NAME)).build();
        assertEquals(2, second.layers().size());
        assertEquals(List.of(Node.at(4, 5, Node.text(NAME))), first.layers());
    }

    @Test void treeShortensOnlyWhenTheLabelWouldEnterTheChevronGap() {
        var tree = TreeList.of(List.of(ROOT, TreeList.Entry.of("leaf", NAME, "pick", List.of())), 2);
        for (int width : List.of(24, 25, 26)) {
            var drawing = Drawing.record(tree, SCOPE.withSize(width, 28), 28);
            var hits = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                    .map(DrawCommand.Hit.class::cast).toList();
            assertEquals(2, hits.size());
            for (var hit : hits) {
                if (width < 26) assertEquals(hit.name(), hit.hint());
                else assertNull(hit.hint());
            }
        }
    }

    @Test void deepTreeUsesBoundedIndent() {
        var ids = new HashSet<String>();
        var entry = LEAF;
        for (int i = 0; i < 10000; i++) {
            ids.add("id" + i);
            entry = TreeList.Entry.of("id" + i, NAME, "toggle", List.of(entry));
        }
        var tree = TreeList.of(List.of(entry), ids, null, 10001, 1);
        var column = (Node.Flow<String>) tree.build(SCOPE);
        var target = (Node.Target<String>) column.children().getFirst();
        assertEquals("child", target.key());
        var drawn = Drawing.record(tree, SCOPE, 14);
        assertEquals(36 + 14, assertInstanceOf(DrawCommand.Line.class, drawn.commands().getLast()).x());
        assertThrows(IllegalArgumentException.class, () -> tree.build(
                BuildScope.of(Theme.LIGHT, 23, Locale.ENGLISH, SCOPE.measure(), SCOPE.resolve())));
    }

    @Test void pixelsBoundCostWithoutApproximatingColors() {
        int[][] cells = new int[32][32];
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) { cells[y][x] = x + 32 * y; }
        }
        var error = assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(cells, 1, NAME));
        assertTrue(error.getMessage().contains("1024"));
        assertTrue(error.getMessage().contains("513"));
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) { cells[y][x] = (x + y) % 2; }
        }
        var art = new PixelArt<>(cells, 1, NAME);
        cells[0][0] = 77;
        assertEquals(513, ((Node.Stack<?>) art.build(SCOPE)).layers().size());
        assertEquals(Node.text(NAME), art.buildPlain(SCOPE));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[33][1], 1, NAME));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[1][33], 1, NAME));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[][]{{1}, {}}, 1, NAME));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[][]{{PixelArt.TRANSPARENT, -2}}, 1, NAME));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[][]{{0x01000000}}, 1, NAME));
    }

    @Test void transparentMarkerDoesNotSwallowArgbWhiteOrHalfBlack() {
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[][]{{-1}}, 1, NAME));
        assertThrows(IllegalArgumentException.class, () -> new PixelArt<>(new int[][]{{0x80000000}}, 1, NAME));
        var rgb = new PixelArt<Integer>(new int[][]{{0xffffff, 0, PixelArt.TRANSPARENT}}, 1, NAME);
        assertEquals(2, Drawing.record(rgb, SCOPE, 1).commands().size());
    }

    @Test void transparentCellsKeepTheSlotAndThePlainAlternative() {
        int hole = PixelArt.TRANSPARENT;
        var art = new PixelArt<Integer>(new int[][]{{hole,hole,hole},{hole,hole,hole}},4,NAME);
        var stack = (Node.Stack<?>)art.build(SCOPE);
        assertEquals(12,stack.width());
        assertEquals(8,stack.height());
        assertTrue(Drawing.record(art,SCOPE,8).commands().isEmpty());
        assertEquals(Node.text(NAME),art.buildPlain(SCOPE));
        var solid = new PixelArt<Integer>(new int[][]{{0,0,hole,0},{0,0,hole,0}},2,NAME);
        assertEquals(2,Drawing.record(solid,SCOPE,4).commands().size());
        assertThrows(IllegalArgumentException.class,() -> new PixelArt<>(new int[][]{{hole},{}},1,NAME));
    }

    @Test void transparentArtCountsOnlyVisibleRunsAgainstTheLimit() {
        int[][] cells = new int[32][32];
        for (int i=0; i<1024; i++) cells[i/32][i%32] = i<513 ? i : PixelArt.TRANSPARENT;
        assertEquals(513,Drawing.record(new PixelArt<>(cells,1,NAME),SCOPE,32).commands().size());
        cells[16][1] = 513;
        var error = assertThrows(IllegalArgumentException.class,() -> new PixelArt<>(cells,1,NAME));
        assertTrue(error.getMessage().contains("514"));
        assertTrue(error.getMessage().contains("513"));
    }

    @Test void mergesOnlyConsecutiveRunsAndRetainsRgb() {
        int rgb = 0x9cebac;
        int[][] cells = {{0, rgb, rgb, 0}, {0, rgb, rgb, 0}, {0, 0, 0, 0}, {0, rgb, rgb, 0}};
        var art = new PixelArt<>(cells, 2, NAME);
        cells[0][1] = 0;
        var stack = (Node.Stack<?>) art.build(SCOPE);
        assertEquals(3, stack.layers().size());
        var first = stack.layers().get(1);
        assertEquals(2, first.x());
        assertEquals(0, first.y());
        var style = ((Node.Box<?>) first.child()).style();
        assertEquals(4, style.width());
        assertEquals(4, style.height());
        assertEquals(rgb, style.fill());
        assertEquals(6, stack.layers().getLast().y());
    }

    @Test void bothViewsRetainColorsAndBoldAcrossLineBreaks() {
        var label = Text.literal(Component.text("Red\n", TextColor.color(0xff0000)).decorate(TextDecoration.BOLD)
                .append(Component.text("蓝", TextColor.color(0x0000ff)).decoration(TextDecoration.BOLD, false)));
        var entry = TreeList.Entry.of("id", label, "pick", List.of());
        var tree = TreeList.of(List.of(entry), Set.of(), "id", 1, 1);
        for (boolean plain : List.of(false, true)) {
            var node = plain ? tree.buildPlain(SCOPE) : tree.build(SCOPE);
            var drawing = Drawing.record(node, SCOPE, 14);
            inside(drawing, 80, 14);
            var runs = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                    .flatMap(c -> ((DrawCommand.Line)c).runs().stream()).toList();
            assertEquals(plain ? 3 : 2, runs.size());
            assertEquals(new DrawCommand.Run("Red ", 0xff0000, true), runs.get(runs.size()-2));
            assertEquals(new DrawCommand.Run("蓝", 0x0000ff, false), runs.getLast());
        }
    }

    @Test void recordsTreeWithFullHitNamesAndDisabledRows() {
        var disabled = TreeList.Entry.<String>of("other", Text.plain("disabled".repeat(100)), null, List.of());
        var tree = TreeList.of(List.of(ROOT, disabled), Set.of("root"), "child", 1, 3);
        var drawing = Drawing.record(tree, SCOPE, 42);
        inside(drawing, 80, 42);
        assertEquals(List.of("toggle", "pick"), drawing.actions());
        var hover = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).filter(hit -> hit.actionId() == null).toList();
        assertEquals(1, hover.size());
        assertEquals("disabled".repeat(100), SCOPE.plain(hover.getFirst().hint()));
        var hits = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).filter(hit -> hit.actionId() != null).toList();
        assertEquals(List.of("root", "child"), hits.stream().map(DrawCommand.Hit::key).toList());
        assertEquals(new Rect(0, 14, 80, 14), hits.getLast().rect());
        assertTrue(SCOPE.plain(hits.getLast().name()).contains("文件"));
        var lines = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).toList();
        assertEquals(3, lines.size());
        assertEquals(20, lines.get(1).x());
        assertEquals(17, lines.get(1).y());
        assertTrue(lines.get(1).runs().getFirst().bold());
        assertEquals(Theme.LIGHT.accent(), lines.get(1).runs().getFirst().color());
        assertEquals(Theme.LIGHT.muted(), lines.getLast().runs().getFirst().color());
        assertTrue(lines.getLast().runs().getFirst().text().startsWith("disabled"));
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(tree, SCOPE, 41));
    }

    @Test void recordsOverlappingLayersInInsertionOrder() {
        var builder = Canvas.<String>builder(40, 20);
        for (String key : List.of("back", "front")) {
            builder.at(2, 4, Node.target(NAME, key, Node.text(NAME)).key(key));
        }
        var drawing = Drawing.record(builder.build(), SCOPE, 20);
        inside(drawing, 40, 20);
        assertEquals(List.of("back", "front"), drawing.actions());
        var hits = drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).toList();
        assertEquals(List.of("back", "front"), hits.stream().map(DrawCommand.Hit::key).toList());
        for (var hit : hits) { assertEquals(new Rect(2, 4, 12, 8), hit.rect()); }
    }

    @Test void recordsMergedPixelRectanglesAtScale() {
        int[][] cells = {{0, 1, 1, 0}, {0, 1, 1, 0}, {2, 0, 0, 0}};
        var art = new PixelArt<>(cells, 3, NAME);
        cells[0][1] = 0;
        var drawing = Drawing.record(art, SCOPE, 9);
        inside(drawing, 12, 9);
        assertEquals(List.of(
                new DrawCommand.Box(new Rect(0, 0, 12, 9), 0, null, 0, false),
                new DrawCommand.Box(new Rect(3, 0, 6, 6), 1, null, 0, false),
                new DrawCommand.Box(new Rect(0, 6, 3, 3), 2, null, 0, false)), drawing.commands());
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(art,
                BuildScope.of(Theme.LIGHT, 11, Locale.ENGLISH, SCOPE.measure(), SCOPE.resolve()), 9));
    }

    @Test void narrowTreeEllipsizesBilingualLabelsButKeepsFullActionNames() {
        var narrow = BuildScope.of(Theme.LIGHT, 26, Locale.CHINESE, SCOPE.measure(), SCOPE.resolve());
        for (String label : List.of("目录", "File", "文件".repeat(500), "File".repeat(500))) {
            var entry = TreeList.Entry.of("id", Text.plain(label), "open", List.of());
            var tree = TreeList.of(List.of(entry), Set.of(), null, 1, 1);
            var drawing = Drawing.record(tree, narrow, 14);
            inside(drawing, 26, 14);
            var hit = assertInstanceOf(DrawCommand.Hit.class, drawing.commands().getFirst());
            assertEquals(label, narrow.plain(hit.name()));
            if (label.length() > 2) { assertEquals(label, narrow.plain(hit.hint())); }
            var line = assertInstanceOf(DrawCommand.Line.class, drawing.commands().getLast());
            assertEquals(label.length() <= 2 ? label : label.substring(0, 1) + "…", line.runs().getFirst().text());
            var plain = (Node.Flow<String>) tree.buildPlain(narrow);
            var target = (Node.Target<String>) plain.children().getFirst();
            assertEquals("[0] " + label, narrow.plain(target.name()));
        }
        var tooNarrow = BuildScope.of(Theme.LIGHT, 23, Locale.ENGLISH, SCOPE.measure(), SCOPE.resolve());
        var tree = TreeList.of(List.of(ROOT), Set.of(), null, 1, 1);
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(tree, tooNarrow, 14));
    }

    @Test void positionedAlternativesWrapWithinRemainingSpaceOrRejectOverflow() {
        for (String label : List.of("图案", "Mark", "图案".repeat(16), "Mark".repeat(8))) {
            var art = new PixelArt<String>(new int[][]{{0}}, 1, Text.plain(label));
            var canvas = Canvas.<String>builder(26, 68).at(2, 4, art.buildPlain(SCOPE)).build();
            var drawing = Drawing.record(canvas, SCOPE, 68);
            inside(drawing, 26, 68);
            var content = new StringBuilder();
            for (var command : drawing.commands()) {
                var line = assertInstanceOf(DrawCommand.Line.class, command);
                assertEquals(2, line.x());
                assertTrue(line.y() >= 4);
                content.append(line.runs().getFirst().text());
            }
            assertEquals(label, content.toString());
            var tooNarrow = BuildScope.of(Theme.LIGHT, 25, Locale.ENGLISH, SCOPE.measure(), SCOPE.resolve());
            assertThrows(IllegalArgumentException.class, () -> Drawing.record(canvas, tooNarrow, 68));
        }
        var overflow = Canvas.<String>builder(24, 8).at(0, 0, Node.text(Text.plain("x".repeat(500)))).build();
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(overflow, SCOPE, 8));
    }

    @Test void checkerboardDrawsExactly513BoundedBoxes() {
        int[][] cells = new int[32][32];
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) { cells[y][x] = (x + y) % 2; }
        }
        var drawing = Drawing.record(new PixelArt<>(cells, 1, NAME), SCOPE, 32);
        inside(drawing, 32, 32);
        assertEquals(513, drawing.commands().size());
        for (var command : drawing.commands()) { assertInstanceOf(DrawCommand.Box.class, command); }
    }

    private static void inside(Drawing<?> drawing, int width, int height) {
        assertFalse(drawing.commands().isEmpty());
        for (var cmd : drawing.commands()) {
            Rect rect = switch (cmd) {
                case DrawCommand.Line line -> new Rect(line.x(), line.y(),
                        SCOPE.measure().width(line.runs(), line.size()), line.size().pixels());
                case DrawCommand.Box box -> box.rect();
                case DrawCommand.Hit hit -> hit.rect();
                default -> throw new AssertionError(cmd);
            };
            assertTrue(rect.x() >= 0 && rect.y() >= 0 && rect.x() + rect.width() <= width
                    && rect.y() + rect.height() <= height, cmd::toString);
        }
    }
}
