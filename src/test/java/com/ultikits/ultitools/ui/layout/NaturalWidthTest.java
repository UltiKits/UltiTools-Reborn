package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class NaturalWidthTest {
    private static final BuildScope SCOPE = BuildScope.of(Theme.LIGHT, 288, Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(run -> run.text().length() * 6).sum(),
            t -> t instanceof Text.Literal literal ? literal.component() : Component.text("Page"));
    private static final Text LAKE = Text.plain("Lake");
    private static final Text OPEN = Text.plain("Open");
    private static final Node<String> YES = Controls.button(Text.plain("Yes"), "yes");
    private static final Node<String> NO = Controls.button(Text.plain("No"), "no");
    private static final Node<String> BUTTON = Controls.button(OPEN, "open");
    private static final SelectCard<String> CARD = SelectCard.of(LAKE, "lake");

    private static Drawing<String> draw(Node<String> node) {
        return Drawing.record(node, SCOPE, 162);
    }

    private static List<Rect> hits(Node<String> node) {
        return draw(node).commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(DrawCommand.Hit.class::cast).map(DrawCommand.Hit::rect).toList();
    }

    @Test void adjacentButtonsUseContentAndPadding() {
        var row = Node.row(4, YES, NO);
        assertEquals(List.of(new Rect(0, 0, 24, 14), new Rect(28, 0, 18, 14)), hits(row));
        assertEquals(List.of("yes", "no"), draw(row).actions());
    }

    @Test void buttonAfterLabelLeavesUnusedSpace() {
        assertEquals(List.of(new Rect(28, 0, 30, 14)), hits(Node.row(4, Node.text(LAKE), BUTTON)));
    }

    @Test void filledLabelPushesTheButtonToTheRight() {
        assertEquals(List.of(new Rect(258, 0, 30, 14)), hits(Node.row(4, Node.fill(Node.text(LAKE)), BUTTON)));
    }

    @Test void cardSidesReserveTheirOwnBounds() {
        assertEquals(List.of(new Rect(0, 0, 288, 22), new Rect(254, 4, 30, 14)), hits(CARD.trailing(BUTTON)));
        assertEquals(List.of(new Rect(0, 0, 288, 22), new Rect(4, 4, 30, 14)), hits(CARD.leading(BUTTON)));
        assertEquals(List.of("lake", "open"), draw(CARD.trailing(BUTTON)).actions());
    }

    @Test void cardsShrinkIncludingTheirSideActions() {
        assertEquals(List.of(new Rect(0, 0, 32, 16), new Rect(36, 0, 32, 16)), hits(Node.row(4, CARD, CARD)));
        assertEquals(List.of(new Rect(0, 0, 66, 22), new Rect(32, 4, 30, 14), new Rect(70, 4, 24, 14)),
                hits(Node.row(4, CARD.trailing(BUTTON), YES)));
    }

    @Test void gridColumnAndWeightsStillAssignWidths() {
        assertEquals(List.of(new Rect(0, 0, 142, 14), new Rect(146, 0, 142, 14)), hits(Node.grid(2, 4, YES, NO)));
        assertEquals(List.of(new Rect(0, 0, 288, 14), new Rect(0, 18, 288, 14)), hits(Node.column(4, YES, NO)));
        assertEquals(List.of(new Rect(0, 0, 190, 14), new Rect(194, 0, 94, 14)),
                hits(Node.row(4, Node.fill(YES).weight(2), Node.fill(NO))));
    }

    @Test void authoredWidthsWinEvenWhenTheyEqualTheLimit() {
        var automatic = Controls.button(OPEN, "open").style(ButtonPart.BODY, (b, state) -> b.width(0));
        var fixed = Controls.button(OPEN, "open").style(ButtonPart.BODY, (b, state) -> b.width(80));
        assertEquals(List.of(new Rect(0, 0, 30, 14), new Rect(34, 0, 80, 14)), hits(Node.row(4, automatic, fixed)));
        assertEquals(30, hits(Node.column(0, automatic)).getFirst().width());
        var wide = Controls.button(OPEN, "open").style(ButtonPart.BODY, (b, state) -> b.width(288));
        assertThrows(IllegalArgumentException.class, () -> draw(Node.row(4, wide, YES)));
    }

    @Test void customComponentCanUseTheSameDefaultAsBuiltIns() {
        UiComponent<String> custom = scope -> {
            assertEquals(288, scope.width());
            return Node.box(Style.builder().width(scope.defaultWidth()).padding(3).build(), Node.text(OPEN));
        };
        var target = Node.target(OPEN, "more", custom);
        assertEquals(30, hits(Node.row(4, target, YES)).getFirst().width());
        assertEquals(288, hits(Node.column(4, target, YES)).getFirst().width());
    }

    @Test void customStretchWrapperUsesTheSameSizingRule() {
        UiComponent<String> custom = scope -> Node.align(Node.Alignment.STRETCH, Node.Alignment.START,
                Node.box(Style.builder().padding(3).fill(7).build(), Node.text(OPEN)));
        var target = Node.target(OPEN, "more", custom);
        assertEquals(30, hits(Node.row(4, target, YES)).getFirst().width());
        assertEquals(288, hits(Node.column(4, target, YES)).getFirst().width());
    }

    @Test void dropdownKeepsItsAnchorWhenOpenedBesideAButton() {
        for (boolean open : List.of(false, true)) {
            var menu = PopupMenu.builder(LAKE, List.of(CARD)).openAction("open").open(open).dismiss(OPEN, "close").build();
            var boxes = draw(Node.row(4, YES, menu)).commands().stream().filter(DrawCommand.Box.class::isInstance)
                    .map(DrawCommand.Box.class::cast).map(DrawCommand.Box::rect).toList();
            assertEquals(new Rect(28, 0, 41, 16), boxes.get(1));
            if (open) assertEquals(new Rect(28, 16, 112, 20), boxes.get(2));
        }
    }

    @Test void compoundControlsLeaveRoomForAnAction() {
        var options = List.of(LAKE, OPEN);
        var controls = List.of(Controls.toggle(LAKE, true, x -> "toggle"), Controls.checkbox(LAKE, true, x -> "check"),
                Controls.tabs(options, 0, i -> "tab"), Controls.radio(options, 1, i -> "radio"),
                Controls.pages(2, 3, i -> "page"), Controls.stepper(LAKE, 1, 0, 2, i -> "step"),
                Controls.quantityBar(LAKE, 1, 0, 2, i -> "quantity"));
        for (var control : controls) {
            var row = Node.row(4, control, YES);
            var last = hits(row).getLast();
            assertEquals(24, last.width());
            assertTrue(last.x() > 4 && last.x() + last.width() < 288);
            assertEquals("yes", draw(row).actions().getLast());
        }
    }

    @Test void nestedColumnKeepsTheRowLimit() {
        var row = Node.row(4, Node.column(2, YES, NO), BUTTON);
        assertEquals(List.of(24, 18, 30), hits(row).stream().map(Rect::width).toList());
        assertEquals(28, hits(row).getLast().x());
    }

    @Test void automaticBoxPassesTheContentRuleThroughPadding() {
        var box = Node.box(Style.builder().padding(3).build(), YES);
        assertEquals(new Rect(3, 3, 24, 14), hits(Node.row(4, box, NO)).getFirst());
    }

    @Test void fixedBoxRestoresTheInnerWidth() {
        var box = Node.box(Style.builder().width(100).padding(3).build(), YES);
        assertEquals(new Rect(3, 3, 94, 14), hits(Node.row(4, box, NO)).getFirst());
    }

    @Test void gridCellsResetTheRuleInsideARow() {
        var row = Node.row(0, Node.grid(2, 4, YES, NO));
        assertEquals(List.of(142, 142), hits(row).stream().map(Rect::width).toList());
    }

    @Test void treeFitsBesideAnAction() {
        var tree = TreeList.of(List.of(TreeList.Entry.of("x", LAKE, "lake")), 2);
        assertEquals(List.of("lake", "yes"), draw(Node.row(4, tree, YES)).actions());
    }

    @Test void chartLegendsDoNotReserveTheEntireRow() {
        var series = List.of(Chart.Entry.of(LAKE, 1, 255), Chart.Entry.of(OPEN, 2, 128));
        assertEquals(List.of("yes"), draw(Node.row(4, Chart.pie(series), YES)).actions());
        assertEquals(List.of("yes"), draw(Node.row(4, Chart.ring(series), YES)).actions());
    }

    @Test void calendarUsesSevenMinimumColumns() {
        var calendar = DatePicker.builder(java.time.LocalDate.of(2024, 2, 29), Object::toString, Object::toString).build();
        assertEquals(116, hits(Node.row(4, calendar, YES)).getLast().x());
    }

    @Test void stepLabelsDetermineEqualTracks() {
        assertEquals(52, hits(Node.row(4, StepBar.of(List.of(LAKE, OPEN), 1), YES)).getLast().x());
    }

    @Test void progressReservesRoomForAFullPercentage() {
        assertEquals(28, hits(Node.row(4, ProgressBar.of(.5), YES)).getLast().x());
    }

    @Test void barsUseTheWidestLabelAndValuePair() {
        var bars = BarChart.<String>of(List.of(BarChart.Bar.of(LAKE, 3), BarChart.Bar.of(OPEN, 21)));
        assertEquals(44, hits(Node.row(4, bars, YES)).getLast().x());
    }

    @Test void singleActionOverloadPreservesTheKeyAndHint() {
        var button = Controls.button(OPEN, "open").key("single").hint(LAKE);
        var content = Node.<String>text(OPEN);
        var single = draw(button.target(OPEN, "open", content));
        assertEquals(draw(button.target(OPEN, "open", content, "", null)), single);
        var hit = assertInstanceOf(DrawCommand.Hit.class, single.commands().getFirst());
        assertEquals("single", hit.key());
        assertEquals(LAKE, hit.hint());
    }

    private static List<Node<String>> emptyComponents() {
        return List.of(BarChart.of(List.of()), StepBar.of(List.of(), 0), ProgressBar.of(Double.NaN),
                Controls.tabs(List.of(), -1, Integer::toString), Controls.radio(List.of(), -1, Integer::toString),
                PopupMenu.<String>builder(OPEN, List.of()).dismiss(OPEN, "leave").build());
    }

    private static Node<String> seriesList() {
        return Chart.line(java.util.Collections.nCopies(31, Chart.Entry.of(Text.plain("A"), 1, 255)));
    }

    private static Node<String> wrappedTabs() {
        return Controls.tabs(java.util.Collections.nCopies(13, Text.plain("A")), -1, Integer::toString);
    }

    private static Node<String> compactQuantity() {
        return Controls.quantityBar(LAKE, 1, 0, 100, Integer::toString);
    }

    private static Node<String> bounds(Node<String> node) {
        return Node.target(LAKE, "bounds", node);
    }

    @Test void emptyPartsUseContentWidthBesideAnAction() {
        for (var empty : emptyComponents()) {
            assertEquals(10, hits(Node.row(4, empty, YES)).getFirst().x());
        }
    }

    @Test void emptyPartsTakeTheColumnWidth() {
        for (var empty : emptyComponents()) {
            assertEquals(288, hits(Node.column(0, bounds(empty))).getFirst().width());
        }
    }

    @Test void longSeriesLeavesSpaceForASibling() {
        var row = Node.row(4, seriesList(), YES);
        assertEquals(42, hits(row).getLast().x());
        assertEquals(32, draw(row).commands().stream().filter(DrawCommand.Line.class::isInstance).count());
    }

    @Test void longSeriesUsesTheEntireColumn() {
        var column = Node.column(0, bounds(seriesList()));
        assertEquals(288, hits(column).getFirst().width());
        assertEquals(31, draw(column).commands().stream().filter(DrawCommand.Line.class::isInstance).count());
    }

    @Test void wrappingTabsLeaveSpaceForASibling() {
        var row = Node.row(4, wrappedTabs(), YES);
        var targets = hits(row);
        assertEquals(192, targets.getLast().x());
        assertTrue(targets.get(12).y() > targets.getFirst().y());
        assertEquals("yes", draw(row).actions().get(13));
    }

    @Test void wrappingTabsUseTheEntireColumn() {
        var column = Node.column(0, bounds(wrappedTabs()));
        assertEquals(288, hits(column).getFirst().width());
        assertEquals("12", draw(column).actions().get(13));
    }

    @Test void compactQuantityLeavesSpaceForASibling() {
        var row = Node.row(4, compactQuantity(), YES);
        assertEquals(42, hits(row).getLast().x());
        assertEquals(List.of("0", "2", "yes"), draw(row).actions());
    }

    @Test void compactQuantityUsesTheEntireColumn() {
        var column = Node.column(0, bounds(compactQuantity()));
        assertEquals(288, hits(column).getFirst().width());
        assertEquals(List.of("bounds", "0", "2"), draw(column).actions());
    }
}
