package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import java.util.List;
import java.util.Locale;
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
}
