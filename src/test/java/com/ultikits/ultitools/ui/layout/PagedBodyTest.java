package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Choice;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.LayoutFallback;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.*;
import static org.junit.jupiter.api.Assertions.*;

class PagedBodyTest {
    private static BuildScope scope(int width, int height) {
        return BuildScope.of(Theme.LIGHT, width, Locale.ENGLISH, LayoutFonts.INSTANCE,
                value -> ((Text.Literal) value).component()).withSize(width, height);
    }

    @Test void measuredWidthsAndGraphemes() {
        for (var word : List.of("中文", "iiiiiiii", "WWWW", "😀😀")) {
            int width = scope(288, 8).width(Text.plain(word), FontSize.BODY, false);
            var scope = scope(width, 15);
            var source = Text.plain(word.repeat(2));
            var page = PagedBody.of(scope, source, 0);
            assertEquals(word, scope.plain(page.text()));
            assertEquals(word.length(), page.nextStart().orElseThrow());
            var rest = PagedBody.of(scope, source, page.nextStart().orElseThrow());
            assertEquals(word, scope.plain(rest.text()));
            assertTrue(rest.nextStart().isEmpty());
        }
        var scope = scope(40, 8);
        assertTrue(PagedBody.of(scope, Text.plain("i".repeat(100)), 0).nextStart().orElseThrow()
                > PagedBody.of(scope, Text.plain("W".repeat(100)), 0).nextStart().orElseThrow());
    }

    @Test void keepsBlankLinesAndTrailingBreakAcrossPages() {
        var scope = scope(90, 16);
        var source = Text.plain("a\r\n\nb\nc\n");
        var first = PagedBody.of(scope, source, 0);
        assertEquals("a\n", scope.plain(first.text()));
        assertEquals(4, first.nextStart().orElseThrow());
        var second = PagedBody.of(scope, source, 4);
        assertEquals("b\nc", scope.plain(second.text()));
        assertEquals(8, second.nextStart().orElseThrow());
        var last = PagedBody.of(scope, source, 8);
        assertEquals("", scope.plain(last.text()));
        assertTrue(last.nextStart().isEmpty());
        assertTrue(PagedBody.of(scope, Text.plain(""), 0).nextStart().isEmpty());
    }

    @Test void stylesSurvivePaginationAndPlainRendering() {
        var scope = scope(80, 10);
        var source = Text.literal(Component.text("one\n", RED).decorate(BOLD)
                .append(Component.text("two", BLUE)).append(Component.text("!").decoration(BOLD, false)));
        var body = PagedBody.<Integer>of(scope, source, 4, FontSize.TITLE);
        var drawing = Drawing.record(body, scope, 10);
        var line = (DrawCommand.Line) drawing.commands().getFirst();
        assertEquals(FontSize.TITLE, line.size());
        assertEquals(List.of(new DrawCommand.Run("two", BLUE.value(), true),
                new DrawCommand.Run("!", RED.value(), false)), line.runs());
        var layout = Layout.<Integer>builder(Text.plain("Read")).root(body).build();
        var plain = (Choice<?>) LayoutFallback.pages(layout, scope).getFirst();
        assertEquals(List.of(body.text()), plain.body());
    }

    @Test void softWrapResumesAfterSpacesAndKeepsDecorations() {
        var source = Text.literal(Component.text("aaa   bbb").decorate(ITALIC, UNDERLINED, STRIKETHROUGH));
        int width = scope(80, 8).width(Text.plain("bbb"), FontSize.BODY, false);
        var scope = scope(width, 8);
        var first = PagedBody.of(scope, source, 0);
        assertEquals("aaa", scope.plain(first.text()));
        assertEquals(6, first.nextStart().orElseThrow());
        var second = PagedBody.of(scope, source, 6);
        assertEquals(Component.text("bbb").decorate(ITALIC, UNDERLINED, STRIKETHROUGH),
                scope.resolve().apply(second.text()));
        assertTrue(second.nextStart().isEmpty());
        assertEquals("aaa\nbbb", scope.plain(PagedBody.of(scope(width, 16), source, 0).text()));
    }

    @Test void wrappingDoesNotDropMarksAttachedToASpace() {
        var scope = BuildScope.of(Theme.LIGHT, 27, Locale.ENGLISH,
                (runs, size) -> runs.stream().mapToInt(run -> run.text().length() * 9).sum(),
                value -> ((Text.Literal) value).component()).withSize(27, 8);
        var source = Text.plain("aaa \u0301bbb");
        int next = PagedBody.of(scope, source, 0).nextStart().orElseThrow();
        assertEquals(3, next);
        assertTrue(scope.plain(PagedBody.of(scope, source, next).text()).startsWith(" \u0301"));
    }

    @Test void ancestorLineLimitCannotHidePartOfAPage() {
        var scope = scope(80, 32);
        var page = PagedBody.of(scope, Text.plain("one\ntwo\nthree\nfour\nfive"), 0);
        var drawing = Drawing.record(Node.box(Style.builder().maxLines(2).build(), page), scope, 32);
        assertEquals(List.of("one", "two", "three", "four"), drawing.commands().stream()
                .filter(DrawCommand.Line.class::isInstance).map(DrawCommand.Line.class::cast)
                .map(line -> line.runs().getFirst().text()).toList());
        assertEquals(19, page.nextStart().orElseThrow());
    }

    @Test void impossibleBoundsAndInvalidOffsetsAreRejected() {
        var source = Text.plain("😀z");
        assertThrows(IllegalArgumentException.class, () -> PagedBody.of(scope(80, 7), source, 0));
        assertThrows(IllegalArgumentException.class, () -> PagedBody.of(scope(0, 8), source, 0));
        assertThrows(IllegalArgumentException.class, () -> PagedBody.of(scope(1, 8), source, 0));
        for (int start : List.of(-1, 1, 4)) {
            assertThrows(IllegalArgumentException.class, () -> PagedBody.of(scope(80, 8), source, start));
        }
        assertThrows(LayoutFonts.Unmeasurable.class,
                () -> PagedBody.of(scope(80, 8), Text.plain("e\u0301"), 0));
    }
}
