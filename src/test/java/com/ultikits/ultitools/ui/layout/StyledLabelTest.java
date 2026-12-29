package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.text.internal.Catalogue;
import com.ultikits.ultitools.text.internal.TextEngine;
import com.ultikits.ultitools.ui.layout.DrawCommand.Line;
import com.ultikits.ultitools.ui.layout.DrawCommand.Run;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.junit.jupiter.api.Test;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.BOLD;
import static org.junit.jupiter.api.Assertions.*;

class StyledLabelTest {
    private static final TextMeasure HALF = (runs, size) ->
            (runs.stream().mapToInt(r -> r.text().length() * (r.bold() ? 5 : 3)).sum() + 1) / 2;

    private static BuildScope scope(int width) {
        return BuildScope.of(Theme.LIGHT, width, Locale.ENGLISH, HALF, t -> ((Text.Literal) t).component());
    }

    private static List<Run> runs(Drawing<?> drawing, int index) {
        return drawing.commands().stream().filter(Line.class::isInstance)
                .map(Line.class::cast).toList().get(index).runs();
    }

    @Test void zeroWidthPrefixesHaveBoundedMeasurementWork() {
        var units = new java.util.concurrent.atomic.AtomicLong();
        var scope = BuildScope.of(Theme.LIGHT, 50, Locale.ROOT, (line, size) -> {
            for (var run : line) units.addAndGet(run.text().length());
            return 0;
        }, t -> ((Text.Literal) t).component());
        var label = Node.text(Text.plain("\u200b".repeat(8192))).overflow(Node.Overflow.ELLIPSIS);
        var drawing = Drawing.record(label, scope, 10);
        assertFalse(drawing.commands().isEmpty());
        assertTrue(units.get() < 8192 * 8, "characters measured: " + units);
    }

    @Test void mixesColorsAndInheritsBoldUnlessExplicitlyDisabled() {
        Text value = Text.literal(Component.text("A", RED).append(Component.text("B", BLUE).decoration(BOLD, false))
                .append(Component.text("C")));
        assertEquals(7, scope(7).width(value, FontSize.BODY, true));
        var label = Node.text(value).size(FontSize.BODY).color(456).bold(true);
        assertEquals(List.of(new Run("A", RED.value(), true), new Run("B", BLUE.value(), false),
                new Run("C", RED.value(), true)), runs(Drawing.record(label, scope(7), 8), 0));
    }

    @Test void gradientRoundsOnlyOncePerLine() {
        var builder = Component.text();
        for (int i = 0; i < 24; i++) { builder.append(Component.text("a", TextColor.color(i))); }
        var text = Text.literal(builder.build());
        assertEquals(36, scope(36).width(text, FontSize.SMALL, false));
        var line = runs(Drawing.record(Node.text(text), scope(36), 8), 0);
        assertEquals(24, line.size());
        for (int i = 0; i < line.size(); i++) { assertEquals(new Run("a", i, false), line.get(i)); }
        assertThrows(UnsupportedOperationException.class, line::clear);
    }

    @Test void wrapsAcrossRunBoundariesAndStylesTheMarkerAndFullHint() {
        var value = Text.literal(Component.text("ab", RED).append(Component.text("cdef", BLUE)));
        var frame = Drawing.record(Node.text(value), scope(6), 16);
        assertEquals(List.of(new Run("ab", RED.value(), false), new Run("cd", BLUE.value(), false)), runs(frame, 0));
        assertEquals(List.of(new Run("ef", BLUE.value(), false)), runs(frame, 1));
        var clipped = Node.text(value).size(FontSize.BODY).bold(false).overflow(Node.Overflow.ELLIPSIS);
        var target = Node.target(Text.plain("Go"), "go", clipped).hint(Text.literal(Component.text("More", GREEN)));
        var shortFrame = Drawing.record(target, scope(6), 8);
        assertEquals(List.of(new Run("ab", RED.value(), false), new Run("c…", BLUE.value(), false)), runs(shortFrame, 0));
        var hint = ((DrawCommand.Hit) shortFrame.commands().getFirst()).hint();
        assertEquals("abcdef\nMore", scope(12).plain(hint));
        var full = Drawing.record(Node.text(hint), scope(12), 16);
        assertEquals(List.of(new Run("ab", RED.value(), false), new Run("cdef", BLUE.value(), false)), runs(full, 0));
        assertEquals(List.of(new Run("More", GREEN.value(), false)), runs(full, 1));
        assertEquals(List.of(new Run("ab…", RED.value(), false)), runs(Drawing.record(clipped, scope(5), 8), 0));
    }

    @Test void singleLinePreservesStyleButRejectsInteractiveFormatting() {
        var text = Text.literal(Component.text("A\r\nB", RED).decorate(BOLD, TextDecoration.ITALIC)
                .clickEvent(ClickEvent.runCommand("/help")).hoverEvent(Component.text("more")).insertion("insert"));
        var scope = scope(12);
        var value = scope.singleLine(text);
        assertEquals("A B", scope.plain(value));
        var component = ((Text.Literal) value).component().compact();
        assertEquals(Component.text("A B", RED).decorate(BOLD), component);
        var frame = Drawing.record(Node.text(text), scope, 16);
        assertTrue(frame.actions().isEmpty());
        assertTrue(frame.commands().stream().allMatch(Line.class::isInstance));
        assertEquals(List.of(new Run("B", RED.value(), true)), runs(frame, 1));
    }

    @Test void splitCrLfBecomesOneSpaceWithTheFirstStyle() {
        var source = Text.literal(Component.text("A\r", RED).append(Component.text("\nB", BLUE)));
        var value = scope(5).singleLine(source);
        assertEquals("A B", scope(5).plain(value));
        assertEquals(List.of(new Run("A ", RED.value(), false), new Run("B", BLUE.value(), false)),
                runs(Drawing.record(Node.text(value), scope(5), 8), 0));
    }

    @Test void translatedTemplatePreservesColors() {
        var locales = new FixedLocaleResolver(Locale.ENGLISH, Optional.empty());
        try (var engine = new TextEngine(locales, Logger.getAnonymousLogger())) {
            var messages = engine.messagesFor("sample");
            engine.publish(new Catalogue.Builder("sample", Locale.ENGLISH)
                    .put(Locale.ENGLISH, "state", "<red>Lost</red><green>Found</green>").build(), this);
            var scope = BuildScope.of(Theme.LIGHT, 20, Locale.ENGLISH, HALF, t -> messages.render(t, Locale.ENGLISH));
            var frame = Drawing.record(Node.text(messages.text("state")), scope, 8);
            assertEquals(List.of(new Run("Lost", RED.value(), false), new Run("Found", GREEN.value(), false)), runs(frame, 0));
        }
    }
}
