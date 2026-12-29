package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Tone;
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
        var scope = new BuildScope(themed,S.width(),S.locale(),S.measure(),S.resolve());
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
        assertDoesNotThrow(() -> Drawing.record(card,new BuildScope(themed,S.width(),S.locale(),S.measure(),S.resolve()),180));
    }
}
