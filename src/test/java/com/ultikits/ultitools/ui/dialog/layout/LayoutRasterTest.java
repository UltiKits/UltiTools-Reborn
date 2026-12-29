package com.ultikits.ultitools.ui.dialog.layout;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.UiIcon;
import org.bukkit.Material;
import org.mockbukkit.mockbukkit.MockBukkit;
import com.ultikits.ultitools.ui.layout.*;
import com.ultikits.ultitools.ui.layout.DrawCommand.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import javax.imageio.ImageIO;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

/** Decode the emitted translations, bitmap masks, advances and ascents in client paint order. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LayoutRasterTest {
    private static final int INK = 0xe05423;
    private static final int PAPER = 0xffffff;
    private static final int EDGE = 0x537591;
    private final Map<String, byte[]> files = new HashMap<>();
    private final Map<String, String> translations = new HashMap<>();
    private final Map<String, Map<Integer, Glyph>> fonts = new HashMap<>();
    private final LayoutSprites sprites = new LayoutSprites(s -> {
        s.registerAtlas("test/short.png",2,4,List.of("","","short"));
        s.registerAtlas("test/layers.png",2,24,List.of("","","badge"));
        s.registerObject("spinner",new LayoutSprites.ObjectTile(Key.key("minecraft:gui"),Key.key("test:spinner"),32));
    });
    private final Layout<Integer> layout = Layout.<Integer>builder(Text.plain("Page")).root(Node.text(Text.plain("X"))).build();
    private final BuildScope scope = new BuildScope(Theme.LIGHT,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("X"));

    LayoutRasterTest() {
        sprites.write(files, translations);
    }

    private record Glyph(int advance, BufferedImage image, int height, int ascent) {
        void paint(BufferedImage page, int left, int baseline, int color) {
            if (image == null) return;
            int width = image.getWidth()*height/image.getHeight();
            for (int y=0; y<height; y++) for (int x=0; x<width; x++) {
                int pixel = image.getRGB(x*image.getHeight()/height, y*image.getHeight()/height);
                if ((pixel >>> 24) >= 128) page.setRGB(left+x,baseline-ascent+y,color);
            }
        }
    }

    private Map<Integer,Glyph> font(String name) {
        var result = new HashMap<Integer,Glyph>();
        if (name.startsWith(LayoutSprites.BASE+"i")) {
            // The server references vanilla textures. Model stone as a completely opaque 16px square.
            var stone = sprites.item16("stone",1).orElseThrow();
            var mask = new BufferedImage(16,16,BufferedImage.TYPE_INT_RGB);
            int offset = Integer.parseInt(name.split("_")[1]);
            result.put(translations.get(stone.translationKey()).codePointAt(0),new Glyph(68,mask,16,7-offset));
            return result;
        }
        var json = files.get(LayoutSprites.ROOT+"font/"+name+".json");
        assertNotNull(json,name);
        for (var element : JsonParser.parseString(new String(json, UTF_8)).getAsJsonObject().getAsJsonArray("providers")) {
            var rule = element.getAsJsonObject();
            if (rule.has("advances")) rule.getAsJsonObject("advances").asMap().forEach((key,value) ->
                    result.put(key.codePointAt(0), new Glyph(Math.round(value.getAsFloat()*4),null,0,0)));
            else bitmap(result,rule);
        }
        return result;
    }

    private void bitmap(Map<Integer,Glyph> result, JsonObject rule) {
        var path = rule.get("file").getAsString().split(":");
        var png = files.get("assets/"+path[0]+"/textures/"+path[1]);
        BufferedImage image = assertDoesNotThrow(() -> ImageIO.read(new ByteArrayInputStream(png)));
        var chars = rule.getAsJsonArray("chars");
        int height = rule.get("height").getAsInt();
        int h = image.getHeight()/chars.size();
        for (int row=0; row<chars.size(); row++) {
            int[] codes = chars.get(row).getAsString().codePoints().toArray();
            int w = image.getWidth()/codes.length;
            for (int col=0; col<codes.length; col++) {
                if (codes[col]==0) continue;
                var cell = image.getSubimage(col*w,row*h,w,h);
                int right=0;
                for (int y=0; y<h; y++) for (int x=right; x<w; x++)
                    if ((cell.getRGB(x,y) >>> 24)!=0) right=x+1;
                result.put(codes[col],new Glyph(4*(1+Math.round(right*(float)height/h)),cell,height,rule.get("ascent").getAsInt()));
            }
        }
    }

    private BufferedImage render(List<DrawCommand> commands) {
        return render(commands,18,layout);
    }

    private BufferedImage render(List<DrawCommand> commands, int lines, Layout<Integer> model) {
        var drawing = new Drawing<Integer>(commands,List.of(),lines*9);
        var hits = LayoutHits.of(drawing,lines,null);
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        var result = renderer.compile(model,drawing,hits,scope,Component.text("X"),s -> { /* Size warnings are tested separately. */ });
        assertEquals(300,result.width());
        return raster(result.body(),hits.rows());
    }

    private BufferedImage raster(Component body, int rows) {
        var page = new BufferedImage(320,200,BufferedImage.TYPE_INT_RGB);
        // FocusableTextWidget draws its 1px outline before drawing the centered text.
        int height = rows*9+8;
        rectangle(page,10,6,300,1,PAPER);
        rectangle(page,10,6+height-1,300,1,PAPER);
        rectangle(page,10,6,1,height,PAPER);
        rectangle(page,309,6,1,height,PAPER);
        for (int row=0; row<rows; row++) {
            int center = row==0 ? 136 : 146;
            int x = (160-center)*4;
            for (var child : body.children().get(2*row).children()) {
                int color = child.color()==null ? PAPER : child.color().value();
                if (child instanceof TranslatableComponent t) {
                    var glyphs = fonts.computeIfAbsent(t.font().value(),this::font);
                    for (int cp : translations.get(t.key()).codePoints().toArray()) {
                        var glyph = glyphs.get(cp);
                        glyph.paint(page,x/4,row*9+17,color);
                        x += glyph.advance();
                    }
                } else if (child instanceof ObjectComponent) {
                    rectangle(page,x/4,row*9+9,8,8,color);
                    x += 32;
                } else {
                    // Use the full logical text cell as an ink mask to test every possible overlap.
                    var text = (TextComponent)child;
                    String[] parts = text.font().value().split("_");
                    int size = Integer.parseInt(parts[0].substring(parts[0].length()-1))+3;
                    var face = Arrays.stream(FontSize.values()).filter(f -> f.pixels()==size).findFirst().orElseThrow();
                    var run = LayoutFonts.INSTANCE.runs(text.content(),face,false,0).getFirst();
                    rectangle(page,x/4,row*9+14+Integer.parseInt(parts[1])-size/2,run.advance4()/4,size,color);
                    x += run.advance4();
                }
            }
            assertEquals((160+center)*4,x);
        }
        return page;
    }

    private void rectangle(BufferedImage page, int x, int y, int w, int h, int color) {
        for (int i=0; i<w; i++) for (int j=0; j<h; j++) page.setRGB(x+i,y+j,color);
    }

    private void assertPixels(List<DrawCommand> commands, int x, int y, int w, int h, int color) {
        var page = render(commands);
        for (int j=y; j<y+h; j++) for (int i=x; i<x+w; i++) {
            int actual = page.getRGB(i+16,j+10)&0xffffff;
            if (color != actual) fail("pixel "+i+","+j+" in "+commands+" expected "+color+" got "+actual);
        }
    }

    private Box fill(int x,int y,int w,int h,int color) {
        return new Box(new Rect(x,y,w,h),color,null,0,false);
    }

    @Test void panelOutlineCoversFocusWithTransparentCornersAndNoSeam() {
        for (var theme : List.of(Theme.LIGHT,Theme.DARK)) {
            var panel = Layout.<Integer>builder(layout.title()).root(layout.root()).theme(theme).build();
            for (int n=1; n<=18; n++) {
                // Real pages have at least two rows. Exercise the spare one-row mask separately.
                BufferedImage image;
                if (n==1) {
                    var row = new LayoutRow(sprites,136,false);
                    new LayoutRenderer(LayoutFonts.INSTANCE,sprites).plate(row,panel,n);
                    image = raster(Component.empty().append(row.finish()),n);
                } else image = render(List.of(),n,panel);
                int height = n*9+8;
                for (int y=0; y<height; y++) for (int x=0; x<320; x++) {
                    int side = Math.min(x,319-x)-6;
                    int edge = Math.min(y,height-1-y);
                    int expected = panelPixel(theme,side,edge);
                    int actual = image.getRGB(x,y+6)&0xffffff;
                    if (expected != actual) fail("rows="+n+" at "+x+","+y+" expected "+expected+" got "+actual);
                }
            }
        }
    }

    private static int panelPixel(Theme theme, int side, int edge) {
        int cut = switch (edge) { case 0 -> 4; case 1 -> 2; case 2,3 -> 1; default -> 0; };
        if (side < cut) return 0;
        if (edge == 0 || side == cut || edge == 1 && side == 3) return theme.border();
        return theme.background();
    }

    @Test void fullKeepsTheSquareFocusCover() {
        var full = Layout.<Integer>builder(layout.title()).root(layout.root()).appearance(Layout.Appearance.FULL).build();
        var image = render(List.of(),18,full);
        for (int y=6; y<176; y++) for (int x=0; x<320; x++)
            assertEquals(x>=10 && x<310 ? Theme.LIGHT.background() : 0,image.getRGB(x,y)&0xffffff);
    }

    @Test void leaveCoversTheEntireNativeFillButKeepsTheHoverRim() {
        var drawing = new Drawing<Integer>(List.of(),List.of(),18);
        var label = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(layout,drawing,
                LayoutHits.of(drawing,2,null),scope,Component.text("X"),s -> fail(s)).actions().getFirst().label();
        var page = new BufferedImage(108,20,BufferedImage.TYPE_INT_RGB);
        int x=54*4;
        for (var child : label.children()) {
            if (!(child instanceof TranslatableComponent t)) break;
            var face = fonts.computeIfAbsent(t.font().value(),this::font);
            for (int cp : translations.get(t.key()).codePoints().toArray()) {
                var glyph = face.get(cp);
                glyph.paint(page,x/4,13,Theme.LIGHT.accent());
                x+=glyph.advance();
            }
        }
        for (int j=0; j<20; j++) for (int i=0; i<108; i++)
            assertEquals(i==0 || j==0 || i==107 || j==19 ? 0 : Theme.LIGHT.accent(),page.getRGB(i,j)&0xffffff);
    }

    @Test void transparentTallSpriteKeepsItsInkAndBackground() {
        var commands = List.<DrawCommand>of(fill(0,5,30,30,PAPER),new Sprite("badge",new Rect(3,8,24,24),INK));
        assertPixels(commands,15,8,12,24,INK);
        assertPixels(commands,3,8,12,24,PAPER);
    }

    @Test void titleKeepsItsBottomRows() {
        assertPixels(List.of(fill(0,2,24,24,PAPER),new Line(List.of(new Run("中",INK,false)),2,12,FontSize.TITLE)),2,12,6,10,INK);
    }

    @Test void animationStaysInsideItsPhysicalRow() {
        assertPixels(List.of(fill(0,1,24,16,PAPER),new Sprite("spinner",new Rect(2,4,8,8),INK)),2,0,8,7,INK);
    }

    @Test void secondFriendRowHasEveryBorderPixel() {
        assertButton(36,100,102,43,PAPER,EDGE);
    }

    @Test void wearButtonHasEveryFillPixel() {
        assertButton(14,127,117,86,INK,INK);
    }

    private void assertButton(int outerY,int outerHeight,int y,int w,int fill,int border) {
        var commands = List.<DrawCommand>of(new Box(new Rect(0,outerY,106,outerHeight),PAPER,EDGE,3,false),
                new Box(new Rect(10,y,w,14),fill,border,3,false));
        var page = render(commands);
        for (int j=0; j<14; j++) for (int i=0; i<w; i++) {
            boolean side = i==0 || i==w-1;
            boolean end = j==0 || j==13;
            int expected = side && end ? PAPER : side || end ? border : fill;
            assertEquals(expected,page.getRGB(i+26,y+j+10)&0xffffff,"button "+w+" at "+i+","+j);
        }
    }

    @Test void badgeCoversTheUpperCornerOfTheHeadEvenAboveTheRowOrigin() {
        var commands = List.<DrawCommand>of(fill(0,0,30,32,EDGE),
                new Icon(UiIcon.head(UUID.randomUUID()),3,8,8),fill(8,8,4,4,INK));
        assertPixels(commands,3,8,5,8,PAPER);
        assertPixels(commands,8,8,4,4,INK);
    }

    @Test void quantityOverAnItemAndStandaloneItemOnTheLastRow() {
        MockBukkit.mock();
        try {
            var stone = UiIcon.item(Material.STONE);
            var commands = List.<DrawCommand>of(fill(0,0,32,162,EDGE),new Icon(stone,2,1,16),
                    new Line(List.of(new Run("2",INK,false)),10,4,FontSize.BODY),new Icon(stone,2,145,16));
            assertPixels(commands,2,1,8,16,PAPER);
            assertPixels(commands,10,4,3,8,INK);
            assertPixels(commands,2,145,16,16,PAPER);
        } finally {
            MockBukkit.unmock();
        }
    }

    @Test void textOverTallBitmapWithNestedFills() {
        var commands = List.<DrawCommand>of(fill(0,0,48,48,EDGE),fill(1,2,40,40,PAPER),
                new Sprite("badge",new Rect(3,8,24,24),INK),
                new Line(List.of(new Run("中",EDGE,false)),16,19,FontSize.BODY));
        assertPixels(commands,16,19,6,8,EDGE);
        assertPixels(commands,15,27,12,5,INK);
    }

    @Test void popupAndDialogCoverUnderlyingContentUpToTheRoundedCorners() {
        for (int height : List.of(38,104)) {
            var commands = List.<DrawCommand>of(fill(0,0,80,150,PAPER),
                    new Sprite("solid/64x64",new Rect(4,10,64,64),INK),
                    new Line(List.of(new Run("中",INK,false)),25,28,FontSize.BODY),
                    new Icon(UiIcon.head(UUID.randomUUID()),30,35,8),
                    new Box(new Rect(4,10,64,height),EDGE,null,3,true));
            assertPixels(commands,5,10,62,height,EDGE);
            assertPixels(commands,4,11,64,height-2,EDGE);
            assertPixels(commands,4,10,1,1,INK);
        }
    }

    @Test void overlappingShadowsAtTheLowerMarginKeepTheirLastPixel() {
        var commands = List.<DrawCommand>of(new Box(new Rect(0,0,180,162),PAPER,null,3,true),
                new Box(new Rect(0,0,180,162),EDGE,null,0,true),
                fill(0,138,128,16,PAPER),fill(0,123,128,16,PAPER),
                new Sprite("solid/128x128",new Rect(0,0,128,128),INK));
        assertPixels(commands,0,0,128,128,INK);
        assertPixels(commands,1,162,180,1,0x324059);
    }

    @Test void randomNestedBoxesAndTallForeground() {
        var random = new Random(2280);
        for (int trial=0; trial<80; trial++) {
            int h = 1 << random.nextInt(3,8);
            int y = random.nextInt(4,157-h);
            var commands = List.<DrawCommand>of(fill(0,y-4,h+8,h+8,PAPER),fill(2,y-2,h+4,h+4,EDGE),
                    new Sprite("solid/"+h+"x"+h,new Rect(4,y,h,h),INK));
            var page = render(commands);
            for (int j=0; j<h+8; j++) for (int i=0; i<h+8; i++) {
                int distance = Math.min(Math.min(i,j),h+7-Math.max(i,j));
                int expected = distance<2 ? PAPER : distance<4 ? EDGE : INK;
                int actual = page.getRGB(16+i,10+y-4+j)&0xffffff;
                if (expected!=actual) fail("trial "+trial+" at "+i+","+j+" in "+commands);
            }
        }
    }

    @Test void everyRoundedOutlineContainsItsEntireFourConnectedBoundary() {
        for (int radius=1; radius<=12; radius++) {
            var page = render(List.of(new Box(new Rect(0,0,60,40),PAPER,EDGE,radius,false)));
            for (int y=0; y<40; y++) for (int x=0; x<60; x++) {
                int depth = Math.min(y,39-y);
                int d = Math.min(x,59-x);
                int pad = LayoutPaint.pad(radius,depth);
                if (d<pad) continue;
                boolean edge = depth==0 || d==pad || d<LayoutPaint.pad(radius,depth-1);
                assertEquals(edge ? EDGE : PAPER,page.getRGB(16+x,10+y)&0xffffff,radius+" at "+x+","+y);
            }
        }
    }

    @Test void shortAtlasAndSolidFollowTheirRectsAtEveryRowRemainder() {
        for (int y=18; y<27; y++) {
            var commands = List.<DrawCommand>of(fill(0,y-1,20,6,PAPER),
                    new Sprite("solid/4x4",new Rect(1,y,4,4),EDGE),
                    new Sprite("short",new Rect(1,y,4,4),INK),
                    fill(4,y,1,4,PAPER), LayoutHitsTest.hit(1,y,4,4,0,"short"));
            var drawing = new Drawing<>(commands,List.of(1),36);
            var hits = LayoutHits.of(drawing,4,null);
            assertEquals(List.of(new Rect(1,y,4,4)),hits.positions().get("short"));
            var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(layout,drawing,hits,scope,
                    Component.text("X"),s -> fail(s));
            var image = raster(page.body(),4);
            for (int j=0; j<4; j++) for (int i=0; i<4; i++)
                assertEquals(new int[]{EDGE,EDGE,INK,PAPER}[i],image.getRGB(17+i,10+y+j)&0xffffff);
            var row = page.body().children().get(2*((y-3)/9));
            assertTrue(row.children().stream().anyMatch(c -> c.clickEvent()!=null));
        }
    }

    @Test void topSpriteUsesOnlySparePixelsAndKeepsThePageHeight() {
        var sprite = new Sprite("short",new Rect(0,0,4,4),INK);
        for (int h : List.of(15,16,159,160,162)) {
            var target = LayoutHitsTest.hit(0,0,4,8,0,"top");
            var drawing = new Drawing<>(List.of(sprite,fill(5,h-1,1,1,EDGE),target),List.of(1),h);
            var hits = LayoutHits.of(drawing,2,null,sprites);
            assertEquals(Math.ceilDiv(h,9),hits.rows());
            var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
            if (h==15 || h==159) {
                assertEquals(3,hits.shift());
                var page = renderer.compile(layout,drawing,hits,scope,Component.text("X"),s -> fail(s));
                var image = raster(page.body(),hits.rows());
                var click = sprites.tile("click/2x8",3);
                assertTrue(page.body().children().getFirst().children().stream().anyMatch(c ->
                        c instanceof TranslatableComponent t && t.clickEvent()!=null &&
                        t.key().equals(click.translationKey()) && click.font().equals(t.font())));
                assertEquals(INK,image.getRGB(18,13)&0xffffff);
                assertEquals(EDGE,image.getRGB(21,10+h+2)&0xffffff);
            } else {
                assertEquals(0,hits.shift());
                assertEquals("offset",assertThrows(LayoutRenderer.Failure.class,() ->
                        renderer.compile(layout,drawing,hits,scope,Component.text("X"),s -> fail(s))).kind());
            }
        }
    }

    @Test void topSpriteRespectsIconAlignmentAndLeavesOtherPagesUntouched() {
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        var top = new Sprite("short",new Rect(0,0,4,4),INK);
        for (int y : List.of(5,8)) {
            var head = new Icon(UiIcon.head(UUID.randomUUID()),20,y,8);
            var original = new Drawing<Integer>(List.of(head),List.of(),18);
            var hits = LayoutHits.of(original,3,null);
            assertEquals(8-y,hits.shift());
            var expected = new LayoutHits(Map.of(),Map.of(),Map.of(),Map.of(),Set.of(),3,8-y);
            var json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson();
            assertEquals(json.serialize(renderer.compile(layout,original,expected,scope,Component.text("X"),s -> fail(s)).body()),
                    json.serialize(renderer.compile(layout,original,hits,scope,Component.text("X"),s -> fail(s)).body()));
            var drawing = new Drawing<Integer>(List.of(top,head),List.of(),19);
            var both = LayoutHits.of(drawing,3,null,sprites);
            assertEquals(hits.shift(),both.shift());
            if (y==5) renderer.compile(layout,drawing,both,scope,Component.text("X"),s -> fail(s));
            else assertEquals("offset",assertThrows(LayoutRenderer.Failure.class,() ->
                    renderer.compile(layout,drawing,both,scope,Component.text("X"),s -> fail(s))).kind());
        }
    }

    @Test void topShiftKeepsItemPixelsAligned() {
        MockBukkit.mock();
        try {
            var item = new Icon(UiIcon.item(Material.STONE),20,1,16);
            var top = new Sprite("solid/4x2",new Rect(0,0,4,2),INK);
            var drawing = new Drawing<Integer>(List.of(top,item),List.of(),21);
            var hits = LayoutHits.of(drawing,3,null);
            // Offset 5 would move the item off center. The next exact offset fits.
            assertEquals(6,hits.shift());
            var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(layout,drawing,hits,scope,
                    Component.text("X"),s -> fail(s));
            var image = raster(page.body(),3);
            assertEquals(PAPER,image.getRGB(36,17)&0xffffff);
            assertNotEquals(PAPER,image.getRGB(36,16)&0xffffff);
        } finally {
            MockBukkit.unmock();
        }
    }
}
