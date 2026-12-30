package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import com.ultikits.ultitools.ui.dialog.layout.LayoutRenderer;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.IntStream;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SelectionMarksTest {
    private static final Text TITLE = Text.plain("Files");
    private static final TreeList.Entry<Integer> ROOT = TreeList.Entry.of("a", TITLE, 1,
            List.of(TreeList.Entry.of("b", TITLE, 2)));

    private static List<DrawCommand.Box> boxes(Node<Integer> view) {
        return Drawing.record(view, scope(Theme.LIGHT, LayoutFonts.INSTANCE), 80).commands().stream()
                .filter(DrawCommand.Box.class::isInstance).map(DrawCommand.Box.class::cast).toList();
    }

    private static Accordion<Integer> fold() {
        return Accordion.of(List.of(Accordion.Section.of(GroupItem.of("a", TITLE, 1), Node.<Integer>text(TITLE))));
    }

    @Test void treeInheritsCustomRowInk() {
        var tree = TreeList.of(List.of(ROOT), 1).selected("a")
                .style(TreeListPart.ROW, (b,s) -> b.fill(Theme.LIGHT.accent()).textColor(42));
        for (var p : List.of(TreeListPart.SELECTION, TreeListPart.EXPANDER))
            assertEquals(42, boxes(tree.layout(c -> c.get(p))).getFirst().fill());
    }

    @Test void accordionInheritsCustomHeaderInk() {
        var header = fold().style(AccordionPart.HEADER, (b,s) -> b.fill(Theme.LIGHT.accent()).textColor(42));
        assertEquals(42, boxes(header.layout(c -> c.get(AccordionPart.MARKER))).getFirst().fill());
    }

    @Test void radioInheritsCustomBodyInk() {
        var radio = Controls.radio(List.of(TITLE), 0, i -> 1)
                .style(RadioPart.BODY, (b,s) -> b.fill(Theme.LIGHT.accent()).textColor(42));
        var mark = boxes(radio.layout(c -> c.get(RadioPart.MARK)));
        assertEquals(42, mark.getFirst().border());
        assertEquals(42, mark.getLast().fill());
    }

    @Test void outlineAndInkAreIndependentAndDotAlignsInsidePadding() {
        var radio = Controls.radio(List.of(TITLE), 0, i -> 1).layout(c -> c.get(RadioPart.MARK));
        for (var align : List.of(Node.Alignment.CENTER, Node.Alignment.END)) {
            var mark = boxes(radio.style(RadioPart.MARK, (b,s) -> b.width(14).height(14).padding(1)
                    .textAlign(align).border(Theme.LIGHT.accent()).textColor(42)));
            assertEquals(Theme.LIGHT.accent(), mark.getFirst().border());
            assertEquals(42, mark.getLast().fill());
            assertEquals(new Rect(align == Node.Alignment.CENTER ? 5 : 7, 5, 4, 4), mark.getLast().rect());
        }
    }

    @Test void clearingCheckTintRestoresSurface() {
        var check = Controls.checkbox(TITLE, true, b -> 1).style(CheckboxPart.MARK, (b,s) -> b.textColor(null));
        assertEquals(Theme.LIGHT.surface(), boxes(check).getLast().fill());
    }

    @Test void paddedArrowAndThemeTextReplacementFit() {
        var padded = fold().style(AccordionPart.MARKER, (b,s) -> b.padding(1));
        var theme = Theme.LIGHT.toBuilder().style(CheckboxPart.MARK, (b,s) -> b.bold(true))
                .render(CheckboxPart.MARK, c -> Node.text(TITLE)).build();
        assertAll(() -> assertFalse(boxes(padded).isEmpty()), () -> assertTrue(Drawing.record(
                Controls.checkbox(TITLE, true, b -> 1).layout(c -> c.get(CheckboxPart.MARK)),
                scope(theme, LayoutFonts.INSTANCE), 16).commands().stream().anyMatch(DrawCommand.Line.class::isInstance)));
    }

    private static BuildScope scope(Theme theme, TextMeasure measure) {
        return BuildScope.of(theme, 288, Locale.ENGLISH, measure, t -> ((Text.Literal)t).component());
    }

    @Test void marksDoNotLeakIntoLabels() {
        for (var theme : List.of(Theme.LIGHT, Theme.DARK)) {
            for (var measure : measures()) {
                var s = scope(theme, measure);
                var tree = TreeList.of(List.of(ROOT, TreeList.Entry.of("c", TITLE, 3)), 3);
                var page = Node.column(0, Controls.checkbox(TITLE, true, b -> 4),
                        Controls.radio(List.of(TITLE, TITLE), 1, i -> i), tree, tree.expanded(Set.of("a")).selected("a"));
                var d = Drawing.record(page, s, 162);
                var lines = d.commands().stream().filter(DrawCommand.Line.class::isInstance)
                        .map(DrawCommand.Line.class::cast).toList();
                assertEquals(8, lines.size());
                assertTrue(lines.stream().allMatch(l -> l.runs().getFirst().text().equals("Files")));
                assertEquals(14, lines.get(3).x());
                assertEquals(lines.get(3).x(), lines.get(4).x());
                assertEquals(lines.get(3).x(), lines.get(5).x());
                assertEquals(List.of(4,0,1,3,1,2,3), d.actions());
                assertTrue(d.commands().stream().anyMatch(DrawCommand.Box.class::isInstance));
            }
        }
    }

    private static List<TextMeasure> measures() {
        return List.of(LayoutFonts.INSTANCE, LayoutFonts.CURVES);
    }

    @Test void graphicSlotsCanMoveIndependentlyOfLabels() {
        var s = scope(Theme.LIGHT, LayoutFonts.INSTANCE);
        var tree = TreeList.of(List.of(ROOT), 1).selected("a");
        var checkbox = Controls.checkbox(TITLE, true, b -> 1);
        var radio = Controls.radio(List.of(TITLE), -1, i -> 1);
        var marks = List.of(checkbox.layout(c -> c.get(CheckboxPart.MARK)),
                radio.layout(c -> c.get(RadioPart.MARK)), tree.layout(c -> c.get(TreeListPart.SELECTION)),
                tree.layout(c -> c.get(TreeListPart.EXPANDER)));
        for (var mark : marks) {
            var drawing = Drawing.record(mark, s, 14);
            assertEquals(List.of(1), drawing.actions());
            assertTrue(drawing.commands().stream().anyMatch(DrawCommand.Box.class::isInstance));
            assertFalse(drawing.commands().stream().anyMatch(DrawCommand.Line.class::isInstance));
        }
        for (var part : List.of(TreeListPart.SELECTION, TreeListPart.EXPANDER)) {
            var bad = tree.style(part, (b, state) -> b.bold(true));
            var error = assertThrows(IllegalArgumentException.class, () -> Drawing.record(bad, s, 14));
            assertTrue(error.getMessage().contains(part.name()));
        }
    }

    @Test void disclosureDirectionAndAccessibleNamesFollowState() {
        var s = scope(Theme.DARK, LayoutFonts.INSTANCE);
        var tree = TreeList.of(List.of(ROOT), 1).selected("a");
        for (boolean open : List.of(true, false)) {
            var view = tree.expanded(open ? Set.of("a") : Set.of());
            var drawing = Drawing.record(view, s, 14);
            var hit = assertInstanceOf(DrawCommand.Hit.class, drawing.commands().getFirst());
            assertEquals(open ? "* - Files" : "* + Files", s.plain(hit.name()));
            var plain = Drawing.record(view.buildPlain(s), s, 14);
            var target = assertInstanceOf(DrawCommand.Hit.class, plain.commands().getFirst());
            assertEquals("[0] " + s.plain(hit.name()), s.plain(target.name()));
            var bars = drawing.commands().stream().filter(DrawCommand.Box.class::isInstance)
                    .map(c -> ((DrawCommand.Box)c).rect()).toList();
            assertEquals(new Rect(0, 3, 2, 8), bars.getFirst());
            var pixels = new java.util.HashSet<String>();
            for (var rect : bars.subList(1, bars.size())) {
                for (int x = rect.x(); x < rect.x() + rect.width(); x++) {
                    for (int y = rect.y(); y < rect.y() + rect.height(); y++) pixels.add((x-4) + "," + (y-3));
                }
            }
            assertEquals(7, pixels.size());
            for (int i=0; i<7; i++) {
                int tip = 5 - Math.abs(i-3);
                assertTrue(pixels.contains(open ? i + "," + tip : tip + "," + i));
            }
        }
    }

    @Test void disabledSelectionUsesMutedOutlinesWithoutExtraBlocks() {
        var s = scope(Theme.DARK, LayoutFonts.INSTANCE);
        var radio = Controls.<Integer>radio(List.of(TITLE), 0, null);
        var drawing = Drawing.record(radio, s, 14);
        var boxes = drawing.commands().stream().filter(DrawCommand.Box.class::isInstance)
                .map(DrawCommand.Box.class::cast).toList();
        assertEquals(3, boxes.size());
        assertEquals(s.theme().muted(), boxes.getFirst().border());
        assertEquals(s.theme().muted(), boxes.get(1).border());
        assertEquals(s.theme().muted(), boxes.getLast().fill());
        assertTrue(drawing.actions().isEmpty());
    }

    @Test void everyRoundedMarkAndStrokeEmitsCurveGlyphs() {
        var tree = TreeList.of(List.of(ROOT), 1).layout(c -> c.get(TreeListPart.EXPANDER));
        var checkbox = Controls.checkbox(TITLE, true, b -> 1).layout(c -> c.get(CheckboxPart.MARK));
        var ring = Controls.radio(List.of(TITLE), -1, i -> 1).layout(c -> c.get(RadioPart.MARK));
        var dot = Controls.radio(List.of(TITLE), 0, i -> 1).layout(c -> c.get(RadioPart.MARK))
                .style(RadioPart.MARK, (b, state) -> b.border(null));
        var outline = Controls.checkbox(TITLE, false, b -> 1).layout(c -> c.get(CheckboxPart.MARK));
        var check = checkbox.style(CheckboxPart.MARK, (b, state) -> b.radius(0));
        for (var mark : List.<Node<Integer>>of(tree, tree.expanded(Set.of("a")), outline, check, ring, dot)) {
            var pixel = scope(Theme.LIGHT, LayoutFonts.INSTANCE);
            var smooth = scope(Theme.LIGHT, LayoutFonts.CURVES);
            assertFalse(compile(mark, pixel).contains("/edges"));
            assertTrue(compile(mark, smooth).contains("/edges"));
        }
    }

    @Test void accordionUsesTheSameChevronsWithoutMovingTheTrigger() {
        var s = scope(Theme.DARK, LayoutFonts.INSTANCE);
        var smooth = scope(Theme.DARK, LayoutFonts.CURVES);
        var section = Accordion.Section.of(GroupItem.of("a", TITLE, 1), Node.<Integer>text(TITLE));
        var accordion = Accordion.of(List.of(section));
        for (boolean open : List.of(false, true)) {
            var view = accordion.expanded(open ? Set.of("a") : Set.of());
            var drawing = Drawing.record(view, s, 80);
            var hit = assertInstanceOf(DrawCommand.Hit.class, drawing.commands().getFirst());
            assertEquals(new Rect(0, 0, 288, 16), hit.rect());
            var line = drawing.commands().stream().filter(DrawCommand.Line.class::isInstance)
                    .map(DrawCommand.Line.class::cast).findFirst().orElseThrow();
            assertEquals(16, line.x());
            var marker = view.layout(c -> c.get(AccordionPart.MARKER));
            assertEquals(Drawing.record(SelectionMarks.<Integer>chevron(open, s.theme().accent()), s, 8).commands(),
                    Drawing.record(marker, s, 8).commands());
            assertTrue(compile(marker, smooth).contains("/edges"));
            assertFalse(compile(marker, s).contains("/edges"));
        }
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(
                accordion.style(AccordionPart.MARKER, (b, state) -> b.bold(true)), s, 80));
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(
                accordion.style(AccordionPart.MARKER, (b, state) -> b.fontSize(FontSize.SMALL)), s, 80));
    }

    @Test void disabledAccordionMarkerUsesMutedInkUnlessStyled() {
        var s = scope(Theme.LIGHT, LayoutFonts.INSTANCE);
        var item = GroupItem.<Integer>of("off", TITLE, null);
        var view = Accordion.of(List.of(Accordion.Section.of(item, Node.<Integer>text(TITLE))))
                .layout(c -> c.get(AccordionPart.MARKER));
        var edited = view.style(AccordionPart.MARKER, (b, state) -> b.textColor(42));
        assertEquals(Drawing.record(SelectionMarks.<Integer>chevron(false, s.theme().muted()), s, 8).commands(),
                Drawing.record(view, s, 8).commands());
        assertEquals(Drawing.record(SelectionMarks.<Integer>chevron(false, 42), s, 8).commands(),
                Drawing.record(edited, s, 8).commands());
    }

    @Test void largeListsFitPackedPages() {
        var roots = IntStream.range(0,50).mapToObj(i -> TreeList.Entry.of("f"+i, Text.plain("Folder "+i), i,
                List.of(TreeList.Entry.of("child"+i, TITLE, i)))).toList();
        var tree = TreeList.of(roots,11).selected("f0");
        var radio = Controls.radio(roots.stream().limit(10).map(TreeList.Entry::label).toList(), 1, i -> i);
        for (var measure : measures()) {
            var s = scope(Theme.LIGHT, measure);
            for (int i=1; i<=tree.pageCount(); i++) { assertTrue(bytes(compile(tree.page(i), s)) <= 256 * 1024); }
            assertTrue(bytes(compile(radio, s)) <= 256 * 1024);
        }
    }

    private static String compile(Node<Integer> node, BuildScope s) {
        var layout = Layout.<Integer>builder(TITLE).noTitle().appearance(Layout.Appearance.FULL).root(node).build();
        var drawing = Drawing.layout(layout, s.locale(), s.measure(), s.resolve());
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE);
        var page = renderer.compile(layout,drawing,LayoutHits.of(drawing,18,null),s,
                net.kyori.adventure.text.Component.text("Leave"), msg -> fail(msg));
        return GsonComponentSerializer.gson().serialize(page.body());
    }

    private static int bytes(String json) {
        return json.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }
}
