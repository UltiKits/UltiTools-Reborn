package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.stub.ObjectTexts;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.*;
import com.ultikits.ultitools.ui.layout.*;
import java.awt.Color;
import java.awt.Font;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.ByteArrayInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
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
    private final Font main = face("main"), extra = face("extra");

    private static Font face(String name) {
        var inflater = new Inflater(true);
        try (var in = new InflaterInputStream(new ByteArrayInputStream(
                LayoutSprites.asset(name+".ttf.deflate")),inflater)) {
            return Font.createFont(Font.TRUETYPE_FONT,in);
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            inflater.end();
        }
    }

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
        for (int i=0; i<6; i++) remember(sprites.tile("full/"+i,0),180*i-13,true);
        for (int dy=0; dy<9; dy++) remember(sprites.item16("diamond",dy).orElseThrow(),LayoutSprites.itemOffset(dy),true);
        for (int w=1; w<=16; w*=2) for (int h=1; h<=16; h*=2)
            for (int dy=-9; dy<162; dy++) remember(sprites.under(w,h,dy),dy,true);
        for (int dy=9; dy<162; dy++) remember(sprites.under(64,16,dy),dy,true);
        for (int d=-1400; d<=1400; d++) if (d!=0)
            for (var t : sprites.move4(d)) remember(t,0,false);
    }

    static void edges(int y, String text, java.util.function.Consumer<Rect> paint) {
        int x = 144<<12;
        for (char ch : text.toCharArray()) {
            if (ch>=0xf890) x += ch-0xf890;
            else if (ch>=0xf850) x += (ch-0xf850)<<6;
            else if (ch>=0xf5e0) x += (ch-0xf720)<<12;
            else {
                int index = (ch-0xe000)%280;
                int dy = (ch-0xe000)/280-6;
                int w = index>=24 ? 1 : 1<<(index/3);
                paint.accept(new Rect((x>>12)+(index>=24 ? 1 : 0),y+dy,w,1));
                x += (Math.max(2,w)+1)<<12;
            }
        }
        assertEquals(144<<12,x);
    }

    // Compare contrasting ink masks. Treat even partially covered edge cells as
    // opaque and use the complete icon quad so a hole in a texture cannot hide a bug.
    private final class Raster {
        final BufferedImage image = new BufferedImage(320*3,190*3,BufferedImage.TYPE_INT_ARGB);
        final java.awt.Graphics2D g = image.createGraphics();
        final List<Runnable> front = new ArrayList<>();

        Raster() {
            g.scale(3,3);
            g.translate(16,12);
            box(-16,-12,320,190);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        }

        void ink(Runnable draw) {
            front.add(draw);
            g.setColor(Color.WHITE);
            draw.run();
        }

        void box(int x,int y,int w,int h) {
            g.setColor(Color.BLACK);
            g.fillRect(x,y,w,h);
        }

        int text(TextComponent text, net.kyori.adventure.key.Key inherited, int x4, int y) {
            var font = text.font()==null ? inherited : text.font();
            if (!text.content().isEmpty()) {
                var fields = font.value().substring(LayoutSprites.BASE.length()+1).split("_");
                int plane = Integer.parseInt(fields[0]), shift = Integer.parseInt(fields[1]);
                assertNotEquals(0,plane,"Use bundled glyphs in the replay");
                int size = plane==8 ? 8 : plane==9 ? 10 : plane+3;
                var face = (plane>=8 ? extra : main).deriveFont((float)size);
                var requested = Arrays.stream(FontSize.values()).filter(v -> v.pixels()==size).findFirst().orElseThrow();
                for (int cp : text.content().codePoints().toArray()) {
                    String ch = Character.toString(cp);
                    float x = x4/4f;
                    ink(() -> {
                        g.setFont(face);
                        g.drawString(ch,x,y+4+shift+size*0.38f);
                    });
                    x4 += fonts.runs(ch,requested,false,0).getFirst().advance4();
                }
            }
            for (var child : text.children()) x4 = text((TextComponent)child,font,x4,y);
            return x4;
        }

        void line(Component line, int origin, int y) {
            int cursor = (144-origin)*4;
            for (var child : line.children()) {
                int x = cursor/4;
                if (child instanceof TranslatableComponent t) {
                    if (t.key().endsWith(".edges")) {
                        edges(y,((TextComponent)t.arguments().getFirst().value()).content(),
                                r -> box(r.x(),r.y(),r.width(),r.height()));
                        continue;
                    }
                    var tile = tiles.get(t.font()+"|"+t.key());
                    assertNotNull(tile,t.key());
                    if (t.font().value().startsWith(LayoutSprites.BASE+"i"))
                        ink(() -> g.fillRect(x,y+tile.dy,16,16));
                    else box(x,y+tile.dy,tile.width,tile.height);
                    cursor += tile.advance;
                } else if (child instanceof TextComponent t) cursor = text(t,null,cursor,y);
                else if (ObjectTexts.isObject(child)) {
                    ink(() -> g.fillRect(x,y-1,8,8));
                    cursor += 32;
                }
            }
        }

        void compare() {
            var pixels = ((DataBufferInt)image.getRaster().getDataBuffer()).getData();
            int[] normal = pixels.clone();
            g.setBackground(Color.BLACK);
            g.clearRect(-16,-12,320,190);
            g.setColor(Color.WHITE);
            front.forEach(Runnable::run);
            g.dispose();
            int at = Arrays.mismatch(normal,pixels);
            if (at>=0) fail("Foreground covered at "+(at%image.getWidth()/3-16)+","+(at/image.getWidth()/3-12));
        }
    }

    private void check(Layout<Integer> layout, TextMeasure measure) {
        var scope = BuildScope.of(layout.theme(),288,Locale.ENGLISH,measure,
                t -> t instanceof Text.Literal l ? l.component() : Component.text("Label"));
        var drawing = Drawing.layout(layout,scope.locale(),measure,scope.resolve());
        int rows = layout.appearance()==Layout.Appearance.FULL ? 18 : Math.ceilDiv(drawing.height(),9);
        var hits = LayoutHits.of(drawing,rows,null);
        var page = new LayoutRenderer(fonts,sprites).compile(layout,drawing,hits,scope,Component.text("X"),s -> {});
        var raster = new Raster();
        int y = 0;
        for (var line : page.body().children()) {
            if (line.equals(Component.newline())) y+=9;
            else raster.line(line,y==0 ? 136 : 146,y);
        }
        raster.compare();
    }

    @Test void descendersOnButtonsAndTabs() {
        var node = Node.column(5,List.of(Controls.button(Text.plain("Buy gypsy apples"),1, com.ultikits.ultitools.ui.Tone.PRIMARY),
                Controls.tabs(List.of(Text.plain("Inventory"),Text.plain("Shop"),Text.plain("Bank")),1,i->i)));
        check(Layout.<Integer>builder(title).root(node).appearance(Layout.Appearance.FULL).build(),
                (TextMeasure.Curves)fonts::width);
    }

    @Test void allOffsetsSizesAndCornerRadii() {
        for (TextMeasure measure : List.<TextMeasure>of(fonts,(TextMeasure.Curves)fonts::width)) {
            for (int radius=1; radius<=81; radius++) {
                int side = Math.max(48,2*radius);
                var style = Style.builder().width(202).height(side).radius(radius).shadow(radius%2==0);
                if (radius%3==0) style.border(1);
                if (radius<=24 && radius%4==1) style.verticalGradient(0,0xffffff);
                else if (radius<=24 && radius%4==2) style.horizontalGradient(0,0xffffff);
                else style.fill(1);
                var canvas = Canvas.<Integer>builder(202,side).at(0,0,Node.box(style.build(),Node.space(0,0)));
                for (var size : FontSize.values()) {
                    int x = size.ordinal()*48, y = 2+radius%9;
                    canvas.at(x,y,Node.<Integer>text(Text.plain("j中汐gyp")).size(size).color(0).bold(radius%2==0).overflow(Node.Overflow.ELLIPSIS));
                }
                check(Layout.<Integer>builder(title).noTitle().appearance(Layout.Appearance.FULL).root(canvas.build()).build(),measure);
            }
        }
    }

    @Test void nativeAndTitle() {
        for (TextMeasure measure : List.<TextMeasure>of(fonts,(TextMeasure.Curves)fonts::width)) {
            var scope = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,measure,t -> Component.text("gypsy 中汐"));
            var renderer = new LayoutRenderer(fonts,sprites);
            var label = Node.<Integer>box(Style.builder().fill(1).padding(3).radius(7).build(),Node.text(title));
            var nativeInk = new Raster();
            nativeInk.line(renderer.control(label,scope),0,0);
            assertFalse(nativeInk.front.isEmpty());
            nativeInk.compare();
            var page = Layout.<Integer>builder(title).root(label).appearance(Layout.Appearance.FULL).build();
            var drawing = Drawing.layout(page,scope.locale(),measure,scope.resolve());
            var header = new Raster();
            header.line(renderer.compile(page,drawing,LayoutHits.of(drawing,18,null),scope,Component.text("X"),s -> {}).title(),151,0);
            assertTrue(header.front.isEmpty());
            check(page,measure);
            header.compare();
        }
    }

    @Test void noLaterRowPaintsAcrossForeground() {
        var names = List.of(title,Text.plain("Two"),Text.plain("Three"));
        var data = List.of(Chart.Entry.of(title,2,1),Chart.Entry.of(title,3,2));
        var date = java.time.LocalDate.of(2026,12,20);
        var cards = List.of(SelectCard.of(title,1).detail(title),SelectCard.of(title,2).selected(true));
        var style = Style.builder().padding(3).radius(4).fill(0xffffff).border(0).build();
        var nodes = new ArrayList<>(List.<Node<Integer>>of(
                Controls.button(title,1),Controls.button(title,1, com.ultikits.ultitools.ui.Tone.PRIMARY),Controls.tabs(names,1,i->i),
                Controls.radio(names,1,i->i),Controls.pages(2,9,i->i),Controls.stepper(title,2,1,5,i->i),
                Controls.quantityBar(title,2,1,5,i->i),Controls.toggle(title,true,b->1),Controls.checkbox(title,true,b->1),
                SelectCard.list(cards),PopupMenu.builder(title,cards).open(true).openAction(8).dismiss(title,9).build(),
                DatePicker.builder(date,d->1,d->2).selected(date).build(),StepBar.of(names,1),ProgressBar.of(0.4),
                BarChart.of(List.of(BarChart.Bar.of(title,42))),Chart.line(data),Chart.pie(data),Chart.ring(data),
                TreeList.of(List.of(TreeList.Entry.of("id",title,1,List.of())),Set.of(),"id",1,1),
                Table.of(List.of(Table.Column.weighted(title,1)),List.of(Table.Row.of(title,List.of(title),1,true)),title),
                Tooltip.of(title,title,Node.text(title)),new PixelArt<>(new int[][]{{1}},2,title),
                Spinner.of(title),Skeleton.of(title,16),
                Node.box(style,Node.row(4,Node.icon(new UiIcon.Item(Material.DIAMOND),16),Node.text(title))),
                Node.box(style,Node.icon(new UiIcon.Item(Material.DIAMOND),8)),
                Node.box(style,Node.icon(UiIcon.head(new UUID(0,1)),16)),
                Node.column(2,Collections.nCopies(5,Controls.button(title,1)))));
        for (int y=0; y<9; y++) {
            nodes.add(Canvas.<Integer>builder(96,48)
                    .at(0,0,Node.box(Style.builder().width(92).height(44).shadow(true).radius(8)
                            .verticalGradient(0,0xff0000).build(),Node.space(0,0)))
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
