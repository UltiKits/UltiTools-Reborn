package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.*;
import java.util.*;
import net.kyori.adventure.text.*;
import org.bukkit.Material;
import org.junit.jupiter.api.*;
import org.mockbukkit.mockbukkit.MockBukkit;
import static org.junit.jupiter.api.Assertions.*;

/** Replay emitted rows in client order, including the pixel fallback inside edge strings. */
class CurveOrderTest {
    private record Tile(int advance, int dy, int width, int height) {}
    private final Map<String,Tile> tiles = new HashMap<>();
    private final LayoutSprites sprites = LayoutSprites.INSTANCE;
    private final LayoutFonts fonts = LayoutFonts.INSTANCE;
    private final Text title = Text.plain("Agree");

    @BeforeAll static void start() { MockBukkit.mock(); }
    @AfterAll static void stop() { MockBukkit.unmock(); }

    private void remember(LayoutSprites.Tile tile, int dy, boolean box) {
        tiles.put(tile.font()+"|"+tile.translationKey(),new Tile(tile.advance4(),dy,
                box ? tile.width() : 0,box ? tile.height() : 0));
    }

    @BeforeEach void dictionary() throws ReflectiveOperationException {
        var field = LayoutSprites.class.getDeclaredField("cells");
        field.setAccessible(true);
        for (var key : ((Map<?,?>)field.get(sprites)).keySet()) {
            String id = key.toString();
            for (int dy=-4; dy<=16; dy++) {
                try {
                    remember(sprites.tile(id,dy),dy,id.startsWith("solid/") || id.startsWith("paint/"));
                } catch (IllegalArgumentException unsupported) { /* sparse offsets */ }
            }
        }
        for (int dy=0; dy<9; dy++) remember(sprites.item16("diamond",dy).orElseThrow(),dy,false);
        for (int w=1; w<=16; w*=2) for (int h=1; h<=16; h*=2)
            for (int dy=-9; dy<162; dy++) remember(sprites.under(w,h,dy),dy,true);
        for (int d=-1400; d<=1400; d++) if (d!=0)
            for (var t : sprites.move4(d)) remember(t,0,false);
    }

    private int advance(TextComponent text, net.kyori.adventure.key.Key inherited) {
        var font = text.font()==null ? inherited : text.font();
        int sum = 0;
        if (!text.content().isEmpty()) {
            String plane = font.value().split("_")[0]+"_";
            var runs = Arrays.stream(FontSize.values()).map(s -> fonts.runs(text.content(),s,false,0))
                    .filter(list -> list.stream().allMatch(run -> run.font().value().startsWith(plane)))
                    .findFirst().orElseThrow();
            for (var run : runs) sum += run.advance4();
        }
        for (var child : text.children()) sum += advance((TextComponent)child,font);
        return sum;
    }

    private static void edges(int[][] last, int row, String text) {
        int x = 144<<12;
        for (char ch : text.toCharArray()) {
            if (ch>=0xf890) x += ch-0xf890;
            else if (ch>=0xf850) x += (ch-0xf850)<<6;
            else if (ch>=0xf5e0) x += (ch-0xf720)<<12;
            else {
                int index = (ch-0xe000)%280, dy = (ch-0xe000)/280-6;
                int w = index>=24 ? 1 : 1<<(index/3);
                int left = (x>>12)+(index>=24 ? 1 : 0);
                Arrays.fill(last[row*9+dy],left,left+w,row+1);
                x += (Math.max(2,w)+1)<<12;
            }
        }
        assertEquals(144<<12,x);
    }

    private int[][] replay(Component body) {
        var last = new int[180][300];
        int row = 0;
        for (var line : body.children()) {
            if (line.equals(Component.newline())) { row++; continue; }
            int cursor = (144-(row==0 ? 136 : 146))*4;
            for (var child : line.children()) {
                if (child instanceof TranslatableComponent t) {
                    if (t.key().endsWith(".edges")) {
                        edges(last,row,((TextComponent)t.arguments().getFirst().value()).content());
                        continue;
                    }
                    var tile = tiles.get(t.font()+"|"+t.key());
                    assertNotNull(tile,t.key());
                    for (int y=0; y<tile.height; y++) {
                        int top = row*9+tile.dy+y;
                        if (top>=0 && top<180) Arrays.fill(last[top],Math.clamp(cursor/4,0,300),
                                Math.clamp(cursor/4+tile.width,0,300),row+1);
                    }
                    cursor += tile.advance;
                } else if (child instanceof TextComponent t) cursor += advance(t,null);
                else if (child instanceof ObjectComponent) cursor += 32;
            }
        }
        return last;
    }

