package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.time.LocalDate;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataPartsTest {
    static final BuildScope S = new BuildScope(Theme.LIGHT, 196, Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(r -> r.text().length()*6).sum(),
            text -> text instanceof Text.Literal t ? t.component() : Component.text("translation"));
    static final Text X = Text.plain("X");
    static final LocalDate DAY = LocalDate.of(2024, 2, 29);
    static final DatePicker<String> DATE = DatePicker.builder(DAY, LocalDate::toString, d -> "move")
            .today(DAY).selected(DAY).disabled(Set.of(DAY.minusDays(1))).build();
    static final Table<String> TABLE = new Table<>(List.of(Table.Column.fixed(X, 44)),
            List.of(new Table.Row<>(X, List.of(X), "go", true), new Table.Row<>(X, List.of(X), null, false)), X);
    static final SelectCard<String> CARD = SelectCard.of(X, "go").detail(X).selected(true)
            .leading(Node.text(X)).trailing(Node.text(X));
    static final PopupMenu<String> MENU = PopupMenu.builder(X,List.of(CARD)).openAction("go").dismiss(X,"close").open(true).build();
    static final TreeList<String> TREE = new TreeList<>(List.of(new TreeList.Entry<>("a", X, "go",
            List.of(new TreeList.Entry<>("b", X, null, List.of())))), Set.of("a"), "a", 1, 4);
    static final BarChart<String> BAR = new BarChart<>(List.of(new BarChart.Bar(X,2), new BarChart.Bar(X,1)));
    static final StepBar<String> STEP = new StepBar<>(List.of(X,X,X),1);
    static final Tooltip<String> TIP = new Tooltip<>(X,X,Node.text(X));
    static final ProgressBar<String> PROGRESS = new ProgressBar<>(.5);
    @Test void defaults() {
        var expected = List.of(2075641893, -1619936065, 1647795568, 1987812938, -153125884,
                -1112385350, -1135354751, 644335880, 1308835761).iterator();
        for (var c : List.of(TABLE, DATE, CARD, MENU, TREE, BAR, STEP, TIP, PROGRESS)) {
            var d = Drawing.record(c, S, 180);
            assertEquals(expected.next(), d.commands().toString().hashCode(), c.getClass().getSimpleName());
        }
    }
    @Test void calendarAndTable() {
        check(DATE, DatePicker.Piece.values());
        check(TABLE, Table.Piece.HEADER, Table.Piece.ROW, Table.Piece.CELL);
        check(new Table<String>(TABLE.columns(), List.of(), X), Table.Piece.EMPTY);
        var states = new ArrayList<ItemState<LocalDate>>();
        Drawing.record(DATE.style(DatePicker.Piece.DAY, (s,x) -> { states.add(x); return s; }), S, 180);
        assertEquals(29, states.size());
        assertTrue(states.getLast().selected());
        assertFalse(states.get(27).enabled());
        assertEquals(DAY, states.getLast().data());
        assertEquals(4, states.getLast().row());
        assertEquals(3, states.getLast().column());
        var inner = TABLE.render(Table.Piece.CELL, c -> new Node.Target<>(X,"inner",null,null,Node.text(X)));
        assertEquals(List.of("go","inner"), Drawing.record(inner,S,180).actions());
        assertEquals(List.of(), Drawing.record(DATE.layout((s,p) -> p.get(DatePicker.Piece.TITLE)), S,180).actions());
    }

    @Test void otherParts() {
        check(CARD, SelectCard.Piece.values());
        check(MENU, PopupMenu.Piece.values());
        check(STEP, StepBar.Piece.values());
        check(PROGRESS, ProgressBar.Piece.values());
        check(TIP, Tooltip.Piece.values());
        check(TREE, TreeList.Piece.values());
        check(BAR, BarChart.Piece.values());
    }

    @Test void chartParts() {
        var entries = List.of(new Chart.Entry(X,1,255), new Chart.Entry(X,3,128));
        var pie = Chart.<String>pie(entries);
        var line = Chart.<String>line(entries);
        var ring = Chart.<String>ring(entries);
        assertEquals(List.of(-1908184926, -1107147946, 1894361063), List.of(line,pie,ring).stream()
                .map(c -> Drawing.record(c,S,180).commands().toString().hashCode()).toList());
        check(pie, Chart.Piece.PLOT, Chart.Piece.MARKER, Chart.Piece.LABEL, Chart.Piece.LEGEND);
        check(Chart.<String>line(List.of()), Chart.Piece.EMPTY);
        check(line, Chart.Piece.PLOT, Chart.Piece.MARKER);
        var custom = ring.style(Chart.Piece.MARKER, (s,x) -> s.textColor(33 + x.row()));
        assertEquals(Set.of(33,34), Drawing.record(custom,S,180).commands().stream()
                .filter(DrawCommand.Sprite.class::isInstance).map(c -> ((DrawCommand.Sprite)c).tint())
                .collect(java.util.stream.Collectors.toSet()));
    }

    @SafeVarargs
    private static <P extends Enum<P> & Part<ItemState<T>>, T> void check(DataComponent<String,P,T> c, P... parts) {
        var base = Drawing.record(c,S,180);
        for (var p : parts) {
            var styled = c.style(p, (s,x) -> s.fill(0x123456));
            assertTrue(Drawing.record(styled,S,180).commands().stream()
                    .anyMatch(cmd -> cmd instanceof DrawCommand.Box b && Objects.equals(b.fill(),0x123456)), p.name());
            var changed = c.render(p, ctx -> p.equals(PopupMenu.Piece.PANEL)
                    ? Node.box(Style.builder().fill(123).build(), ctx.content()) : new Node.Space<>(2,2));
            var result = Drawing.record(changed,S,180);
            assertNotEquals(base.commands(), result.commands(), p.name());
            assertEquals(base.actions(), result.actions(), p.name());
            assertEquals(Drawing.record(c.buildPlain(S),S,180), Drawing.record(changed.buildPlain(S),S,180));
        }
    }
}
