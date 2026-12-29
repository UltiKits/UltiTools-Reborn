package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TogglePartsTest {
    private static final Text NAME = Text.plain("数量 Count");
    private static final BuildScope SCOPE = new BuildScope(Theme.LIGHT, Layout.CONTENT_WIDTH, Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(run -> run.text().length() * 6).sum(),
            text -> text instanceof Text.Translated t ? Component.text(t.key().path().substring(3))
                    : ((Text.Literal) text).component());

    @Test
    void defaults() {
        for (boolean on : List.of(false, true)) {
            for (boolean enabled : List.of(false, true)) {
                var toggle = Controls.<Boolean>toggle(NAME, on, enabled ? b -> b : null);
                var drawing = Drawing.record(toggle, SCOPE, 40);
                var plain = Drawing.record(toggle.buildPlain(SCOPE), SCOPE, 40);
                assertEquals(enabled ? List.of(!on) : List.of(), drawing.actions());
                assertEquals(drawing.actions(), plain.actions());
                int offset = enabled ? 1 : 0;
                assertEquals(3 + offset, drawing.commands().size());
                assertEquals(1 + offset, plain.commands().size());
                Theme theme = SCOPE.theme();
                assertEquals(new DrawCommand.Box(new Rect(0, 0, 20, 10),
                        Style.builder().radius(5).fill(enabled && on ? theme.accent() : theme.muted()).build()),
                        drawing.commands().get(offset));
                assertEquals(new DrawCommand.Box(new Rect(on ? 11 : 1, 1, 8, 8),
                        Style.builder().radius(4).fill(theme.surface()).build()), drawing.commands().get(offset + 1));
                assertEquals(new DrawCommand.Line(List.of(new DrawCommand.Run("数量 Count",
                        enabled ? theme.text() : theme.muted(), false)), 24, 1, FontSize.BODY),
                        drawing.commands().getLast());
            }
        }
    }

    @Test
    void themeThenLocalAndOriginalUnchanged() {
        var theme = Theme.LIGHT.toBuilder().style(TogglePart.TRACK,
                (s, st) -> s.radius(0).fill(st.on() ? 1 : 2)).build().toBuilder().build();
        var scope = new BuildScope(theme, SCOPE.width(), SCOPE.locale(), SCOPE.measure(), SCOPE.resolve());
        var base = Controls.toggle(NAME, true, b -> b);
        var custom = base.style(TogglePart.TRACK, (s, st) -> s.fill(st.enabled() ? 3 : 4))
                .style(TogglePart.THUMB, (s, st) -> s.radius(0))
                .style(TogglePart.LABEL, (s, st) -> s.fill(5));
        var boxes = Drawing.record(custom, scope, 40).commands().stream()
                .filter(DrawCommand.Box.class::isInstance).map(DrawCommand.Box.class::cast).toList();
        assertEquals(List.of(3, theme.surface(), 5), boxes.stream().map(DrawCommand.Box::fill).toList());
        assertEquals(0, boxes.get(0).topLeftRadius());
        assertEquals(0, boxes.get(1).topLeftRadius());
        assertEquals(1, ((DrawCommand.Box) Drawing.record(base, scope, 40).commands().get(1)).fill());
    }

    @Test
    void replacementAndBounds() {
        var base = Controls.toggle(NAME, false, b -> b);
        for (var part : TogglePart.values()) {
            var custom = base.render(part, st -> new Node.Space<>(2, 2));
            var drawing = Drawing.record(custom, SCOPE, 40);
            assertEquals(List.of(true), drawing.actions());
            assertEquals(3, drawing.commands().size());
            assertEquals(base.buildPlain(SCOPE), custom.buildPlain(SCOPE));
            var bad = base.render(part, st -> new Node.Space<>(switch (part) {
                case TRACK -> 21;
                case THUMB -> 9;
                case LABEL -> SCOPE.width();
            }, 2));
            var ex = assertThrows(IllegalArgumentException.class, () -> Drawing.record(bad, SCOPE, 40));
            assertTrue(ex.getMessage().contains("toggle." + part), ex::getMessage);
        }
    }

    @Test
    void innerTargetWinsOnlyWhenEnabled() {
        for (boolean enabled : List.of(false, true)) {
            var custom = Controls.<String>toggle(NAME, true, enabled ? b -> "outer" : null)
                    .render(TogglePart.THUMB, st -> new Node.Target<>(NAME, "inner", null, null,
                            new Node.Space<>(8, 8)));
            var drawing = Drawing.record(custom, SCOPE, 40);
            if (!enabled) {
                assertTrue(drawing.actions().isEmpty());
                continue;
            }
            assertEquals(List.of("outer", "inner"), drawing.actions());
            var hits = LayoutHits.of(drawing, 2, null);
            assertEquals(2, hits.regions().size());
            hits.regions().forEach((hit, regions) -> assertEquals(hit.actionId() == 1, regions.stream()
                    .anyMatch(r -> r.x() <= 12 && r.x() + r.width() > 12 && r.y() <= 3 && r.y() + r.height() > 3)));
        }
    }
}
