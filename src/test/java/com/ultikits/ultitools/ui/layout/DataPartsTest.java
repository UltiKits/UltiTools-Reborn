package com.ultikits.ultitools.ui.layout;

import com.ultikits.ultitools.text.Text;
import java.time.LocalDate;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DataPartsTest {
    static final BuildScope S = BuildScope.of(Theme.LIGHT, 196, Locale.ENGLISH,
            (runs, size) -> runs.stream().mapToInt(r -> r.text().length()*6).sum(),
            text -> text instanceof Text.Literal t ? t.component() : Component.text("translation"));
    static final Text X = Text.plain("X");
    static final LocalDate DAY = LocalDate.of(2024, 2, 29);
    static final DatePicker<String> DATE = DatePicker.builder(DAY, LocalDate::toString, d -> "move")
            .today(DAY).selected(DAY).disabled(Set.of(DAY.minusDays(1))).build();
    static final Table<String> TABLE = Table.of(List.of(Table.Column.fixed(X, 44)),
            List.of(Table.Row.of(X, List.of(X), "go", true), Table.Row.of(X, List.of(X), null, false)), X);
    static final SelectCard<String> CARD = SelectCard.of(X, "go").detail(X).selected(true)
            .leading(Node.text(X)).trailing(Node.text(X));
    static final PopupMenu<String> MENU = PopupMenu.builder(X,List.of(CARD)).openAction("go").dismiss(X,"close").open(true).build();
    static final TreeList<String> TREE = TreeList.of(List.of(TreeList.Entry.of("a", X, "go",
            List.of(TreeList.Entry.of("b", X, null, List.of())))), Set.of("a"), "a", 1, 4);
    static final BarChart<String> BAR = BarChart.of(List.of(BarChart.Bar.of(X,2), BarChart.Bar.of(X,1)));
    static final StepBar<String> STEP = StepBar.of(List.of(X,X,X),1);
    static final Tooltip<String> TIP = Tooltip.of(X,X,Node.text(X));
    static final ProgressBar<String> PROGRESS = ProgressBar.of(.5);
    @Test void independentSideActions() {
        var card = SelectCard.<String>of(X,null).leading(Controls.button(X,"left").style(ButtonPart.BODY,(b,v) -> b.width(0))).trailing(Controls.button(X,"right").style(ButtonPart.BODY,(b,v) -> b.width(0)));
        var menu = PopupMenu.builder(X,List.of(card)).openAction("go").dismiss(X,"close").open(true).build();
        for (var view : List.of(card.parts(), card.style(SelectCardPart.CARD,(s,x) -> s.radius(1)),
                card.render(SelectCardPart.TRAILING,c -> Node.box(Style.builder().border(1).build(),c.content())),
                card.layout(c -> Node.row(0,c.get(SelectCardPart.LEADING),c.get(SelectCardPart.TRAILING))),
                SelectCard.list(List.of(card)), menu.parts())) {
            var expected = Drawing.record(view.buildPlain(S), S,180).actions();
            assertTrue(expected.containsAll(List.of("left","right")));
            assertEquals(view instanceof PartComponent<?,?,?> v && v.name().equals("PopupMenu") ? List.of("close","left","right") : expected,
                    Drawing.record(view,S,180).actions());
        }
        for (var part : List.of(SelectCardPart.CARD,SelectCardPart.LABEL))
            assertFalse(Drawing.record(card.render(part,c -> Controls.button(X,"bad")),S,180).actions().contains("bad"));
        assertTrue(Drawing.record(Controls.<String>radio(List.of(X),0,null)
                .render(RadioPart.LABEL,c -> Controls.button(X,"bad")),S,180).actions().isEmpty());
        assertTrue(Drawing.record(Controls.<String>tabs(List.of(X),0,null)
                .render(TabPart.LABEL,c -> Controls.button(X,"bad")),S,180).actions().isEmpty());
        assertTrue(Drawing.record(Controls.<String>toggle(X,true,null)
                .render(TogglePart.LABEL,c -> Controls.button(X,"bad")),S,180).actions().isEmpty());
    }

    @Test void dividedItems() {
        var menu = PopupMenu.builder(X,List.of(CARD,CARD)).openAction("go").dismiss(X,"close").open(true).build();
        var pie = Chart.<String>pie(List.of(Chart.Entry.of(X,1,1),Chart.Entry.of(X,1,2)));
        var table = Table.<String>of(List.of(Table.Column.weighted(X,1)), TABLE.rows(), X);
        for (var v : List.<PartComponent<String,?,?>>of(SelectCard.list(List.of(CARD,CARD)), BAR.parts(),
                TREE.parts(),table.parts(),DATE.parts(),menu.parts(),pie.parts(),STEP.parts())) {
            for (boolean grid : List.of(true,false)) {
                var drawing = Drawing.record(v.items((s,n) -> {
                    assertEquals(v.name().equals("PopupMenu") ? 192 : v.name().equals("Chart") ? 126 : 196,s.width());
                    var pair = n.subList(0,2);
                    return grid ? Node.grid(2,4,pair) : Node.row(4,Node.fill(pair.getFirst()),Node.fill(pair.getLast()));
                }),S,180);
                assertFalse(drawing.commands().isEmpty());
                if (v.name().equals("DatePicker")) assertEquals(2, drawing.commands().stream()
                        .filter(c -> c instanceof DrawCommand.Hit hit && hit.rect().width() == 96).count());
                if (v.name().equals("SelectCard")) assertEquals(List.of(new Rect(0,0,96,25),new Rect(100,0,96,25)),
                        drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                                .map(c -> ((DrawCommand.Hit)c).rect()).toList());
            }
        }
        unchanged(menu.parts(), PopupMenuPart.OPTION,S);
    }

    @Test void textOnlyWrapperPreservesInnerBounds() {
        var child = Node.<String>box(Style.builder().margin(3).build(),Node.space(10,10));
        var tip = Tooltip.of(X,X,child);
        unchanged(tip.parts(),TooltipPart.CONTENT,S);
        for (boolean fill : List.of(true,false)) {
            var view = tip.style(TooltipPart.CONTENT,(s,x) -> fill ? s.fill(1) : s.padding(1));
            var hit = (DrawCommand.Hit)Drawing.record(view,S,180).commands().getFirst();
            assertEquals(fill ? new Rect(0,0,16,16) : new Rect(0,0,18,18),hit.rect());
        }
    }

    @Test void paddedPlotsAndShimmer() {
        var data = List.of(Chart.Entry.of(X,1,1),Chart.Entry.of(X,1,2));
        for (var chart : List.of(Chart.<String>line(data),Chart.<String>pie(data),Chart.<String>ring(data)))
            Drawing.record(chart.style(ChartPart.PLOT,(s,x) -> s.padding(4)),S,180);
        var skeleton = Skeleton.<String>of(X);
        Drawing.record(skeleton.style(SkeletonPart.SHIMMER,(s,x) -> s.padding(4).height(16)),S,180);
        for (var view : List.of(skeleton.style(SkeletonPart.SHIMMER,(s,x) -> s.width(7)),
                Chart.<String>line(data).style(ChartPart.PLOT,(s,x) -> s.width(0)))) {
            var error = assertThrows(IllegalArgumentException.class, () -> Drawing.record(view,S,180));
            assertTrue(error.getMessage().contains(view instanceof Chart<?> ? "ChartPart.PLOT" : "SkeletonPart.SHIMMER"));
        }
        Drawing.record(ProgressBar.<String>of(1).style(ProgressBarPart.FILL,
                (s,x) -> s.height(4).marginTop(1).marginLeft(1)),S,180);
    }
    @Test void layoutStateAndErrors() {
        assertFalse(ItemState.builder(X).enabled(false).clickable(true).build().clickable());
        var failure = assertThrows(IllegalArgumentException.class, () ->
                SelectCard.<String>of(X,"go").layout(c -> c.get(SelectCardPart.LEADING)).build(S));
        assertTrue(failure.getMessage().contains("SelectCard.layout"));
        assertTrue(failure.getMessage().contains("LEADING"));
        var states = new ArrayList<ItemState<Text>>();
        Drawing.record(TABLE.style(TablePart.HEADER, (b,x) -> { states.add(x); return b; })
                .style(TablePart.CELL, (b,x) -> { states.add(x); return b; })
                .layout(c -> {
                    assertEquals(-1,c.state().row());
                    assertEquals(S.width(),c.scope().width());
                    return c.get(TablePart.ROW);
                }), S,180);
        assertTrue(states.getFirst().enabled());
        assertEquals(List.of(false,true,false), states.stream().map(ItemState::clickable).toList());
        assertTrue(states.get(1).selected());
        var nested = SelectCard.<String>of(X,null).layout(c -> c.wrapBody(Controls.button(X,"nested")));
        assertTrue(Drawing.record(nested,S,180).actions().isEmpty());
    }

    @Test void defaults() {
        var expected = List.of(2075641893, -1619936065, 1647795568, 1987812938,
                -1112385350, -1135354751, 644335880, 1308835761).iterator();
        for (var c : List.of(TABLE, DATE, CARD, MENU, BAR, STEP, TIP, PROGRESS)) {
            var d = Drawing.record(c, S, 180);
            assertEquals(expected.next(), d.commands().toString().hashCode(), c.getClass().getSimpleName());
        }
    }
    @Test void calendarAndTable() {
        check(DATE, DatePickerPart.values());
        check(TABLE, TablePart.HEADER, TablePart.ROW, TablePart.CELL);
        check(Table.<String>of(TABLE.columns(), List.of(), X), TablePart.EMPTY);
        var states = new ArrayList<ItemState<LocalDate>>();
        Drawing.record(DATE.style(DatePickerPart.DAY, (s,x) -> { states.add(x); return s; }), S, 180);
        assertEquals(29, states.size());
        assertTrue(states.getLast().selected());
        assertFalse(states.get(27).enabled());
        assertEquals(DAY, states.getLast().data());
        assertEquals(4, states.getLast().row());
        assertEquals(3, states.getLast().column());
        var inner = TABLE.render(TablePart.CELL, c -> Node.target(X, "inner", Node.text(X)));
        assertEquals(List.of("go","inner"), Drawing.record(inner,S,180).actions());
        assertEquals(List.of(), Drawing.record(DATE.layout(p -> p.get(DatePickerPart.TITLE)), S,180).actions());
    }

    @Test void otherParts() {
        check(CARD, SelectCardPart.values());
        check(MENU, PopupMenuPart.TRIGGER, PopupMenuPart.LABEL, PopupMenuPart.MARKER, PopupMenuPart.PANEL, PopupMenuPart.OPTION);
        check(PopupMenu.<String>builder(X,List.of()).dismiss(X,"exit").build(), PopupMenuPart.EMPTY);
        check(STEP, StepBarPart.TRACK, StepBarPart.LABEL, StepBarPart.STEP);
        check(StepBar.<String>of(List.of(),0), StepBarPart.EMPTY);
        check(PROGRESS, ProgressBarPart.TRACK, ProgressBarPart.FILL);
        check(ProgressBar.<String>of(Double.NaN), ProgressBarPart.EMPTY);
        check(TIP, TooltipPart.values());
        check(TREE, TreeListPart.values());
        check(BAR, BarChartPart.LABEL, BarChartPart.VALUE, BarChartPart.TRACK, BarChartPart.BAR);
        check(BarChart.<String>of(List.of()), BarChartPart.EMPTY);
    }

    @Test void chartParts() {
        var entries = List.of(Chart.Entry.of(X,1,255), Chart.Entry.of(X,3,128));
        var pie = Chart.<String>pie(entries);
        var line = Chart.<String>line(entries);
        var ring = Chart.<String>ring(entries);
        assertEquals(List.of(-1908184926, -1107147946, 1894361063), List.of(line,pie,ring).stream()
                .map(c -> Drawing.record(c,S,180).commands().toString().hashCode()).toList());
        check(pie, ChartPart.PLOT, ChartPart.MARKER, ChartPart.LABEL, ChartPart.LEGEND);
        check(Chart.<String>line(List.of()), ChartPart.EMPTY);
        check(line, ChartPart.PLOT, ChartPart.MARKER);
        var custom = ring.style(ChartPart.MARKER, (s,x) -> s.textColor(33 + x.row()));
        assertEquals(Set.of(33,34), Drawing.record(custom,S,180).commands().stream()
                .filter(DrawCommand.Sprite.class::isInstance).map(c -> ((DrawCommand.Sprite)c).tint())
                .collect(java.util.stream.Collectors.toSet()));
    }

    @Test void replacementFitsItsOwnCell() {
        var bad = TABLE.render(TablePart.CELL, ctx -> Node.space(45, 1));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Drawing.record(bad,S,180))
                .getMessage().contains("Table.CELL"));
        var day = DATE.render(DatePickerPart.DAY, ctx -> Node.space(27, 1));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> Drawing.record(day,S,180))
                .getMessage().contains("DatePicker.DAY"));
    }

    @Test void collectionsKeepActionsAndCanDiscardDefaultGeometry() {
        var narrow = BuildScope.of(S.theme(),20,S.locale(),S.measure(),S.resolve());
        var table = Table.<String>of(List.of(Table.Column.fixed(X,16),Table.Column.fixed(X,16)),
                List.of(Table.Row.of(X,List.of(X,X),"open",false)), X);
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(table,narrow,180));
        assertEquals(List.of("open"), Drawing.record(table.items(TablePart.CELL,(s,n) -> Node.column(2,n))
                .items((s,n) -> Node.column(3,n)), narrow,180).actions());
        assertEquals(List.of(DAY.toString()), Drawing.record(DATE.items((s,n) -> n.getLast())
                .layout(p -> p.get(DatePickerPart.DAY)),narrow,180).actions());
        assertEquals(List.of("go"), Drawing.record(SelectCard.list(List.of(CARD,CARD))
                .items((s,n) -> n.getLast()),S,180).actions());
        assertEquals(List.of(),Drawing.record(TREE.items((s,n) -> n.getLast()),S,180).actions());
        assertDoesNotThrow(() -> Drawing.record(STEP.items((s,n) -> Node.column(1,n)),narrow,180));
        assertDoesNotThrow(() -> Drawing.record(BAR.items((s,n) -> n.getFirst())
                .layout(p -> p.get(BarChartPart.VALUE)),narrow,180));
        var counts = new ArrayList<Integer>();
        Drawing.record(MENU.items((s,n) -> { counts.add(n.size()); return n.getFirst(); }),S,180);
        Drawing.record(Chart.<String>pie(List.of(Chart.Entry.of(X,1,3),Chart.Entry.of(X,2,4)))
                .items((s,n) -> { counts.add(n.size()); return n.getLast(); }),S,180);
        assertTrue(counts.containsAll(List.of(1,2)));
    }

    @Test void weekdayAndOptionParts() {
        var dates = DATE.items(DatePickerPart.WEEKDAY,(s,n) -> Node.column(1,n))
                .layout(p -> p.get(DatePickerPart.WEEKDAY));
        assertEquals(List.of(), Drawing.record(dates,S,180).actions());
        var menu = PopupMenu.builder(X,List.of(CARD.style(SelectCardPart.DETAIL,(style,state) -> style.fill(12345)))).openAction("go").dismiss(X,"close").open(true).build();
        var result = Drawing.record(menu,S,180);
        assertEquals(Drawing.record(MENU,S,180).actions(), result.actions());
        assertTrue(result.commands().stream().anyMatch(c -> c instanceof DrawCommand.Box b && Objects.equals(b.fill(),12345)));
    }

    @Test void shapeParts() {
        check(Spinner.<String>of(X), SpinnerPart.INDICATOR);
        check(Skeleton.<String>of(X), SkeletonPart.SHIMMER);
        var entries = List.of(Chart.Entry.of(X,1,255), Chart.Entry.of(X,3,128));
        var narrow = BuildScope.of(S.theme(),80,S.locale(),S.measure(),S.resolve());
        var line = Chart.<String>line(entries).style(ChartPart.PLOT,(b,x) -> b.width(72).height(48).textColor(456));
        assertEquals(48, Drawing.record(line,narrow,180).height());
        var circle = Chart.<String>ring(entries).style(ChartPart.PLOT,(b,x) -> b.width(32).height(32))
                .layout(p -> p.get(ChartPart.PLOT));
        var result = Drawing.record(circle,narrow,180);
        assertEquals(32, result.height());
        var hits = result.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(c -> ((DrawCommand.Hit)c).rect()).toList();
        assertFalse(hits.isEmpty());
        for (var r : hits) {
            assertTrue(r.x() >= 0 && r.x()+r.width() <= 32 && r.y() >= 0 && r.y()+r.height() <= 32);
            assertFalse(r.x() <= 16 && r.x()+r.width() > 16 && r.y() <= 16 && r.y()+r.height() > 16);
        }
        var compact = Chart.<String>line(entries).style(ChartPart.LABEL,(s,x) -> s.fill(123));
        assertTrue(Drawing.record(compact,narrow,180).commands().stream()
                .anyMatch(c -> c instanceof DrawCommand.Box b && Objects.equals(b.fill(),123)));
    }

    private static Drawing<String> drawProgress(ProgressBar<String> bar) { return Drawing.record(bar,S,180); }

    @Test void colorAndIdentityKeepGeometry() {
        unchanged(TABLE.parts(),TablePart.CELL,S);
        unchanged(DATE.parts(),DatePickerPart.DAY,S);
        unchanged(CARD.parts(),SelectCardPart.LABEL,S);
        unchanged(SelectCard.list(List.of(CARD,CARD)),SelectCardPart.LABEL,S);
        unchanged(MENU.parts(),PopupMenuPart.LABEL,S);
        unchanged(STEP.parts(),StepBarPart.LABEL,S);
        unchanged(TIP.parts(),TooltipPart.CONTENT,S);
        unchanged(BAR.parts(),BarChartPart.LABEL,S);
        assertEquals(drawProgress(PROGRESS), drawProgress(PROGRESS.style(ProgressBarPart.FILL,(b,x) -> b)));
        assertThrows(IllegalArgumentException.class, () -> drawProgress(PROGRESS.style(ProgressBarPart.FILL,(b,x) -> b.textColor(42))));
        unchanged(Spinner.<String>of(X).parts(),SpinnerPart.INDICATOR,S);
        unchanged(Skeleton.<String>of(X).parts(),SkeletonPart.SHIMMER,S);
        var narrow = BuildScope.of(S.theme(),75,S.locale(),S.measure(),S.resolve());
        var data = List.of(Chart.Entry.of(X,1,255),Chart.Entry.of(X,2,127));
        for (var chart : List.of(Chart.<String>line(data),Chart.<String>ring(data),Chart.<String>pie(data))) {
            unchanged(chart.parts(),ChartPart.MARKER,S);
            unchanged(chart.parts(),ChartPart.LABEL,narrow);
        }
        unchanged(Chart.<String>pie(List.of()).parts(),ChartPart.EMPTY,S);
        unchanged(TREE.parts(),TreeListPart.ROW,S);
    }

    private static <P extends Enum<P> & Part<ItemState<T>>,T> void unchanged(
            PartComponent<String,P,ItemState<T>> view,P part,BuildScope scope) {
        var expected = Drawing.record(view,scope,180);
        assertEquals(expected,Drawing.record(view.style(part,(b,x) -> b),scope,180),part.name());
        var theme = scope.theme().toBuilder().style(part,(b,x) -> b.textColor(12345)).build();
        var actual = Drawing.record(view,BuildScope.of(theme,scope.width(),scope.locale(),scope.measure(),scope.resolve()),180);
        assertEquals(expected.actions(),actual.actions());
        assertEquals(expected.height(),actual.height());
        assertEquals(geometry(expected),geometry(actual),part.name());
    }

    private static List<DrawCommand> geometry(Drawing<String> drawing) {
        return drawing.commands().stream().map(command -> switch (command) {
            case DrawCommand.Line l -> new DrawCommand.Line(l.runs().stream()
                    .map(r -> new DrawCommand.Run(r.text(),0,r.bold())).toList(),l.x(),l.y(),l.size());
            case DrawCommand.Sprite s -> new DrawCommand.Sprite(s.id(),s.rect(),0);
            default -> command;
        }).toList();
    }

    @Test void strokeAndHoleAreImmutableAndKeepHoverInSync() {
        var data = List.of(Chart.Entry.of(X,1,255),Chart.Entry.of(X,2,127));
        var line = Chart.<String>line(data);
        var ring = Chart.<String>ring(data);
        var before = Drawing.record(line,S,180);
        assertNotEquals(before.commands(),Drawing.record(line.lineWidth(3),S,180).commands());
        assertEquals(before,Drawing.record(line,S,180));
        assertEquals(before,Drawing.record(line.lineWidth(1),S,180));
        var defaults = Drawing.record(ring,S,180);
        var solid = Drawing.record(ring.innerDiameter(0),S,180);
        assertEquals(defaults,Drawing.record(ring,S,180));
        assertEquals(defaults,Drawing.record(ring.innerDiameter(38),S,180));
        assertFalse(centerHit(defaults));
        assertTrue(centerHit(solid));
        assertThrows(IllegalArgumentException.class,() -> ring.lineWidth(2));
        assertThrows(IllegalArgumentException.class,() -> line.innerDiameter(0));
        assertThrows(IllegalArgumentException.class,() -> line.lineWidth(0));
        assertThrows(IllegalArgumentException.class,() -> ring.innerDiameter(-1));
        assertThrows(IllegalArgumentException.class,() -> Drawing.record(ring.innerDiameter(64),S,180));
    }

    private static boolean centerHit(Drawing<String> drawing) {
        return drawing.commands().stream().filter(DrawCommand.Hit.class::isInstance)
                .map(c -> ((DrawCommand.Hit)c).rect()).anyMatch(r -> r.x() <= 32 && r.x()+r.width() > 32
                        && r.y() <= 32 && r.y()+r.height() > 32);
    }

    // Prefixes are independently styled now. Compare occupied cells instead of counting text commands.
    @Test void treePixelsAndHitBoxesMatchOneLineRows() {
        var label = Text.literal(Component.text("* - ").append(Component.text("X")));
        Node<String> old = Node.column(0, Node.target(label, "go", Canvas.<String>builder(196,14).at(0,3,Node.<String>text(label).size(FontSize.BODY).color(S.theme().accent()).bold(true).overflow(Node.Overflow.ELLIPSIS)).build()).key("a"),
                Canvas.<String>builder(196,14).at(6,3,Node.<String>text(X).size(FontSize.BODY).color(S.theme().muted()).bold(false).overflow(Node.Overflow.ELLIPSIS)).build());
        var expected = Drawing.record(old,S,180);
        assertEquals(-153125884,expected.commands().toString().hashCode());
        var actual = Drawing.record(TREE,S,180);
        assertEquals(expected.height(),actual.height());
        assertEquals(expected.actions(),actual.actions());
        assertEquals(expected.commands().getFirst(),actual.commands().getFirst());
        assertArrayEquals(treeRaster(expected),treeRaster(actual));
    }

    private static int[] treeRaster(Drawing<String> d) {
        var pixels = new int[S.width()*d.height()];
        for (var c : d.commands()) if (c instanceof DrawCommand.Line line) {
            int x = line.x();
            for (var run : line.runs()) for (char ch : run.text().toCharArray()) {
                int ink = ch == 32 ? 0 : Objects.hash(ch,run.bold(),run.color());
                for (int y=line.y(); y<line.y()+line.size().pixels(); y++)
                    Arrays.fill(pixels,y*S.width()+x,y*S.width()+x+6,ink);
                x += 6;
            }
        }
        return pixels;
    }

    @Test void treeRoundingCostsAtMostOneCharacterAndPreservesTheFullHint() {
        var root = TreeList.Entry.of("a",Text.plain("XXXXXXXXXX"),"go",
                List.of(TreeList.Entry.of("b",X,null,List.of())));
        var tree = TreeList.of(List.of(root),Set.of("a"),"a",1,1);
        var name = Text.plain("* - XXXXXXXXXX");
        for (int w=24; w<=64; w++) {
            var scope = BuildScope.of(S.theme(),w,S.locale(),
                    com.ultikits.ultitools.ui.dialog.layout.LayoutFonts.INSTANCE,S.resolve());
            var old = Drawing.record(Node.<String>text(name).size(FontSize.BODY).bold(true).overflow(Node.Overflow.ELLIPSIS),scope,14);
            var row = Drawing.record(tree.style(TreeListPart.LABEL,(b,x) -> b),scope,14);
            var hit = assertInstanceOf(DrawCommand.Hit.class,row.commands().getFirst());
            String shown = shown(row), prior = shown(old).replace(" ", "");
            assertEquals(new Rect(0,0,w,14),hit.rect());
            if (prior.endsWith("…")) {
                assertTrue(shown.equals(prior) || shown.equals(prior.substring(0,prior.length()-2)+"…"),"width "+w);
                assertEquals(scope.plain(name),scope.plain(hit.hint()));
            } else assertEquals(prior,shown);
        }
    }

    private static String shown(Drawing<?> d) {
        return d.commands().stream().filter(DrawCommand.Line.class::isInstance)
                .flatMap(c -> ((DrawCommand.Line)c).runs().stream()).map(DrawCommand.Run::text)
                .collect(java.util.stream.Collectors.joining());
    }

    @SafeVarargs
    private static <P extends Enum<P> & Part<ItemState<T>>, T> void check(DataComponent<String,P,T,?> c, P... parts) {
        var base = Drawing.record(c,S,180);
        for (var p : parts) {
            var styled = c.style(p, (s,x) -> s.fill(0x123456));
            assertTrue(Drawing.record(styled,S,180).commands().stream()
                    .anyMatch(cmd -> cmd instanceof DrawCommand.Box b && Objects.equals(b.fill(),0x123456)), p.name());
            var changed = c.render(p, ctx -> p.equals(PopupMenuPart.PANEL)
                    ? Node.box(Style.builder().fill(123).build(), ctx.content()) : Node.space(2,2));
            var result = Drawing.record(changed,S,180);
            assertNotEquals(base.commands(), result.commands(), p.name());
            assertEquals(base.actions(), result.actions(), p.name());
            assertEquals(Drawing.record(c.buildPlain(S),S,180), Drawing.record(changed.buildPlain(S),S,180));
        }
    }

    @Test void subtypeActionsCanBeKeyedBeforeWidening() {
        var rows = List.of(Table.Row.of(X,List.of(X),"pick").key("id"));
        Table<CharSequence> table = Table.of(TABLE.columns(),rows,X);
        PartComponent<CharSequence,SelectCardPart,ItemState<Text>> cards = SelectCard.list(List.of(CARD));
        assertEquals(List.of("go"), Drawing.record(cards,S,180).actions());
        PopupMenu.Builder<CharSequence> menu = PopupMenu.builder(X,List.of(CARD));
        assertNotNull(menu.dismiss(X,"close").build());
        assertEquals("pick", table.rows().getFirst().action());
        TreeList<CharSequence> tree = TreeList.of(List.of(TreeList.Entry.of("a",X,"pick").key("id")),1);
        assertEquals(List.of("pick"), Drawing.record(tree,S,180).actions());
    }

    @Test void rowColorReplacesDefaultFill() {
        var table = TABLE.style(TablePart.ROW, (b,state) -> b.fill(123 + state.row()));
        assertEquals(List.of(S.theme().border(),123,124), fills(table));
    }

    @Test void optionColorReplacesDefaultFill() {
        var menu = MENU.style(PopupMenuPart.OPTION, (b,state) -> b.fill(123));
        var colors = fills(menu);
        assertEquals(123, colors.getLast());
        var gradient = MENU.style(PopupMenuPart.OPTION, (b,state) -> b.horizontalGradient(123,456));
        assertTrue(Drawing.record(gradient,S,180).commands().stream().anyMatch(c ->
                c instanceof DrawCommand.Box b && b.horizontalGradient() && Objects.equals(b.gradientEnd(),456)));
    }

    private List<Integer> fills(Node<String> view) {
        return Drawing.record(view,S,180).commands().stream().filter(DrawCommand.Box.class::isInstance)
                .map(c -> ((DrawCommand.Box)c).fill()).filter(Objects::nonNull).toList();
    }

    @Test void unusedLayoutIsRejected() {
        var component = PartComponent.<String, ButtonPart, ControlState>builder("sample")
                .packed((s,p) -> Node.text(X)).plain(s -> Node.text(X)).build();
        var error = assertThrows(IllegalArgumentException.class,
                () -> Drawing.record(component.layout(c -> Node.text(X)),S,180));
        assertTrue(error.getMessage().contains("sample.layout"));
        assertTrue(error.getMessage().contains("builder.arrangeable()"));
    }

    @Test void lambdaErrorsIdentifyTheirOwner() {
        UiComponent<String> large = scope -> Node.space(400,1);
        var error = assertThrows(IllegalArgumentException.class, () -> Drawing.record(large,S,180));
        assertTrue(error.getMessage().contains("DataPartsTest"), error::getMessage);
        assertFalse(error.getMessage().contains("$$Lambda"), error::getMessage);
    }

    @Test void everyBuiltInLayoutInvokesItsCallback() {
        var entries = List.of(Chart.Entry.of(X,1,123));
        for (var view : List.<PartComponent<String,?,?>>of(
                TABLE.parts(), DATE.parts(), CARD.parts(), SelectCard.list(List.of(CARD)), MENU.parts(),
                TREE.parts(), BAR.parts(), STEP.parts(), TIP.parts(), PROGRESS.parts(),
                Spinner.<String>of(X).parts(), Skeleton.<String>of(X).parts(),
                Chart.<String>line(entries).parts(), Chart.<String>pie(entries).parts(), Chart.<String>ring(entries).parts(),
                Controls.button(X,"b"), Controls.tabs(List.of(X),0,i -> "t"), Controls.radio(List.of(X),0,i -> "r"),
                Controls.pages(1,2,Integer::toString), Controls.stepper(X,1,0,2,Integer::toString),
                Controls.quantityBar(X,1,0,2,Integer::toString), Controls.toggle(X,true,v -> "t"),
                Controls.checkbox(X,true,v -> "c"))) {
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            Drawing.record(view.layout(ctx -> {
                calls.incrementAndGet();
                return Node.space(8,8);
            }), S,180);
            assertTrue(calls.get() > 0, view.name());
        }
    }
}
