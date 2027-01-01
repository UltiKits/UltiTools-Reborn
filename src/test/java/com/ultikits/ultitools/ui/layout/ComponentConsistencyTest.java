package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
import com.ultikits.ultitools.ui.dialog.layout.LayoutHits;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ComponentConsistencyTest {
    private static final Text X = Text.plain("Example");
    private static final BuildScope S = DataPartsTest.S;

    private static Drawing<String> draw(Node<String> node) { return Drawing.record(node, S, 180); }

    @Test void configurationSurvivesCopies() {
        var card = SelectCard.of(X,"a").style(SelectCardPart.CARD,(b,x) -> b.fill(42)).detail(X);
        for (var view : List.of(SelectCard.list(List.of(card)), PopupMenu.builder(X,List.of(card))
                .openAction("open").open(true).dismiss(X,"close").build())) {
            assertTrue(draw(view).commands().stream().anyMatch(c -> c instanceof DrawCommand.Box b && b.fill() != null && b.fill() == 42));
        }
        draw(Chart.<String>line(List.of(Chart.Entry.of(X,1,2))).style(ChartPart.PLOT,(b,x) -> b).lineWidth(3));
        draw(Table.<String>of(List.of(Table.Column.weighted(X,1)),List.of(),X)
                .style(TablePart.HEADER,(b,x) -> b.bold(false)).items(TablePart.CELL,(s,n) -> Node.column(1,n)));
    }

    @Test void absentPartsAndPlainActions() {
        var card = SelectCard.of(X,"a");
        assertThrows(IllegalArgumentException.class, () -> draw(card.style(SelectCardPart.DETAIL,(b,x) -> b.fill(1))));
        for (var entries : List.of(List.<Chart.Entry>of(), List.of(Chart.Entry.of(X,1,2)))) {
            draw(Chart.<String>line(entries).render(ChartPart.LEGEND,c -> c.content()));
        }
        var nested = card.render(SelectCardPart.LEADING,c -> Controls.button(X,"b").style(ButtonPart.BODY,(b,x) -> b.width(0)))
                .plain(s -> Controls.button(X,"b"));
        assertTrue(draw(nested).actions().contains("b"));
        assertEquals(List.of("b"), draw(nested.buildPlain(S)).actions());
    }

    @Test void sharedStateAndDisabledDatePicker() {
        for (PartState state : List.of(ItemState.builder(X).build(),ControlState.builder(X).build(),ToggleState.builder(X).build())) {
            assertEquals(-1,state.index());
            assertTrue(state.enabled());
            assertFalse(state.selected());
            assertFalse(state.clickable());
        }
        var calendar = DatePicker.<String>builder(LocalDate.of(2024,2,1),null,null).build();
        assertTrue(draw(calendar).actions().isEmpty());
        assertTrue(Drawing.record(calendar.buildPlain(S),S,162).actions().isEmpty());
    }

    @Test void controlsExposeKeysAndHints() {
        for (var view : List.of(Controls.pages(2,3,Integer::toString),Controls.stepper(X,2,1,3,Integer::toString),
                Controls.quantityBar(X,2,1,3,Integer::toString),Controls.button(X,"b",Tone.DANGER).key("b"))) {
            var hits = draw(view.hint(X)).commands().stream().filter(DrawCommand.Hit.class::isInstance)
                    .map(DrawCommand.Hit.class::cast).toList();
            assertFalse(hits.isEmpty());
            assertTrue(hits.stream().allMatch(h -> h.key() != null && h.hint() != null));
            assertEquals(hits.size(),hits.stream().map(DrawCommand.Hit::key).distinct().count());
        }
    }

    @Test void inheritedTextAndLabelPrecedence() {
        for (var view : List.<Node<String>>of(
                Controls.button(X,"b").style(ButtonPart.BODY,(b,x) -> b.textColor(42)),
                Controls.tabs(List.of(X),0,i -> "tab").style(TabPart.BODY,(b,x) -> b.textColor(42)),
                Controls.radio(List.of(X),0,i -> "radio").style(RadioPart.BODY,(b,x) -> b.textColor(42)),
                Controls.quantityBar(X,1,1,2,i -> "n").style(QuantityPart.CELL,(b,x) -> b.textColor(42)),
                DataPartsTest.CARD.style(SelectCardPart.CARD,(b,x) -> b.textColor(42)),
                DataPartsTest.MENU.style(PopupMenuPart.TRIGGER,(b,x) -> b.textColor(42)),
                DataPartsTest.MENU.style(PopupMenuPart.PANEL,(b,x) -> b.textColor(42)),
                DataPartsTest.MENU.style(PopupMenuPart.OPTION,(b,x) -> b.textColor(42)),
                DataPartsTest.TABLE.style(TablePart.ROW,(b,x) -> b.textColor(42)),
                StepBar.<String>of(List.of(X),0).style(StepBarPart.STEP,(b,x) -> b.textColor(42)))) {
            assertTrue(draw(view).commands().stream().filter(DrawCommand.Line.class::isInstance)
                    .map(DrawCommand.Line.class::cast).flatMap(line -> line.runs().stream()).anyMatch(r -> r.color() == 42));
        }
        var button = Controls.button(X,"go").style(ButtonPart.BODY,(b,x) -> b.textColor(42).bold(true).fontSize(FontSize.SMALL))
                .style(ButtonPart.LABEL,(b,x) -> b.textColor(43));
        var line = draw(button).commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).findFirst().orElseThrow();
        assertEquals(43, line.runs().getFirst().color());
        assertTrue(line.runs().getFirst().bold());
        assertEquals(FontSize.SMALL,line.size());
    }

    /** Labels set their own bold default: true for the current step, false for the others here. The frame overrides it. */
    @Test void labelsInheritBoldFromTheirFrame() {
        var card = SelectCard.of(X,"go").detail(X);
        var menu = PopupMenu.builder(X,List.of(card)).openAction("go").dismiss(X,"close").build();
        var steps = StepBar.<String>of(List.of(X,X),0);
        assertBoldness(false, card);
        assertBoldness(false, menu);
        assertBoldness(true, card.style(SelectCardPart.CARD,(b,x) -> b.bold(true)));
        assertBoldness(true, menu.style(PopupMenuPart.TRIGGER,(b,x) -> b.bold(true)));
        assertBoldness(true, steps.style(StepBarPart.STEP,(b,x) -> b.bold(true)));
        assertBoldness(false, steps.style(StepBarPart.STEP,(b,x) -> b.bold(false)));
        assertBoldness(false, menu.style(PopupMenuPart.TRIGGER,(b,x) -> b.bold(true))
                .style(PopupMenuPart.LABEL,(b,x) -> b.bold(false)).style(PopupMenuPart.MARKER,(b,x) -> b.bold(false)));
    }

    private static void assertBoldness(boolean bold, Node<String> view) {
        var runs = draw(view).commands().stream().filter(DrawCommand.Line.class::isInstance)
                .map(DrawCommand.Line.class::cast).flatMap(line -> line.runs().stream()).toList();
        assertFalse(runs.isEmpty());
        assertTrue(runs.stream().allMatch(run -> run.bold() == bold), () -> runs.toString());
    }

    @Test void crowdedTabsWrapWithIdentityEditsAndThemes() {
        var tabs = Controls.tabs(java.util.Collections.nCopies(14,X),0,i -> "go");
        var themed = S.theme().toBuilder().style(TabPart.LABEL,(b,x) -> b).build();
        var scope = BuildScope.of(themed,S.width(),S.locale(),S.measure(),S.resolve());
        var wrapped = draw(tabs);
        assertEquals(13, wrapped.actions().size());
        assertEquals(wrapped, draw(tabs.style(TabPart.LABEL,(b,x) -> b.bold(false))));
        assertEquals(wrapped, Drawing.record(tabs,scope,180));
    }

    @Test void impossibleOverridesExplainWhatToUse() {
        var card = SelectCard.of(X,"go");
        assertThrows(IllegalArgumentException.class,() -> draw(card.style(SelectCardPart.TRAILING,(b,x) -> b.padding(2))));
        var more = PopupMenu.builder(X,List.of(card)).trigger(PopupMenu.Trigger.MORE).dismiss(X,"close").build();
        assertThrows(IllegalArgumentException.class,() -> draw(more.style(PopupMenuPart.LABEL,(b,x) -> b.bold(true))));
        assertThrows(IllegalArgumentException.class,() -> draw(DataPartsTest.PROGRESS.style(ProgressBarPart.FILL,(b,x) -> b.bold(true))));
        var themed = S.theme().toBuilder().style(SelectCardPart.DETAIL,(b,x) -> b.bold(true)).build();
        assertDoesNotThrow(() -> Drawing.record(card,BuildScope.of(themed,S.width(),S.locale(),S.measure(),S.resolve()),180));
    }

    @Test void repeatKeysSurviveAValueChange() {
        var stepper = LayoutHits.of(draw(Controls.stepper(X,2,1,5,Integer::toString)),2,null);
        assertEquals(2,LayoutHits.of(draw(Controls.stepper(X,3,1,5,Integer::toString)),2,stepper).stable().size());
        var pages = LayoutHits.of(draw(Controls.pages(2,5,Integer::toString)),2,null);
        assertEquals(2,LayoutHits.of(draw(Controls.pages(3,5,Integer::toString)),2,pages).stable().size());
        var bar = LayoutHits.of(draw(Controls.quantityBar(X,2,1,5,Integer::toString)),2,null);
        assertEquals(3,LayoutHits.of(draw(Controls.quantityBar(X,3,1,5,Integer::toString)),2,bar).stable().size());
    }

    @Test void dataTargetsRetainKeyAndHint() {
        var row = Table.Row.of(X,List.of(X),"r").selected(true).hint(X).key("row");
        var tree = TreeList.Entry.of("id",X,"t").key("entry").hint(X);
        for (var view : List.of(Table.of(List.of(Table.Column.weighted(X,1)),List.of(row),X),
                TreeList.of(List.of(tree),3).selected("id"),
                DatePicker.builder(LocalDate.of(2024,2,1),LocalDate::toString,null).hint(X).key("date").build())) {
            var hits = draw(view).commands().stream().filter(DrawCommand.Hit.class::isInstance)
                    .map(DrawCommand.Hit.class::cast).filter(h -> h.actionId() != null).toList();
            assertFalse(hits.isEmpty());
            assertTrue(hits.stream().allMatch(h -> h.key() != null && h.hint() != null));
            assertEquals(hits.size(),hits.stream().map(DrawCommand.Hit::key).distinct().count());
        }
    }

    @Test void warningOnlyForNewActionsWithoutAPlainAlternative() {
        var logger = java.util.logging.Logger.getLogger(PartComponent.class.getName());
        var warnings = new java.util.ArrayList<String>();
        var handler = new java.util.logging.Handler() {
            @Override public void publish(java.util.logging.LogRecord event) {
                if (event.getMessage().contains("ComponentConsistencyTest")) warnings.add(event.getMessage());
            }
            @Override public void flush() { /* In-memory handler. */ }
            @Override public void close() { /* No resources. */ }
        };
        logger.addHandler(handler);
        try {
            var extra = Controls.button(X,"extra").style(ButtonPart.BODY,(s,x) -> s.width(0));
            var original = SelectCard.of(X,"go").leading(extra);
            draw(original.render(SelectCardPart.LEADING,c -> Node.column(0,c.content())));
            var changed = SelectCard.of(X,"go").render(SelectCardPart.LEADING,c -> extra);
            draw(changed.plain(s -> extra));
            assertTrue(warnings.isEmpty());
            var fallback = com.ultikits.ultitools.ui.Choice.<String>builder(X).option("extra",X).build();
            var page = com.ultikits.ultitools.ui.Layout.<String>builder(X).fallback(fallback).root(changed).build();
            new LayoutEngine<String>(S,180).page(page);
            assertTrue(warnings.isEmpty());
            draw(changed);
            draw(changed);
            assertEquals(1,warnings.size());
            assertTrue(warnings.getFirst().contains(".plain("));
            draw(original.layout(c -> c.get(SelectCardPart.CARD)));
            draw(SelectCard.list(List.of(original)).items((scope,items) -> items.getFirst()));
            assertEquals(1,warnings.size());
            draw(original.layout(c -> extra));
            draw(SelectCard.list(List.of(original)).items((scope,items) -> extra));
            assertEquals(3,warnings.size());
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test void optionalContentMayVaryAcrossRows() {
        var card = SelectCard.of(X,"a");
        var styled = SelectCard.list(List.of(card.detail(X), card)).style(SelectCardPart.DETAIL,(s,x) -> s.bold(true));
        assertEquals(List.of("a", "a"), draw(styled).actions());
        draw(card.detail(null).style(SelectCardPart.DETAIL,(s,x) -> s.bold(true)));
        draw(SelectCard.list(List.of(card)).style(SelectCardPart.LEADING,(s,x) -> s.padding(1)));
    }

    @Test void iconsAcceptSharedTypography() {
        var icon = Node.<String>icon(com.ultikits.ultitools.ui.UiIcon.head(new java.util.UUID(1,2)),16);
        var theme = S.theme().toBuilder().style(SelectCardPart.LEADING,(s,x) -> s.textColor(42)).build();
        var drawing = Drawing.record(SelectCard.of(X,"a").leading(icon),
                BuildScope.of(theme,S.width(),S.locale(),S.measure(),S.resolve()),180);
        assertTrue(drawing.commands().stream().anyMatch(DrawCommand.Icon.class::isInstance));
    }

    @Test void disabledTargetsKeepExplicitHints() {
        for (var view : List.of(Controls.<String>pages(1,2,null).hint(X),Controls.<String>stepper(X,1,1,2,null).hint(X),
                DatePicker.<String>builder(LocalDate.of(2024,2,1),null,null).hint(X).build())) {
            for (var node : List.of(view,view.buildPlain(S))) {
                var drawing = draw(node);
                assertTrue(drawing.actions().isEmpty());
                assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof DrawCommand.Hit h && X.equals(h.hint())));
            }
        }
    }

    @Test void invalidTargetsFailAtConfiguration() {
        assertThrows(IllegalArgumentException.class, () -> DataPartsTest.TABLE.parts().hint(X));
        assertThrows(IllegalArgumentException.class, () -> SelectCard.list(List.of()).key("list"));
        assertThrows(IllegalArgumentException.class, () -> SelectCard.of(X,"a").key(" "));
        assertThrows(IllegalArgumentException.class, () -> Table.Row.of(X,List.of(X),"a").key(""));
    }

    @Test void renamedStepperDoesNotAcceptQueuedClicks() {
        var old = LayoutHits.of(draw(Controls.stepper(X,2,1,5,Integer::toString)),2,null);
        assertTrue(LayoutHits.of(draw(Controls.stepper(Text.plain("New"),2,1,5,Integer::toString)),2,old).stable().isEmpty());
    }

    @Test void localPaintDoesNotClaimTypographyFromTheme() {
        var theme = S.theme().toBuilder().style(ProgressBarPart.FILL,(s,x) -> s.bold(true)).build();
        var scope = BuildScope.of(theme,S.width(),S.locale(),S.measure(),S.resolve());
        for (double fraction : List.of(0.0,0.5)) {
            var bar = ProgressBar.<String>of(fraction);
            Drawing.record(bar.style(ProgressBarPart.FILL,(s,x) -> s.fill(42)),scope,180);
            assertThrows(IllegalArgumentException.class, () -> draw(bar.style(ProgressBarPart.FILL,(s,x) -> s.bold(true))));
        }
    }

    @Test void calendarIndexIsDayPosition() {
        var days = new java.util.HashSet<Integer>();
        draw(DatePicker.<String>builder(LocalDate.of(2024,2,1),null,null).build()
                .style(DatePickerPart.DAY,(s,x) -> {
                    days.add(x.index());
                    assertEquals(x.data().getDayOfMonth()-1,x.index());
                    assertEquals(x.row(),x.week());
                    return s;
                }));
        assertEquals(29, days.size());
    }
}
