package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.UiIcon;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DrawingTest {
    private static final Text NAME = Text.plain("Open");
    private static final TextMeasure FIXED = (line, size, bold) -> line.codePointCount(0, line.length()) * 4;
    private static String plain(Text value) {
        return PlainTextComponentSerializer.plainText().serialize(((Text.Literal) value).component());
    }
    private static BuildScope scope(int width) {
        return new BuildScope(Theme.LIGHT, width, Locale.ENGLISH, FIXED, DrawingTest::plain);
    }
    private static Node<String> target(String value, int w, int h) {
        return new Node.Target<>(NAME, value, null, value, new Node.Space<>(w, h));
    }
    private static List<DrawCommand.Hit> hits(Drawing<?> frame) {
        return frame.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).toList();
    }
    @Test void distributesRemainderInOrderAndCentersShorterChildren() {
        UiComponent<String> part = s -> target("width" + s.width(), s.width(), 4);
        var row = Node.row(1, Node.fill(part), target("middle", 4, 10), Node.fill(part));
        var result = Drawing.record(row, scope(17), 10);
        assertEquals(List.of("width6", "middle", "width5"), result.actions());
        assertEquals(List.of(new Rect(0, 3, 6, 4), new Rect(7, 0, 4, 10), new Rect(12, 3, 5, 4)),
                hits(result).stream().map(DrawCommand.Hit::rect).toList());
    }
    @Test void wrapsWordsAndCodePoints() {
        var result = Drawing.record(Node.text(Text.plain("one two\n中文😀天a")), scope(16), 32);
        assertEquals(List.of("one", "two", "中文😀天", "a"),
                result.commands().stream().map(c -> ((DrawCommand.Line) c).text()).toList());
    }
    @Test void flipsPopupAndBlocksDismissBelowContent() {
        var overlay = new Node.Overlay<>(target("anchor", 5, 3), target("item", 10, 6), NAME, "close");
        var stack = new Node.Stack<>(20, 12, List.of(new Node.At<>(15, 9, overlay)));
        var result = Drawing.record(stack, scope(20), 12);
        assertEquals(List.of("anchor", "close", "item"), result.actions());
        var regions = hits(result);
        assertEquals(new Rect(0, 0, 20, 12), regions.get(1).rect());
        assertNull(regions.get(2).actionId());
        assertEquals(new Rect(10, 3, 10, 6), regions.get(2).rect());
        assertEquals(regions.get(2).rect(), regions.get(3).rect());
        assertEquals(2, regions.get(3).actionId());
    }

    private static Drawing<String> draw(Layout<String> page) {
        return Drawing.layout(page, Locale.ENGLISH, FIXED, DrawingTest::plain);
    }

    @Test void iconSizeDescribesTheSlotAndOnlySupportsEightOrSixteen() {
        var head = UiIcon.head(new UUID(0, 42));
        for (int size : List.of(0, 7, 9, 15, 17)) {
            assertTrue(assertThrows(IllegalArgumentException.class,
                    () -> new Node.Icon<>(head, size)).getMessage().contains("size"));
        }
        var result = Drawing.record(Node.row(0, new Node.Icon<>(head, 16), new Node.Icon<>(head, 8)), scope(24), 16);
        assertEquals(List.of(new DrawCommand.Icon(head, 0, 0, 16), new DrawCommand.Icon(head, 16, 4, 8)),
                result.commands());
    }

    @Test void panelShrinksAroundAlignedContentUnlessGivenVerticalFill() {
        var aligned = new Node.Align<>(Node.Alignment.END, Node.Alignment.CENTER, target("next", 4, 4));
        var builder = Layout.<String>builder(NAME).root(aligned).footer(target("back", 8, 8));
        var panel = draw(builder.build());
        assertEquals(30, panel.height());
        assertEquals(new Rect(284, 14, 4, 4), hits(panel).getFirst().rect());
        assertEquals(new Rect(0, 22, 8, 8), hits(panel).getLast().rect());
        var filled = draw(builder.root(Node.column(0, Node.fill(aligned))).build());
        assertEquals(162, filled.height());
        assertEquals(80, hits(filled).getFirst().rect().y());
        assertEquals(154, hits(filled).getLast().rect().y());
    }

    @Test void popupExtendsShortPanelAndPaintsAfterFooter() {
        var layer = new Node.Overlay<>(target("anchor", 8, 4), target("item", 16, 20), NAME, "dismiss");
        var result = draw(Layout.<String>builder(NAME).root(layer).footer(target("back", 9, 6)).build());
        assertEquals(List.of("anchor", "back", "dismiss", "item"), result.actions());
        assertEquals(38, result.height());
        assertEquals(new Rect(0, 0, 288, 38), hits(result).get(2).rect());
        assertEquals(new Rect(0, 18, 16, 20), hits(result).getLast().rect());
        assertEquals(new Rect(0, 0, 50, 70), hits(Drawing.record(layer, scope(50), 70)).get(1).rect());
    }

    @Test void fullTitleAndDecorationUseNoContentSpace() {
        var builder = Layout.<String>builder(NAME).appearance(Layout.Appearance.FULL)
                .root(target("go", 288, 150)).footer(target("back", 288, 8));
        var page = builder.build();
        assertNull(page.backgroundImage());
        assertEquals(Duration.ofMillis(300), page.fadeIn());
        var result = draw(page);
        assertEquals(162, result.height());
        assertEquals(2, result.commands().size());
        assertEquals(new Rect(0, 0, 288, 150), hits(result).getFirst().rect());
        assertEquals(new Rect(0, 154, 288, 8), hits(result).getLast().rect());
        for (Duration value : List.of(Duration.ZERO, Duration.ofMillis(400))) {
            var decorated = builder.backgroundImage("clouds").fadeIn(value).build();
            assertEquals("clouds", decorated.backgroundImage());
            assertEquals(value, decorated.fadeIn());
            assertEquals(result, draw(decorated));
        }
        fails(() -> draw(builder.root(target("go", 288, 151)).build()), "root", "151", "150");
        fails(() -> draw(builder.footer(target("back", 2, 159)).build()), "footer", "163", "162");
    }

    private static void fails(Runnable operation, String... details) {
        String reason = assertThrows(IllegalArgumentException.class, operation::run).getMessage();
        for (String detail : details) { assertTrue(reason.contains(detail), reason); }
    }

    @Test void invalidArgumentsIdentifyFields() {
        var space = new Node.Space<String>(1, 1);
        assertTrue(assertThrows(IllegalStateException.class, () -> Layout.builder(NAME).build())
                .getMessage().contains("root"));
        for (var value : List.of(Duration.ofNanos(-1), Duration.ofMillis(400).plusNanos(1))) {
            fails(() -> Layout.<String>builder(NAME).root(space).fadeIn(value).build(), "fadeIn");
        }
        fails(() -> new Node.Space<>(-1, 0), "width");
        fails(() -> new Node.Image<>("a", 1, -1), "height");
        fails(() -> new Node.At<>(0, -1, space), "y");
        fails(() -> Style.builder().padding(-1).build(), "padding");
        fails(() -> new Node.Fill<>(0, space), "weight");
        fails(() -> Node.grid(0, 1, space), "columns");
        fails(() -> Node.row(-1, space), "gap");
        fails(() -> Drawing.record(Node.fill(space), scope(10), 10), "Fill", "bounded");
        fails(() -> Drawing.record(Node.column(Integer.MAX_VALUE, space, space, space), scope(10), 10),
                "height", "4294967294", "10");
        fails(() -> Drawing.record(Node.box(Style.builder().padding(Integer.MAX_VALUE).build(), space),
                scope(8), 8), "padding", "4294967294");
    }

    @Test void reportsBadComponentAndPathWithoutStackOverflow() {
        record Badge(int w) implements UiComponent<String> {
            public Node<String> build(BuildScope scope) { return new Node.Space<>(w, 1); }
        }
        record Loop(boolean next) implements UiComponent<String> {
            public Node<String> build(BuildScope scope) { return new Loop(!next); }
        }
        var nested = Node.column(0, Node.row(1, new Badge(289)));
        fails(() -> draw(Layout.<String>builder(NAME).root(nested).build()),
                "root/Flow[0]/Flow[0]/Badge/Space", "width", "289", "288");
        fails(() -> Drawing.record(new Loop(true), scope(1), 1), "root/Loop", "depth");
        UiComponent<String> broken = s -> null;
        fails(() -> Drawing.record(broken, scope(1), 1), "root/", "null", "build");
    }

    @Test void wordsBreakOnlyWhenTooLongAndEllipsisCountsTowardsWidth() {
        var text = Node.text(Text.plain("hi world\nabcdefgh😀\n中文中文中文"));
        var result = Drawing.record(text, scope(20), 48);
        assertEquals(List.of("hi", "world", "abcde", "fgh😀", "中文中文中", "文"),
                result.commands().stream().map(c -> ((DrawCommand.Line) c).text()).toList());
        var label = new Node.Label<>(Text.plain("😀😀😀😀"), FontSize.SMALL, 123, true, Node.Overflow.ELLIPSIS);
        assertEquals(List.of(new DrawCommand.Line("😀😀…", 0, 0, FontSize.SMALL, 123, true)),
                Drawing.record(label, scope(12), 7).commands());
        fails(() -> Drawing.record(label, scope(3), 7), "ellipsis", "4", "3");
        fails(() -> Drawing.record(text, scope(3), 8), "width", "4", "3");
        fails(() -> Drawing.record(text, scope(20), 47), "height", "48", "47");
    }

    @Test void gridSplitsWidthAndUsesTallestCellOfEachRow() {
        UiComponent<String> cell = s -> target("cell", s.width(), 4);
        var grid = Node.grid(3, 1, cell, target("tall", 6, 9), cell, cell);
        var result = Drawing.record(grid, scope(21), 14);
        assertEquals(14, result.height());
        assertEquals(List.of(new Rect(0, 0, 7, 4), new Rect(8, 0, 6, 9),
                        new Rect(15, 0, 6, 4), new Rect(0, 10, 7, 4)),
                hits(result).stream().map(DrawCommand.Hit::rect).toList());
        fails(() -> Drawing.record(grid, scope(21), 13), "Flow[3]", "height", "4", "3");
    }

    @Test void weightedFillsLeaveNoHolesAndDoNotOverflowIntegerArithmetic() {
        UiComponent<String> part = s -> target("part", s.width(), 4);
        var row = Node.row(0, new Node.Fill<>(1_000_000_000, part), new Node.Fill<>(2_000_000_000, part));
        for (int width = 1; width <= Layout.CONTENT_WIDTH; width++) {
            var regions = hits(Drawing.record(row, scope(width), 4));
            int first = width - 2 * width / 3;
            assertEquals(new Rect(0, 0, first, 4), regions.getFirst().rect());
            assertEquals(new Rect(first, 0, width - first, 4), regions.getLast().rect());
        }
    }

    @Test void stackKeepsPaintOrderAndRejectsOverflowAtOffset() {
        var base = new Node.At<>(0, 0, target("base", 10, 8));
        var top = new Node.At<>(2, 1, target("top", 8, 7));
        var stack = new Node.Stack<>(10, 8, List.of(base, top));
        var result = Drawing.record(stack, scope(10), 8);
        assertEquals(List.of("base", "top"), result.actions());
        assertEquals(1, hits(result).getLast().actionId());
        assertEquals(new Rect(2, 1, 8, 7), hits(result).getLast().rect());
        fails(() -> Drawing.record(new Node.Stack<>(9, 8, List.of(top)), scope(10), 8),
                "Stack[0]", "width", "8", "7");
    }

    @Test void overlayRejectsInsufficientRoomDuplicatesAndNativeControls() {
        var overlay = new Node.Overlay<>(target("anchor", 2, 2), target("item", 7, 5), NAME, "dismiss");
        var control = new Node.NativeControl<String>(ToggleInput.of("on", NAME, true), 2, 2);
        var middle = new Node.Stack<>(10, 10, List.of(new Node.At<>(4, 4, overlay)));
        fails(() -> Drawing.record(middle, scope(10), 10), "popup", "width", "7", "6");
        fails(() -> Drawing.record(middle, scope(12), 10), "popup", "height", "5", "4");
        fails(() -> Drawing.record(Node.row(0, overlay, overlay), scope(12), 10), "only one Overlay");
        fails(() -> draw(Layout.<String>builder(NAME).root(overlay).footer(control).build()), "NativeControl");
        fails(() -> Drawing.record(Node.row(0, overlay, control), scope(12), 10), "NativeControl");
    }

    @Test void allCommandKindsFitInsidePaddedBoxAndKeepActionMetadata() {
        var input = ToggleInput.of("on", NAME, true);
        var head = UiIcon.head(new UUID(0, 1));
        var hint = Text.plain("More");
        var row = Node.<String>row(1, new Node.Icon<>(head, 8), new Node.Sprite<>("tick", 4, 4, 123),
                new Node.Image<>("cloud", 4, 4), new Node.NativeControl<>(input, 10, 8),
                new Node.Target<>(NAME, "open", hint, "entry", Node.text(NAME)));
        var style = Style.builder().padding(2).fill(12).border(34).radius(2).shadow(true).build();
        var result = Drawing.record(Node.box(style, row), scope(50), 12);
        assertEquals(List.of(new DrawCommand.Box(new Rect(0, 0, 50, 12), 12, 34, 2, true),
                new DrawCommand.Icon(head, 2, 2, 8), new DrawCommand.Sprite("tick", new Rect(11, 4, 4, 4), 123),
                new DrawCommand.Image("cloud", new Rect(16, 4, 4, 4)),
                new DrawCommand.NativeControl(input, new Rect(21, 2, 10, 8)),
                new DrawCommand.Hit(new Rect(32, 2, 16, 8), 0, NAME, hint, "entry"),
                new DrawCommand.Line("Open", 32, 2, FontSize.BODY, Theme.LIGHT.text(), false)), result.commands());
        assertEquals(List.of("open"), result.actions());
        assertThrows(UnsupportedOperationException.class, () -> result.actions().clear());
        assertThrows(UnsupportedOperationException.class, () -> result.commands().clear());
    }
}
