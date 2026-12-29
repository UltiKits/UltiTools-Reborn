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
    private static final BuildScope SCOPE = BuildScope.of(Theme.LIGHT, Layout.contentWidth(), Locale.ENGLISH,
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
        var scope = BuildScope.of(theme, SCOPE.width(), SCOPE.locale(), SCOPE.measure(), SCOPE.resolve());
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
            var custom = base.render(part, st -> Node.space(2, 2));
            var drawing = Drawing.record(custom, SCOPE, 40);
            assertEquals(List.of(true), drawing.actions());
            assertEquals(3, drawing.commands().size());
            assertEquals(base.buildPlain(SCOPE), custom.buildPlain(SCOPE));
            var bad = base.render(part, st -> Node.space(switch (part) {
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
                    .render(TogglePart.THUMB, st -> Node.target(NAME, "inner", Node.space(8, 8)));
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
    @Test
    void sizesPlacementAndText() {
        var toggle = Controls.toggle(NAME, true, b -> b)
                .style(TogglePart.TRACK, (s, st) -> s.width(36).height(16))
                .style(TogglePart.THUMB, (s, st) -> s.width(10).height(10).margin(3))
                .style(TogglePart.LABEL, (s, st) -> s.textColor(42).fontSize(FontSize.TITLE).bold(true))
                .render(TogglePart.THUMB, ctx -> {
                    assertTrue(ctx.state().on());
                    assertEquals(10, ctx.scope().width());
                    return ctx.content();
                });
        var d = Drawing.record(toggle, SCOPE, 40);
        assertEquals(16, d.height());
        assertEquals(new Rect(23, 3, 10, 10), ((DrawCommand.Box) d.commands().get(2)).rect());
        var line = (DrawCommand.Line) d.commands().getLast();
        assertEquals(40, line.x());
        assertEquals(FontSize.TITLE, line.size());
        assertEquals(new DrawCommand.Run("数量 Count", 42, true), line.runs().getFirst());
        var left = toggle.layout(p -> Node.row(1, p.get(TogglePart.LABEL), p.get(TogglePart.TRACK)));
        var moved = Drawing.record(left, SCOPE, 40);
        assertEquals(0, ((DrawCommand.Line) moved.commands().get(1)).x());
        assertEquals(List.of(false), moved.actions());
        assertEquals(toggle.buildPlain(SCOPE), left.buildPlain(SCOPE));
        assertEquals(3, moved.commands().size());
    }

    @Test
    void inheritedTextUsesClosestSpecifiedProperty() {
        var inner = Style.builder().textColor(12).bold(false).build();
        var outer = Style.builder().textColor(11).bold(true).fontSize(FontSize.SMALL).build();
        var body = Node.box(outer, Node.column(1, Node.box(inner, Node.text(NAME)), Node.text(NAME),
                Node.<String>text(NAME).size(FontSize.TITLE).color(13).bold(false)));
        var lines = Drawing.record(body, SCOPE, 40).commands().stream()
                .filter(DrawCommand.Line.class::isInstance).map(DrawCommand.Line.class::cast).toList();
        assertEquals(List.of(FontSize.SMALL, FontSize.SMALL, FontSize.TITLE),
                lines.stream().map(DrawCommand.Line::size).toList());
        assertEquals(List.of(new DrawCommand.Run("数量 Count", 12, false), new DrawCommand.Run("数量 Count", 11, true),
                new DrawCommand.Run("数量 Count", 13, false)), lines.stream().flatMap(l -> l.runs().stream()).toList());
    }

    @Test void themeDrawsCheckedMarkUnlessInstanceOverridesIt() {
        var theme = Theme.LIGHT.toBuilder().render(CheckboxPart.MARK,c -> c.state().selected()
                ? Node.box(Style.builder().fill(0x123456).build(),Node.space(8,8)) : c.content()).build();
        var scope = BuildScope.of(theme,288,Locale.ENGLISH,SCOPE.measure(),SCOPE.resolve());
        for (boolean enabled : List.of(false,true)) {
            var toggle = Controls.<Boolean>checkbox(NAME,true,enabled ? b -> b : null);
            var drawing = Drawing.record(Node.column(1,toggle,toggle),scope,40);
            assertEquals(2,drawing.commands().stream().filter(c -> c instanceof DrawCommand.Box b
                    && Integer.valueOf(0x123456).equals(b.fill())).count());
            assertEquals(enabled ? 2 : 0,drawing.actions().size());
            assertEquals(toggle.buildPlain(SCOPE),toggle.buildPlain(scope));
            var local = toggle.render(CheckboxPart.MARK,c -> Node.space(8,8));
            assertTrue(Drawing.record(local,scope,40).commands().stream().noneMatch(c ->
                    c instanceof DrawCommand.Box b && Integer.valueOf(0x123456).equals(b.fill())));
        }
    }
}
