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
        assertThrows(IllegalArgumentException.class, () -> draw(Chart.<String>line(List.of(Chart.Entry.of(X,1,2)))
                .render(ChartPart.LEGEND,c -> c.content())));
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

    @Test void narrowTabsRejectIdentityEditsAndThemes() {
        var tabs = Controls.tabs(java.util.Collections.nCopies(14,X),0,i -> "go");
        var themed = S.theme().toBuilder().style(TabPart.LABEL,(b,x) -> b).build();
        var scope = BuildScope.of(themed,S.width(),S.locale(),S.measure(),S.resolve());
        var error = assertThrows(IllegalArgumentException.class,() -> draw(tabs));
        assertEquals(error.getMessage(),assertThrows(IllegalArgumentException.class,
                () -> draw(tabs.style(TabPart.LABEL,(b,x) -> b.bold(false)))).getMessage());
        assertEquals(error.getMessage(),assertThrows(IllegalArgumentException.class,
                () -> Drawing.record(tabs,scope,180)).getMessage());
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
                if (event.getMessage().contains("SelectCardPart.LEADING")) warnings.add(event.getMessage());
            }
            @Override public void flush() {}
            @Override public void close() {}
        };
        logger.addHandler(handler);
        try {
            var extra = Controls.button(X,"extra").style(ButtonPart.BODY,(s,x) -> s.width(0));
            var original = SelectCard.of(X,"go").leading(extra);
            draw(original.render(SelectCardPart.LEADING,c -> Node.column(0,c.content())));
            var changed = SelectCard.of(X,"go").render(SelectCardPart.LEADING,c -> extra);
            draw(changed.plain(s -> extra));
            assertTrue(warnings.isEmpty());
            draw(changed);
            draw(changed);
            assertEquals(1,warnings.size());
            assertTrue(warnings.getFirst().contains(".plain("));
        } finally {
            logger.removeHandler(handler);
        }
    }
}