    private void check(Layout<Integer> layout, TextMeasure measure) {
        var scope = new BuildScope(layout.theme(),288,Locale.ENGLISH,measure,
                t -> t instanceof Text.Literal l ? l.component() : Component.text("Label"));
        var drawing = Drawing.layout(layout,scope.locale(),measure,scope.resolve());
        int rows = layout.appearance()==Layout.Appearance.FULL ? 18 : Math.ceilDiv(drawing.height(),9);
        var hits = LayoutHits.of(drawing,rows,null);
        var page = new LayoutRenderer(fonts,sprites).compile(layout,drawing,hits,scope,Component.text("X"),s -> {});
        var last = replay(page.body());
        for (var cmd : drawing.commands()) {
            Rect area;
            int row;
            if (cmd instanceof Line l) {
                area = new Rect(l.x(),l.y()+hits.shift(),fonts.width(l.runs(),l.size()),l.size().pixels());
                row = (area.y()+area.height()/2)/9;
            } else if (cmd instanceof Icon i) {
                area = new Rect(i.x(),i.y()+hits.shift(),i.size(),i.size());
                row = i.size()==16 ? area.y()/9 : LayoutHits.objectRow(area.y());
            } else continue;
            for (int y=area.y(); y<area.y()+area.height(); y++) for (int x=area.x(); x<area.x()+area.width(); x++)
                if (last[y][x]>row+1) fail(cmd+" covered at "+x+","+y+" by row "+(last[y][x]-1));
        }
    }

    @Test void noLaterRowPaintsAcrossForeground() {
        var names = List.of(title,Text.plain("Two"),Text.plain("Three"));
        var data = List.of(new Chart.Entry(title,2,1),new Chart.Entry(title,3,2));
        var date = java.time.LocalDate.of(2026,12,20);
        var cards = List.of(SelectCard.of(title,1).detail(title),SelectCard.of(title,2).selected(true));
        var style = Style.builder().padding(3).radius(4).fill(0xffffff).border(0).build();
        var nodes = new ArrayList<>(List.<Node<Integer>>of(
                Controls.button(title,1),Controls.primaryButton(title,1),Controls.tabs(names,1,i->i),
                Controls.radio(names,1,i->i),Controls.pages(2,9,i->i),Controls.stepper(title,2,1,5,i->i),
                Controls.quantityBar(title,2,1,5,i->i),Controls.toggle(title,true,b->1),Controls.checkbox(title,true,b->1),
                SelectCard.list(cards),PopupMenu.builder(title,cards).open(true).openAction(8).dismiss(title,9).build(),
                DatePicker.builder(date,d->1,d->2).selected(date).build(),new StepBar<>(names,1),new ProgressBar<>(0.4),
                new BarChart<>(List.of(new BarChart.Bar(title,42))),Chart.line(data),Chart.pie(data),Chart.ring(data),
                new TreeList<>(List.of(new TreeList.Entry<>("id",title,1,List.of())),Set.of(),"id",1,1),
                new Table<>(List.of(Table.Column.weighted(title,1)),List.of(new Table.Row<>(title,List.of(title),1,true)),title),
                new Tooltip<>(title,title,Node.text(title)),new PixelArt<>(new int[][]{{1}},2,title),
                new Spinner<>(title),new Skeleton<>(title,16),
                Node.box(style,Node.row(4,new Node.Icon<>(new UiIcon.Item(Material.DIAMOND),16),Node.text(title))),
                Node.column(2,Collections.nCopies(5,Controls.button(title,1)))));
        for (int y=0; y<9; y++) {
            nodes.add(Canvas.<Integer>builder(96,48)
                    .at(0,0,Node.box(Style.builder().width(92).height(44).shadow(true).radius(8)
                            .verticalGradient(0,0xff0000).build(),new Node.Space<>(0,0)))
                    .at(0,0,Shape.circle().size(32).build()).at(40,0,Shape.ring().size(32).innerDiameter(20).build())
                    .at(3,y,Node.text(title)).at(49,y+7,Node.text(Text.plain("12"))).build());
        }
        for (var view : Layout.Appearance.values()) for (TextMeasure measure : List.<TextMeasure>of(
                (TextMeasure.Curves)fonts::width,fonts)) {
            for (var node : nodes) check(Layout.<Integer>builder(title).appearance(view).root(node).build(),measure);
            check(FormPage.of(Form.builder(title).input(TextInput.builder("a",title).build()).build(),r->1)
                    .header(Node.box(style,Node.text(title)),27).appearance(view).build(),measure);
        }
    }
}
