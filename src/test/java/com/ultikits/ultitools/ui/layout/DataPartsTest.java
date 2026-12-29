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

    @Test void replacementFitsItsOwnCell() {
        var bad = TABLE.render(Table.Piece.CELL, ctx -> new Node.Space<>(45, 1));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Drawing.record(bad,S,180))
                .getMessage().contains("Table.CELL"));
        var day = DATE.render(DatePicker.Piece.DAY, ctx -> new Node.Space<>(27, 1));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Drawing.record(day,S,180))
                .getMessage().contains("DatePicker.DAY"));
    }

    @Test void collectionsKeepActionsAndCanDiscardDefaultGeometry() {
        var narrow = new BuildScope(S.theme(),20,S.locale(),S.measure(),S.resolve());
        var table = new Table<String>(List.of(Table.Column.fixed(X,16),Table.Column.fixed(X,16)),
                List.of(new Table.Row<>(X,List.of(X,X),"open",false)), X);
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(table,narrow,180));
        assertEquals(List.of("open"), Drawing.record(table.columnLayout((s,n) -> Node.column(2,n))
                .items((s,n) -> Node.column(3,n)), narrow,180).actions());
        assertEquals(List.of(DAY.toString()), Drawing.record(DATE.items((s,n) -> n.getLast())
                .layout((s,p) -> p.get(DatePicker.Piece.DAY)),narrow,180).actions());
        assertEquals(List.of("go"), Drawing.record(SelectCard.list(List.of(CARD,CARD))
                .items((s,n) -> n.getLast()),S,180).actions());
        assertEquals(List.of(),Drawing.record(TREE.items((s,n) -> n.getLast()),S,180).actions());
        assertDoesNotThrow(() -> Drawing.record(STEP.items((s,n) -> Node.column(1,n)),narrow,180));
        assertDoesNotThrow(() -> Drawing.record(BAR.items((s,n) -> n.getFirst())
                .layout((s,p) -> p.get(BarChart.Piece.VALUE)),narrow,180));
        var counts = new ArrayList<Integer>();
        Drawing.record(MENU.items((s,n) -> { counts.add(n.size()); return n.getFirst(); }),S,180);
        Drawing.record(Chart.<String>pie(List.of(new Chart.Entry(X,1,3),new Chart.Entry(X,2,4)))
                .items((s,n) -> { counts.add(n.size()); return n.getLast(); }),S,180);
        assertTrue(counts.containsAll(List.of(1,2)));
    }

    @Test void weekdayAndOptionParts() {
        var dates = DATE.weekdayLayout((s,n) -> Node.column(1,n))
                .layout((s,p) -> p.get(DatePicker.Piece.WEEKDAY));
        assertEquals(List.of(), Drawing.record(dates,S,180).actions());
        var menu = PopupMenu.builder(X,List.of(CARD)).openAction("go").dismiss(X,"close").open(true)
                .optionParts(card -> card.style(SelectCard.Piece.DETAIL,(style,state) -> style.fill(12345))).build();
        var result = Drawing.record(menu,S,180);
        assertEquals(Drawing.record(MENU,S,180).actions(), result.actions());
        assertTrue(result.commands().stream().anyMatch(c -> c instanceof DrawCommand.Box b && Objects.equals(b.fill(),12345)));
    }

    @Test void shapeParts() {
        check(new Spinner<String>(X), Spinner.Piece.INDICATOR);
        check(new Skeleton<String>(X), Skeleton.Piece.SHIMMER);
        var entries = List.of(new Chart.Entry(X,1,255), new Chart.Entry(X,3,128));
        var narrow = new BuildScope(S.theme(),80,S.locale(),S.measure(),S.resolve());
        var line = Chart.<String>line(entries).style(Chart.Piece.PLOT,(b,x) -> b.width(72).height(48).textColor(456));
        assertEquals(48, Drawing.record(line,narrow,180).height());
        var circle = Chart.<String>ring(entries).style(Chart.Piece.PLOT,(b,x) -> b.width(32).height(32))
                .layout((s,p) -> p.get(Chart.Piece.PLOT));
        var result = Drawing.record(circle,narrow,180);
        assertEquals(32, result.height());
        var hits = result.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(c -> ((DrawCommand.Hit)c).rect()).toList();
        assertFalse(hits.isEmpty());
        for (var r : hits) {
            assertTrue(r.x() >= 0 && r.x()+r.width() <= 32 && r.y() >= 0 && r.y()+r.height() <= 32);
            assertFalse(r.x() <= 16 && r.x()+r.width() > 16 && r.y() <= 16 && r.y()+r.height() > 16);
        }
        var compact = Chart.<String>line(entries).style(Chart.Piece.LABEL,(s,x) -> s.fill(123));
        assertTrue(Drawing.record(compact,narrow,180).commands().stream()
                .anyMatch(c -> c instanceof DrawCommand.Box b && Objects.equals(b.fill(),123)));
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
