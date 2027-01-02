package com.ultikits.ultitools.ui.dialog.layout;

import com.ultikits.ultitools.compat.NeedsSprites;
import com.ultikits.ultitools.stub.ObjectTexts;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.ChoiceInput;
import com.ultikits.ultitools.ui.ChoiceOption;
import com.ultikits.ultitools.ui.Form;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.SliderInput;
import com.ultikits.ultitools.ui.TextInput;
import com.ultikits.ultitools.ui.ToggleInput;
import com.ultikits.ultitools.ui.UiIcon;
import com.ultikits.ultitools.ui.dialog.ButtonRole;
import com.ultikits.ultitools.ui.dialog.panel.MessageButtons;
import com.ultikits.ultitools.ui.dialog.panel.PanelLayout;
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
import org.junit.jupiter.api.BeforeAll;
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
    private LayoutRasterTest messageRaster;
    private LayoutSprites sprites;
    private final Layout<Integer> layout = Layout.<Integer>builder(Text.plain("Page")).root(Node.text(Text.plain("X"))).build();
    private final BuildScope scope = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("X"));

    @BeforeAll void loadSprites() {
        useSprites(new LayoutSprites(s -> {
            s.registerAtlas("test/short.png",2,4,List.of("","","short"));
            s.registerAtlas("test/layers.png",2,24,List.of("","","badge"));
            s.registerObject("spinner",new LayoutSprites.ObjectTile(Key.key("minecraft:gui"),Key.key("test:spinner"),32));
        }));
        messageRaster = new LayoutRasterTest();
        messageRaster.useSprites(LayoutSprites.INSTANCE);
    }

    private void useSprites(LayoutSprites sprites) {
        this.sprites = sprites;
        sprites.write(files, translations);
    }

    private record Glyph(int advance, BufferedImage image, int height, int ascent) {
        void paint(BufferedImage page, int left, int baseline, int color) {
            paint(page,left,baseline,color,1);
        }
        void paint(BufferedImage page, int left, int baseline, int color, int scale) {
            if (image == null) return;
            int width = image.getWidth()*height/image.getHeight();
            for (int y=0; y<height; y++) for (int x=0; x<width; x++) {
                int pixel = image.getRGB(x*image.getHeight()/height, y*image.getHeight()/height);
                if ((pixel >>> 24) >= 128)
                    for (int j=0;j<scale;j++) for (int i=0;i<scale;i++)
                        page.setRGB((left+x)*scale+i,(baseline-ascent+y)*scale+j,faceColor(pixel,color));
            }
        }
    }

    // Composite the tinted face mask over the black native button rim.
    private static int faceColor(int pixel, int color) {
        int alpha = pixel >>> 24;
        if (alpha != 225) return color;
        int tint = pixel & 255;
        return LayoutPaint.blend(0,color,tint * alpha / 255,255);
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
        var page = new BufferedImage(320,620,BufferedImage.TYPE_INT_RGB);
        // FocusableTextWidget draws its 1px outline before drawing the centered text.
        int height = rows*9+8;
        rectangle(page,10,6,300,1,PAPER);
        rectangle(page,10,6+height-1,300,1,PAPER);
        rectangle(page,10,6,1,height,PAPER);
        rectangle(page,309,6,1,height,PAPER);
        for (int row=0; row<rows; row++) {
            var start = (TranslatableComponent)body.children().get(2*row).children().getFirst();
            int center = start.key().equals(sprites.move4(136*4).getFirst().translationKey()) ? 136 : 146;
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
                } else if (ObjectTexts.isObject(child)) {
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
                assertTrue(x-(160-center)*4 <= 292*4, "Line would wrap");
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

    private BufferedImage styled(Style style, int w, int h) {
        var commands = Drawing.record(Node.box(style, Node.space(w,h)),scope,162).commands();
        return render(commands);
    }

    private int rgb(BufferedImage page, int x, int y) {
        return page.getRGB(16+x,10+y)&0xffffff;
    }

    @Test void styledBoundsAndIndependentCorners() {
        var style = Style.builder().fill(INK).minWidth(32).maxWidth(32).minHeight(24).maxHeight(24)
                .marginLeft(5).marginTop(6).marginBottom(3).marginRight(4)
                .paddingTop(1).paddingLeft(3).paddingBottom(2).paddingRight(4)
                .topLeftRadius(0).topRightRadius(4).bottomLeftRadius(8).bottomRightRadius(12)
                .border(EDGE).borderWidth(3).build();
        var page = styled(style, 1, 1);
        for (int y=0; y<24; y++) for (int x=0; x<32; x++) {
            int radius = y<12 ? (x<16 ? 0 : 4) : (x<16 ? 8 : 12);
            int dy = Math.min(y,23-y), dx = Math.min(x,31-x);
            int inset = LayoutPaint.pad(radius,dy);
            int actual = rgb(page,5+x,6+y);
            if (dx<inset) assertEquals(Theme.LIGHT.background(),actual);
            else if (dx<inset+3 || dy<3) assertEquals(EDGE,actual);
            else if (dx>=12) assertEquals(INK,actual);
        }
        assertEquals(Theme.LIGHT.background(),rgb(page,4,6));
        assertEquals(Theme.LIGHT.background(),rgb(page,37,6));
        var padded = Drawing.record(Node.box(style, Node.box(Style.builder().fill(0).build(),
                Node.space(25,21))),scope,162);
        var inner = render(padded.commands());
        assertEquals(0,rgb(inner,8,7));
        assertEquals(0,rgb(inner,32,27));
        assertEquals(EDGE,rgb(inner,8,28));
        assertEquals(EDGE,rgb(inner,7,7));
    }

    @Test void offsetsAndGradientsKeepTheirDirectionAndEndpoints() {
        var b = Style.builder().margin(5).shadowColor(EDGE).shadowOffsetX(-3).shadowOffsetY(2);
        var horizontal = styled(b.horizontalGradient(0x00ff00,0xff00ff).build(),9,9);
        var vertical = styled(b.verticalGradient(0x00ff00,0xff00ff).build(),9,9);
        for (int i=5; i<14; i++) {
            assertEquals(0x00ff00,rgb(horizontal,5,i));
            assertEquals(0xff00ff,rgb(horizontal,13,i));
            assertEquals(0x808080,rgb(horizontal,9,i));
            assertEquals(0x00ff00,rgb(vertical,i,5));
            assertEquals(0xff00ff,rgb(vertical,i,13));
            assertEquals(0x808080,rgb(vertical,i,9));
        }
        assertEquals(EDGE,rgb(horizontal,2,7));
        assertEquals(EDGE,rgb(vertical,10,15));
        assertEquals(Theme.LIGHT.background(),rgb(vertical,11,15));
        assertEquals(Theme.LIGHT.background(),rgb(horizontal,2,6));
        var clipped = styled(b.margin(0).shadowOffsetY(-3).build(),288,162);
        assertEquals(0x00ff00,rgb(clipped,0,0));
        assertEquals(0xff00ff,rgb(clipped,287,161));
    }

    @Test void gradientsLeaveExactlyTheSameOutlineAsASolidFill() {
        for (int stroke : List.of(0,1,3,12,Integer.MAX_VALUE)) {
            var b = Style.builder().topLeftRadius(11).topRightRadius(3).bottomRightRadius(0)
                    .bottomLeftRadius(7).border(EDGE).borderWidth(stroke);
            var solid = styled(b.fill(INK).build(),33,23);
            var down = styled(b.verticalGradient(0,0x00ff00).build(),33,23);
            var across = styled(b.horizontalGradient(0,0x00ff00).build(),33,23);
            for (int y=0; y<23; y++) for (int x=0; x<33; x++) {
                int color = rgb(solid,x,y);
                assertEquals(color==INK ? (255*y+11)/22*256 : color,rgb(down,x,y));
                assertEquals(color==INK ? (255*x+16)/32*256 : color,rgb(across,x,y));
            }
        }
    }

    @Test void onlyOpaqueCornersHideEarlierInk() {
        var cover = new Box(new Rect(0,7,24,24),Style.builder().fill(PAPER).topRightRadius(12).build());
        var marker = new Rect(23,7,1,1);
        assertFalse(LayoutPaint.covers(cover,marker));
        assertTrue(LayoutPaint.covers(cover,new Rect(0,7,1,1)));
        var page = render(List.of(new Sprite("solid/1x1",marker,INK),cover));
        assertEquals(INK,rgb(page,23,7));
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

    @Test void fadeLeavesTenPixelsOfThemedPanelOnEitherSide() {
        var assets = new HashMap<String,byte[]>();
        LayoutSprites.INSTANCE.write(assets,new TreeMap<>());
        for (int rows=2; rows<=17; rows++) {
            String path = LayoutSprites.ROOT+"items/"+LayoutSprites.BASE+"veil"+rows+".json";
            var frames = JsonParser.parseString(new String(assets.get(path),UTF_8))
                    .getAsJsonObject().getAsJsonObject("model").getAsJsonArray("entries");
            for (var frame : frames) {
                var matrix = frame.getAsJsonObject().getAsJsonObject("model").getAsJsonArray("transformation");
                // The centered 1px item starts one pixel left of the raster midpoint.
                double left = 159 + 16 * matrix.get(3).getAsDouble();
                double right = left + 16 * matrix.get(0).getAsDouble();
                assertEquals(10, left - 6);
                assertEquals(10, 314 - right);
            }
            for (var theme : List.of(Theme.LIGHT,Theme.DARK)) {
                var panel = Layout.<Integer>builder(layout.title()).root(layout.root()).theme(theme).build();
                var image = render(List.of(),rows,panel);
                for (int y=10; y<10+rows*9; y++) for (int i=0; i<10; i++) {
                    int expected = i==0 ? theme.border() : theme.background();
                    assertEquals(expected,image.getRGB(6+i,y)&0xffffff);
                    assertEquals(expected,image.getRGB(313-i,y)&0xffffff);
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

    // Baseline from 339d6e41. Cover every sequence of native field heights that fit the
    // original canvas, including the gap to Submit, the last button and the bottom shadow.
    @Test void shortFormPixelsMatchTheOriginalCanvas() throws Exception {
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        shortFormPixels(digest,"",18);
        assertEquals("516e90015f5f8fed81bff987510a1c237bddd2cb0fcf041d81fea2f92fd8c168",HexFormat.of().formatHex(digest.digest()));
    }

    private void shortFormPixels(java.security.MessageDigest digest, String fields, int height) {
        for (int lines : List.of(0,1,3,6)) {
            int next = height + switch (lines) { case 0 -> 30; case 1 -> 43; case 3 -> 61; default -> 79; };
            if (next <= 162) shortFormPixels(digest,fields+lines,next);
        }
        if (fields.isEmpty()) return;
        for (var theme : List.of(Theme.LIGHT,Theme.DARK)) for (int plate=0;plate<3;plate++) {
            var pixels = formPixels(fields,theme,plate);
            var buffer = java.nio.ByteBuffer.allocate(pixels.length*4);
            buffer.asIntBuffer().put(pixels);
            digest.update(buffer.array());
        }
    }

    @Test void tallFormsKeepTheSameBottomPixels() {
        for (var theme : List.of(Theme.LIGHT,Theme.DARK)) for (int plate=0;plate<3;plate++) {
            int[] shortForm = formPixels("6",theme,plate);
            int[] tallForm = formPixels("666666",theme,plate);
            int size = (10+20+(plate==0 ? 0 : 44)+4)*320;
            assertArrayEquals(Arrays.copyOfRange(shortForm,shortForm.length-size,shortForm.length),
                    Arrays.copyOfRange(tallForm,tallForm.length-size,tallForm.length),"plate "+plate);
        }
    }

    private int[] formPixels(String fields, Theme theme, int plate) {
        var form = Form.builder(layout.title());
        for (int i=0;i<fields.length();i++) {
            int lines = fields.charAt(i)-'0';
            form.input(lines==0 ? SliderInput.builder("s"+i,layout.title(),1,10).build()
                    : TextInput.builder("t"+i,layout.title()).maxLength(2).maxLines(lines).build());
        }
        var builder = FormPage.of(form.build(),ignored -> 1).theme(theme);
        if (plate>0) builder.below("add",Controls.button(layout.title(),2)).below("reset",Controls.button(layout.title(),3));
        if (plate==2) builder.style(LayoutPart.PLATE,(s,ignored) -> s.fill(INK).border(EDGE).borderWidth(2).radius(6).shadow(true));
        var panel = builder.build();
        var local = BuildScope.of(theme,288,Locale.ENGLISH,LayoutFonts.INSTANCE,ignored -> Component.text("X"));
        var drawing = Drawing.layout(panel,local.locale(),local.measure(),local.resolve());
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        var page = renderer.compile(panel,drawing,LayoutHits.of(drawing,2,null),local,Component.text("Leave"),ignored -> {});
        var image = raster(page.body(),2);
        int top = drawing.height()+18;
        var buttons = new ArrayList<Component>();
        buttons.add(page.actions().getFirst().label());
        for (var node : ((FormPage<Integer>)panel.root()).controls().values())
            buttons.add(renderer.control(node,local,new ArrayList<>()));
        for (int i=0;i<buttons.size();i++) {
            int width = i==0 ? 108 : 278;
            rectangle(image,160-width/2,top+6+22*i,width,20,PAPER);
            rectangle(image,161-width/2,top+7+22*i,width-2,18,INK);
            paintSubmit(image,buttons.get(i),top+22*i);
        }
        return image.getRGB(0,6,320,top+20+22*(buttons.size()-1)+4,null,0,320);
    }

    @Test void scrollingPlateAndFieldsCoverEveryRowThroughTheLastGap() {
        for (int lines : List.of(0,1,2,6)) {
            var builder = Form.builder(layout.title());
            for (int i=0;i<(lines==0 ? 16 : 6); i++) {
                String key = "f"+i;
                builder.input(lines==0 ? SliderInput.builder(key,layout.title(),1,10).build()
                        : TextInput.builder(key,layout.title()).maxLines(lines).build());
            }
            var panel = FormPage.of(builder.build(),r -> 1).header(Node.text(layout.title()),19)
                    .style(LayoutPart.PLATE,(s,ignored) -> s.fill(INK).border(EDGE).radius(6).shadow(true))
                    .below("add",Controls.button(layout.title(),2)).build();
            var drawing = Drawing.layout(panel,scope.locale(),scope.measure(),scope.resolve());
            var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(panel,drawing,
                    LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),ignored -> {});
            var image = raster(page.body(),4);
            for (int y=20;y<drawing.height()+18;y++) {
                assertEquals(EDGE,image.getRGB(6,6+y)&0xffffff,"edge "+y);
                assertEquals(INK,image.getRGB(14,6+y)&0xffffff,"fill "+y);
            }
            for (var command : drawing.commands()) if (command instanceof NativeControl c) {
                var r = c.rect();
                int start = 14+r.y();
                for (int y=start+(lines==0 ? 0 : 13);y<start+r.height();y++)
                    assertEquals(lines==0 ? 0xb8d6f7 : PAPER,image.getRGB(160,y)&0xffffff,"field "+y);
            }
            com.ultikits.ultitools.ui.dialog.DialogBackend.checkFormLayout(panel,drawing,scope);
        }
    }

    @Test void theBoxOfALongFormLooksTheSameWithAndWithoutTheNextWidget() {
        for (int width : List.of(106,194,282)) for (int lines : List.of(1,3,5)) for (int radius : List.of(0,1,4,7,8)) {
            var text = TextInput.builder("note",layout.title()).maxLines(lines).build();
            var panel = FormPage.of(Form.builder(layout.title()).input(text).build(),r -> 1)
                    .style(text,FormPart.INPUT,(s,state) -> s.width(width).fill(INK).border(EDGE).radius(radius)).build();
            var page = ((FormPage<Integer>)panel.root()).onSheet();
            int height = FormPage.boxHeight(lines);
            // A little narrower than the module's width. The shader knows these fields by their width.
            int drawn = page.width(0);
            assertTrue(drawn<width && drawn>=width-4);
            var box = new Rect(160-drawn/2,25,drawn,height);
            var image = new BufferedImage(460,160,BufferedImage.TYPE_INT_RGB);
            rectangle(image,0,0,460,160,Theme.LIGHT.background());
            var label = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).fieldBackground(page,0,Theme.LIGHT,height);
            assertEquals(3,label.children().size());
            paintSubmit(image,Component.text().append(label.children().get(1)).build(),0);
            String name = width+" wide, "+lines+" lines, radius "+radius;
            outline(image,1,box,EDGE,radius);
            assertEquals(INK,rgbAt(image,160,25+height/2),name);
            assertEquals(Theme.LIGHT.background(),rgbAt(image,box.x()-1,40),name);
            assertEquals(Theme.LIGHT.background(),rgbAt(image,box.x()+box.width(),40),name);
            assertEquals(Theme.LIGHT.background(),rgbAt(image,160,24),name);
            assertEquals(Theme.LIGHT.background(),rgbAt(image,160,25+height),name);
            int[] before = image.getRGB(box.x(),box.y(),box.width(),height,null,0,box.width());
            // The next caption starts ten pixels below the box.
            var skin = new ControlSkin(Theme.LIGHT);
            skin.previousText(30+height-20,0,page,0,height);
            paintSubmit(image,skin.finish(),25+height+10-12);
            assertArrayEquals(before,image.getRGB(box.x(),box.y(),box.width(),height,null,0,box.width()),name);
            // The caption starts at the left edge of the field and takes no space.
            assertEquals(ControlSkin.move(drawn/2),label.children().getFirst());
            assertEquals(ControlSkin.move(-drawn/2),label.children().getLast());
        }
    }

    /** The bitmaps of a plate edge: eight pixels, with up to four of them cut at the left or the right end. */
    private void rim(BufferedImage image, int left, int top, String text, int color, int scale) {
        int x = 0;
        for (char c : text.toCharArray()) {
            if (c>=0xeb00) x += c-0xec00;
            else if (c>=0xe700) x += (c-0xe800)*4096;
            else {
                int cell = (c-0xe000)%9;
                int start = left+Math.round(x/4096f)+(cell>4 ? 0 : cell);
                rectangle(image,start*scale,(top+(c-0xe000)/9-9)*scale,(cell>4 ? 12-cell : 8-cell)*scale,scale,color);
                x += (cell>4 ? 13-cell : 9)*4096;
            }
        }
        assertEquals(0,x);
    }

    private static int rgbAt(BufferedImage image,int x,int y) { return image.getRGB(x,y)&0xffffff; }

    @Test void theTitleOfALongFormDrawsAPlateBehindTheWholeWindow() {
        var form = Form.builder(layout.title()).input(TextInput.builder("note",layout.title()).build()).build();
        var page = FormPage.of(form,r -> 1).build();
        var panel = page.toBuilder().root(((FormPage<Integer>)page.root()).onSheet()).build();
        var drawing = Drawing.layout(panel,scope.locale(),scope.measure(),scope.resolve());
        var title = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).onSheet()
                .compile(panel,drawing,LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),s -> fail(s)).title();
        var image = new BufferedImage(700,1090,BufferedImage.TYPE_INT_RGB);
        rectangle(image,0,0,700,1090,INK);
        paintSubmit(image,Component.text().append(title.children().getFirst()).build(),1);
        // Between the scroll bar, 154 to 160 pixels from the center, and the outline is one pixel.
        int left = 0;
        while (rgbAt(image,left,0)==INK) left++;
        for (int y=0;y<1080;y++) {
            assertEquals(INK,rgbAt(image,left-1,y));
            assertEquals(Theme.LIGHT.border(),rgbAt(image,left,y),"left "+y);
            assertEquals(Theme.LIGHT.border(),rgbAt(image,left+323,y),"right "+y);
            assertEquals(INK,rgbAt(image,left+324,y));
            for (int x=left+1;x<left+323;x++)
                assertEquals(y==32 ? Theme.LIGHT.border() : Theme.LIGHT.background(),rgbAt(image,x,y),x+","+y);
        }
    }

    @Test void fieldBackingFollowsNativeCoordinates() throws IOException {
        for (int width : List.of(106,194,282)) {
            var text = TextInput.builder("note",layout.title()).build();
            var slider = SliderInput.builder("slider",layout.title(),1,10).build();
            int track = width == 106 ? 110 : width == 194 ? 178 : 266;
            var form = Form.builder(layout.title()).input(text).input(slider).build();
            var panel = FormPage.of(form,r -> 1).style(text,FormPart.INPUT,(s,ignored) -> s.width(width).fill(INK))
                    .style(slider,FormPart.TRACK,(s,ignored) -> s.width(track).fill(EDGE)).build();
            var drawing = Drawing.layout(panel,scope.locale(),scope.measure(),scope.resolve());
            var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(panel,drawing,
                    LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),s -> fail(s));
            var image = raster(page.body(),2);
            for (int x=1-width/2;x<width/2-1;x++) assertEquals(INK,image.getRGB(160+x,65)&0xffffff);
            for (int x=1-track/2;x<track/2-1;x++) assertEquals(EDGE,image.getRGB(160+x,95)&0xffffff);
        }
    }

    @Test void automaticFieldColorsStayReadable() {
        var ordinary = com.ultikits.ultitools.ui.dialog.panel.PanelTheme.read(Map.of(),s -> fail(s)).formTheme();
        var themes = List.of(ordinary,Theme.LIGHT,Theme.DARK,
                Theme.LIGHT.toBuilder().text(0xfffaf8).background(0xffeeee).accent(0xffffff).build(),
                Theme.DARK.toBuilder().text(0x161616).background(0x111111).accent(0).build(),
                Theme.LIGHT.toBuilder().text(0x00ff00).accent(0xffff00).build());
        for (var theme : themes) for (int width : List.of(110,178,266)) {
            var text = TextInput.builder("note",layout.title()).build();
            var slider = SliderInput.builder("qty",layout.title(),1,10).build();
            var form = Form.builder(layout.title()).input(text).input(slider).build();
            var panel = FormPage.of(form,r -> 1).theme(theme).style(slider,FormPart.TRACK,(s,ignored) -> s.width(width)).build();
            var local = BuildScope.of(theme,288,Locale.ENGLISH,LayoutFonts.INSTANCE,scope.resolve());
            var drawing = Drawing.layout(panel,local.locale(),local.measure(),local.resolve());
            var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(panel,drawing,
                    LayoutHits.of(drawing,2,null),local,Component.text("Leave"),s -> fail(s));
            var image = raster(page.body(),2);
            int digits = image.getRGB(width == 110 ? 266 : 160,95)&0xffffff;
            assertContrast(0xffffff,digits);
            var track = drawing.commands().stream().filter(NativeControl.class::isInstance)
                    .map(NativeControl.class::cast).filter(c -> c.input() instanceof SliderInput).findFirst().orElseThrow().rect();
            outline(image,1,new Rect(160-width/2,14+track.y(),width,20),image.getRGB(160,95)&0xffffff,0);
            if (width==110) outline(image,1,new Rect(238,16+track.y(),56,16),digits,0);
            int[] inks = {0x132238,0,0x0c443a,0x552041,0xffffff,0xd5e8ff,0xb8fada,0xffe1b8};
            int band = ((FormPage<?>)panel.root()).band(theme);
            assertContrast(inks[band/4],image.getRGB(160,65)&0xffffff);
        }
    }

    private static void assertContrast(int foreground, int background) {
        double a = luminance(foreground), b = luminance(background);
        double ratio = (Math.max(a,b)+.05)/(Math.min(a,b)+.05);
        assertTrue(ratio>=4.5,"#%06x on #%06x: %.2f".formatted(foreground,background,ratio));
    }

    private static double luminance(int color) {
        return .2126*linear(color>>16)+.7152*linear(color>>8)+.0722*linear(color);
    }

    private static double linear(int channel) {
        double value = (channel&255)/255.0;
        return value<=.04045 ? value/12.92 : Math.pow((value+.055)/1.055,2.4);
    }

    @Test void multilineCountDoesNotEraseSliderValue() {
        for (int lines : List.of(3,5)) for (int width : List.of(106,194,282)) {
            var note = TextInput.builder("note",layout.title()).maxLength(2).maxLines(lines).build();
            var qty = SliderInput.builder("qty",layout.title(),1,10).build();
            var form = Form.builder(layout.title()).input(note).input(qty).build();
            var panel = FormPage.of(form,r -> 1).style(note,FormPart.INPUT,(s,ignored) -> s.width(width)).build();
            var drawing = Drawing.layout(panel,scope.locale(),scope.measure(),scope.resolve());
            var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(panel,drawing,
                    LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),s -> fail(s));
            var image = raster(page.body(),2);
            int height = FormPage.boxHeight(lines);
            var skin = new ControlSkin(panel.theme());
            skin.previousText(height+46,0,(FormPage<?>)panel.root(),0,height);
            paintSubmit(image,skin.finish(),55+height+40-6);
            for (int y=67+height; y<83+height; y++) for (int x=238; x<294; x++)
                assertEquals(0x243651,image.getRGB(x,y)&0xffffff,lines+" lines width "+width+" at "+x+","+y);
        }
    }

    @Test void oversizedSubmitReportsAvailableHeight() {
        var error = assertThrows(IllegalArgumentException.class,() -> customFace(1,face(108,20)));
        assertTrue(error.getMessage().contains("SUBMIT"));
        assertTrue(error.getMessage().contains("height 20, available 15"),error.getMessage());
    }

    private Node<Integer> face(int width,int height) {
        return Node.box(Style.builder().width(width).height(height).radius(4).fill(INK).border(EDGE).build(),
                Node.align(Node.Alignment.CENTER,Node.Alignment.CENTER,Node.text(Text.plain("Save"))));
    }

    private BufferedImage customFace(int scale,Node<Integer> submit) {
        var field = TextInput.builder("note",layout.title()).build();
        var form = Form.builder(layout.title()).input(field).build();
        var panel = FormPage.of(form,r -> 1).render(FormPart.SUBMIT,ignored -> submit).render(LayoutPart.LEAVE,ignored -> face(108,20)).build();
        var local = BuildScope.of(panel.theme(),288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("Save"));
        var drawing = Drawing.layout(panel,local.locale(),local.measure(),local.resolve());
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        var page = renderer.compile(panel,drawing,LayoutHits.of(drawing,2,null),local,Component.text("Leave"),s -> fail(s));
        var image = new BufferedImage(320*scale,180*scale,BufferedImage.TYPE_INT_RGB);
        paintSubmit(image,page.actions().getFirst().label(),79,scale);
        paintSubmit(image,page.exit().label(),139,scale);
        // Toggle states and choices share this native face under the custom content.
        var skin = new ControlSkin(local.theme());
        skin.face();
        paintSubmit(image,skin.finish().append(renderer.control(face(278,20),local)),0,scale);
        paintSubmit(image,renderer.control(Node.target(layout.title(), 2, face(278,15)),local,new ArrayList<>()),30,scale);
        return image;
    }

    @Test void plainSubmitLabelIsCenteredOnPanelColor() {
        var image = customFace(1,Node.text(Text.plain("Save")));
        int left=108, right=-1, first=15, last=-1;
        for (int y=0;y<15;y++) for (int x=0;x<108;x++) {
            int color = image.getRGB(106+x,85+y)&0xffffff;
            if (color==scope.theme().background()) continue;
            assertEquals(scope.theme().text(),color);
            left = Math.min(left,x);
            right = Math.max(right,x);
            first = Math.min(first,y);
            last = y;
        }
        assertTrue(last>=0);
        assertEquals(left,107-right,1);
        assertEquals(first,14-last,1);
    }

    @Test void nativeInputRimsJoinTheStraightStrips() {
        for (int lines : List.of(1,3,5)) for (int width : List.of(106,194,282)) {
            var field = TextInput.builder("note",layout.title()).maxLines(lines).build();
            var form = Form.builder(layout.title()).input(field).build();
            var panel = FormPage.of(form,r -> 1).style(field,FormPart.INPUT,(s,ignored) -> s.width(width)).build();
            int height = FormPage.boxHeight(lines);
            var skin = new ControlSkin(panel.theme());
            skin.previousText(height+10,0,(FormPage<?>)panel.root(),0,height);
            var pixels = new BufferedImage(320,120,BufferedImage.TYPE_INT_RGB);
            paintSubmit(pixels,skin.finish(),height+8);
            outline(pixels,1,new Rect(160-width/2,10,width,height),panel.theme().border(),4);
        }
    }

    @Test void defaultFormOutlinesCloseAtEveryScale() {
        var custom = Theme.LIGHT.toBuilder().surface(0xffcbaa).accent(0x483480).build();
        for (var theme : List.of(Theme.LIGHT,Theme.DARK,custom)) {
            for (int scale=4;scale>=1;scale--) {
                var image = defaultFaces(theme,scale,false);
                int edge = LayoutPaint.blend(0,theme.surface(),150,255);
                outline(image,scale,new Rect(21,6,278,20),edge,4);
                outline(image,scale,new Rect(21,36,278,20),edge,4);
                outline(image,scale,new Rect(106,66,108,15),0,0);
                outline(image,scale,new Rect(106,96,108,20),0,0);
                outline(image,scale,new Rect(21,126,278,15),theme.border(),0);
            }
        }
    }

    @Test void everyWidgetOfALongFormHasTheEdgesOfAShortForm() {
        var custom = Theme.LIGHT.toBuilder().surface(0xffcbaa).accent(0x483480).build();
        // A switch or choice that is off, one that is on, Submit, the exit, and an enabled and a disabled button below.
        var faces = List.of(new Rect(21,6,278,20),new Rect(21,36,278,20),new Rect(106,66,108,15),new Rect(106,96,108,20),
                new Rect(21,126,278,15),new Rect(21,156,278,15));
        for (var theme : List.of(Theme.LIGHT,Theme.DARK,custom)) for (int scale=1;scale<=4;scale++) {
            var shortForm = defaultFaces(theme,scale,false);
            var longForm = defaultFaces(theme,scale,true);
            for (var face : faces)
                assertArrayEquals(pixels(shortForm,face,scale),pixels(longForm,face,scale),face+" at scale "+scale);
            // Nothing of the native button is left below a face of 15 pixels.
            for (var rest : List.of(new Rect(106,81,108,5),new Rect(21,141,278,5),new Rect(21,171,278,5)))
                assertTrue(Arrays.stream(pixels(longForm,rest,scale)).allMatch(c -> (c&0xffffff)==theme.background()),rest.toString());
        }
    }

    private static int[] pixels(BufferedImage image,Rect box,int scale) {
        return image.getRGB(box.x()*scale,box.y()*scale,box.width()*scale,box.height()*scale,null,0,box.width()*scale);
    }

    /** The shader fills the whole track. The next widget adds a translucent tint, which the other tests do not draw. */
    @Test void theTintOfALongTrackReachesBothSides() {
        int width = FormPage.FILLED_TRACK;
        int center = 160;
        var skin = new ControlSkin(Theme.LIGHT);
        skin.previousSlider(36,0,INK,width);
        var tint = new int[20][2*center];
        int cursor = center*4;
        for (var child : skin.finish().children()) {
            var t = (TranslatableComponent)child;
            var face = fonts.computeIfAbsent(t.font().value(),this::font);
            for (int cp : translations.get(t.key()).codePoints().toArray()) {
                var glyph = face.get(cp);
                if (glyph.image()!=null) for (int y=0;y<20;y++) for (int x=0;x<glyph.image().getWidth();x++)
                    tint[y][cursor/4+x] += glyph.image().getRGB(x,y)>>>24;
                cursor += glyph.advance();
            }
        }
        // All columns have the same single layer, and the first and last row have none.
        for (int y=0;y<20;y++) for (int x=0;x<2*center;x++) {
            boolean inside = x>=center-width/2 && x<center+width/2 && y>0 && y<19;
            assertEquals(inside ? 38 : 0,tint[y][x],x+","+y);
        }
    }

    private BufferedImage defaultFaces(Theme theme,int scale,boolean sheet) {
        var form = Form.builder(layout.title()).input(ToggleInput.of("gift",layout.title(),true)).build();
        var panel = FormPage.of(form,r -> 1).theme(theme).build();
        if (sheet) panel = panel.toBuilder().root(((FormPage<Integer>)panel.root()).onSheet()).build();
        var local = BuildScope.of(theme,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("Save"));
        var drawing = Drawing.layout(panel,local.locale(),local.measure(),local.resolve());
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        if (sheet) renderer.onSheet();
        var page = renderer.compile(panel,drawing,LayoutHits.of(drawing,2,null),local,Component.text("Save"),s -> fail(s));
        var image = new BufferedImage(320*scale,178*scale,BufferedImage.TYPE_INT_RGB);
        rectangle(image,0,0,image.getWidth(),image.getHeight(),theme.background());
        for (int top : List.of(6,36)) {
            var skin = new ControlSkin(theme);
            skin.face();
            if (top==6) skin.toggle(true);
            paintSubmit(image,skin.finish(),top-6,scale);
        }
        for (int top : List.of(66,96)) {
            rectangle(image,106*scale,top*scale,108*scale,20*scale,0);
            rectangle(image,107*scale,(top+1)*scale,106*scale,18*scale,INK);
        }
        for (int top : List.of(126,156)) {
            rectangle(image,21*scale,top*scale,278*scale,20*scale,0);
            rectangle(image,22*scale,(top+1)*scale,276*scale,18*scale,INK);
        }
        paintSubmit(image,page.actions().getFirst().label(),60,scale);
        paintSubmit(image,page.exit().label(),90,scale);
        paintSubmit(image,renderer.control(Controls.button(layout.title(),2),local,new ArrayList<>()),120,scale);
        paintSubmit(image,renderer.control(Controls.button(layout.title(),null),local,new ArrayList<>()),150,scale);
        return image;
    }

    private void outline(BufferedImage image,int scale,Rect box,int color,int radius) {
        for (int y=0;y<box.height()*scale;y++) {
            int depth = Math.min(y/scale,box.height()-1-y/scale);
            int pad = LayoutPaint.pad(radius,depth);
            for (int x=0;x<box.width()*scale;x++) {
                int side = Math.min(x/scale,box.width()-1-x/scale);
                if (side==pad || depth==0 && side>pad)
                    assertEquals(color,image.getRGB(box.x()*scale+x,box.y()*scale+y)&0xffffff,
                            box+" at "+x+","+y+" scale "+scale);
            }
        }
    }

    @Test void customFacesKeepEdgesAndCenteredText() {
        for (int scale=1;scale<=4;scale++) {
            var image = customFace(scale,face(108,15));
            checkFace(image,scale,106,85,108,15,scope.theme().background());
            checkFace(image,scale,106,145,108,20,scope.theme().border());
            checkFace(image,scale,21,36,278,15,scope.theme().border());
            checkFace(image,scale,21,6,278,20,scope.theme().background());
            for (int x=10*scale;x<310*scale;x++) for (int y=100*scale;y<105*scale;y++)
                assertEquals(y<104*scale ? scope.theme().background() : scope.theme().border(),image.getRGB(x,y)&0xffffff);
        }
    }

    private void checkFace(BufferedImage image,int scale,int left,int top,int width,int height,int corner) {
        int first = height*scale, last = -1;
        for (int y=0;y<height*scale;y++) for (int x=0;x<width*scale;x++) {
            int color = image.getRGB(left*scale+x,top*scale+y)&0xffffff;
            int side = Math.min(x/scale,width-1-x/scale);
            int edge = Math.min(y/scale,height-1-y/scale);
            if (side==0 || edge==0) assertEquals(Math.max(side,edge)<2 ? corner : EDGE,color);
            else if (side<4) assertTrue(color==corner || color==EDGE || color==INK);
            else if (color!=INK) {
                assertEquals(scope.theme().text(),color);
                first = Math.min(first,y);
                last = y;
            }
        }
        assertTrue(last>=0);
        assertEquals(first,height*scale-1-last,scale,"vertical padding at "+top+" scale "+scale);
    }

    @Test void belowRowsKeepFourEdgesAndCenteredLabels() {
        var local = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("Save"));
        var form = Form.builder(layout.title()).input(TextInput.builder("note",layout.title()).build()).build();
        for (int count : List.of(2,1,10)) for (boolean enabled : List.of(true,false)) {
            var builder = FormPage.of(form,r -> 1);
            for (int i=0;i<count;i++) builder.below("add"+i,Controls.button(layout.title(),enabled ? 2 : null));
            var panel = builder.build();
            var drawing = Drawing.layout(panel,local.locale(),local.measure(),local.resolve());
            var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
            renderer.compile(panel,drawing,LayoutHits.of(drawing,2,null),local,Component.text("Leave"),s -> fail(s));
            var pixels = new BufferedImage(320,22*count+12,BufferedImage.TYPE_INT_RGB);
            var actions = new ArrayList<Integer>();
            int row = 0;
            for (var node : ((FormPage<Integer>)panel.root()).controls().values()) {
                paintSubmit(pixels,renderer.control(node,local,actions),22*row++);
            }
            assertEquals(enabled ? count : 0,actions.size());
            for (int i=0;i<count;i++) checkBelow(pixels,6+22*i,local.theme());
        }
    }

    private void checkBelow(BufferedImage pixels, int top, Theme theme) {
        int first = 15, last = -1;
        for (int y=0;y<15;y++) for (int x=21;x<=298;x++) {
            int color = pixels.getRGB(x,top+y)&0xffffff;
            if (x==21 || x==298 || y==0 || y==14) assertEquals(theme.border(),color,"edge "+x+","+y);
            else if (color!=theme.surface()) {
                first = Math.min(first,y);
                last = y;
            }
        }
        assertTrue(last-first>=5,"visible label "+first+".."+last);
        assertEquals(first,14-last,1);
    }

    @Test void belowToggleCentersTheCaptionInTheVisibleSlot() {
        var local = BuildScope.of(Theme.LIGHT,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("Save"));
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        var pixels = new BufferedImage(320,40,BufferedImage.TYPE_INT_RGB);
        paintSubmit(pixels,renderer.control(Controls.toggle(layout.title(),true,on -> 2),local,new ArrayList<>()),0);
        int first = 15, last = -1;
        for (int y=0;y<15;y++) for (int x=45;x<298;x++) {
            if ((pixels.getRGB(x,y+6)&0xffffff) == local.theme().text()) {
                first = Math.min(first,y);
                last = y;
            }
        }
        assertTrue(last-first>=5,"visible label "+first+".."+last);
        assertEquals(first,14-last,1);
    }

    @Test void oversizedBelowReportsKeyAndSlot() {
        var form = Form.builder(layout.title()).input(TextInput.builder("note",layout.title()).build()).build();
        var panel = FormPage.of(form,r -> 1).below("tooTall",Node.space(278,16)).build();
        var drawing = Drawing.layout(panel,scope.locale(),scope.measure(),scope.resolve());
        var failure = assertThrows(IllegalArgumentException.class, () ->
                com.ultikits.ultitools.ui.dialog.DialogBackend.checkFormLayout(panel,drawing,scope));
        assertTrue(failure.getMessage().contains("tooTall") && failure.getMessage().contains("278 by 15"),failure.getMessage());
    }

    @Test void simpleBelowButtonUsesWholeSlot() {
        var field = TextInput.builder("note",layout.title()).build();
        var form = Form.builder(layout.title()).input(field).build();
        var panel = FormPage.of(form,r -> 1).below("add",Controls.button(layout.title(),2)).build();
        var root = (FormPage<Integer>)panel.root();
        var button = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).control(root.controls().get("add"),scope,new ArrayList<>());
        var pixels = new BufferedImage(320,40,BufferedImage.TYPE_INT_RGB);
        paintSubmit(pixels,button,0);
        for (int x : new int[]{21,298}) for (int y : new int[]{6,20})
            assertEquals(panel.theme().border(),pixels.getRGB(x,y)&0xffffff);
        var slot = Node.<Integer>stack(288,15,List.of(Node.at(5,0,
                Node.box(Style.builder().width(278).height(15).build(),root.controls().get("add")))));
        var drawing = Drawing.record(slot,scope,15);
        assertTrue(drawing.commands().stream().anyMatch(c -> c instanceof Box b && b.border() != null && b.rect().equals(new Rect(5,0,278,15)) && b.topLeftRadius() == 0));
        assertEquals(List.of(2),drawing.actions());
        assertEquals(new Rect(5,0,278,15),((Box)drawing.commands().stream().filter(Box.class::isInstance).findFirst().orElseThrow()).rect());
        var line = (Line)drawing.commands().stream().filter(Line.class::isInstance).findFirst().orElseThrow();
        assertEquals(144,line.x()+LayoutFonts.INSTANCE.width("X",FontSize.BODY,false)/2,1);
    }

    @Test void oneLineCannotCarryTheUnchangedPlate() {
        var row = new LayoutRow(sprites,136,false);
        new LayoutRenderer(LayoutFonts.INSTANCE,sprites).plate(row,layout,17);
        row.finish();
        assertThrows(LayoutRenderer.Failure.class,() -> LayoutRow.verify(row));
        var second = new LayoutRow(sprites,146,false);
        second.finish();
        assertDoesNotThrow(() -> LayoutRow.verify(row,second));
    }

    private void checkBorderlessSubmit(BufferedImage pixels,int top,int background) {
        for (int x=106;x<214;x++) assertEquals(background,pixels.getRGB(x,top)&0xffffff);
        for (int y=top;y<top+15;y++) {
            assertEquals(background,pixels.getRGB(106,y)&0xffffff);
            assertEquals(background,pixels.getRGB(213,y)&0xffffff);
        }
        outline(pixels,1,new Rect(107,top+1,106,14),scope.theme().accent(),0);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans={true,false})
    void submitWithExtraButtonOrWithoutPlateHasNoAddedLine(boolean plate) {
        var form = Form.builder(layout.title()).input(ToggleInput.of("gift",layout.title(),false)).build();
        var builder = FormPage.of(form,ignored -> 1).contentFill(plate);
        if (plate) builder.below("add",Controls.button(layout.title(),2));
        var model = builder.build();
        var drawing = Drawing.layout(model,scope.locale(),scope.measure(),scope.resolve());
        var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(model,drawing,
                LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),s -> fail(s));
        var pixels = new BufferedImage(320,40,BufferedImage.TYPE_INT_RGB);
        rectangle(pixels,106,6,108,20,EDGE);
        rectangle(pixels,107,7,106,18,INK);
        paintSubmit(pixels,page.actions().getFirst().label(),0);
        if (plate) checkBorderlessSubmit(pixels,6,scope.theme().background());
        else {
            outline(pixels,1,new Rect(106,6,108,20),EDGE,0);
            for (int y=7;y<25;y++) assertEquals(scope.theme().accent(),pixels.getRGB(120,y)&0xffffff);
        }
    }

    @Test void letterPlateEndsAfterTheFinalAction() {
        for (int lines : List.of(1,3,4,6)) for (var mode : Layout.Appearance.values()) {
            for (int extra=0;extra<=2;extra++) {
                var form = Form.builder(layout.title()).input(TextInput.builder("note",layout.title()).maxLines(lines).build())
                        .input(ToggleInput.of("gift",layout.title(),false)).build();
                var builder = FormPage.of(form,ignored -> 1).appearance(mode).style(LayoutPart.PLATE,
                        (s,ignored) -> s.fill(INK).border(EDGE).radius(4).borderWidth(2).shadow(true));
                for (int i=0;i<extra;i++) builder.below("add"+i,Controls.button(layout.title(),extra == 2 && i == 0 ? null : 2));
                var model = builder.build();
                var drawing = Drawing.layout(model,scope.locale(),scope.measure(),scope.resolve());
                var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
                var page = renderer.compile(model,drawing,LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),s -> fail(s));
                var pixels = new BufferedImage(320,280,BufferedImage.TYPE_INT_RGB);
                int top = (lines==1 ? 26 : 44)+10+13+(lines==1 ? 20 : lines==3 ? 38 : 56)+30+10;
                assertEquals(top,drawing.height()+18);
                paintSubmit(pixels,page.actions().getFirst().label(),top);
                var actions = new ArrayList<Integer>();
                int row = 0;
                for (var node : ((FormPage<Integer>)model.root()).controls().values()) {
                    var button = renderer.control(node,scope,actions);
                    paintSubmit(pixels,button,top+22*++row);
                }
                int end = top+20+22*extra;
                for (int y=top;y<end-4;y++) assertEquals(EDGE,pixels.getRGB(6,y+6)&0xffffff,"y="+y);
                assertEquals(INK,pixels.getRGB(160,end+2)&0xffffff);
                assertEquals(EDGE,pixels.getRGB(160,end+5)&0xffffff);
                checkBorderlessSubmit(pixels,top+6,INK);
            }
        }
    }

    @Test void formBottomMatchesThePanelMaskForEveryRemainder() {
        var field = TextInput.builder("note",layout.title()).build();
        var form = Form.builder(layout.title()).input(field).build();
        var panel = FormPage.of(form,r -> 1).build();
        var commands = List.<DrawCommand>of(new NativeControl(field,new Rect(47,28,194,33)));
        for (int cut=0; cut<=8; cut++) {
            // Include the tallest possible plate to exercise the last available font band.
            int height = 162-cut;
            var drawing = new Drawing<Integer>(commands,List.of(),height);
            assertNull(firstFormPanelMismatch(panel,drawing,height+8,"cut="+cut));
        }
    }

    @Test void nativeFieldsFitTheExactScrollableHeight() {
        var title = layout.title();
        for (String fields : List.of("T","TT","TTT","S","SS","SSS","SSSS","C","CC","CCC","CCCC",
                "B","BB","BBB","BBBB","TS","TB","SB","TSC","TSB","TTS","TSSB")) {
            var form = Form.builder(title);
            // 26.3 FocusableTextWidget has two 9px lines and 4px padding on each side.
            int viewport = 26;
            for (int i=0; i<fields.length(); i++) {
                String key = "f"+i;
                char field = fields.charAt(i);
                form.input(switch (field) {
                    case 'T' -> TextInput.builder(key,title).build();
                    case 'S' -> SliderInput.builder(key,title,1,10).step(1).build();
                    case 'C' -> ChoiceInput.of(key,title,List.of(ChoiceOption.of(1,title),ChoiceOption.of(2,title)));
                    default -> ToggleInput.of(key,title,false);
                });
                viewport += 10 + (field=='T' ? 33 : 20);
            }
            var original = form.build();
            for (var theme : List.of(Theme.LIGHT, Theme.DARK)) {
                var panel = FormPage.of(original,r -> 1).theme(theme).build();
                var drawing = Drawing.layout(panel,scope.locale(),scope.measure(),scope.resolve());
                assertEquals(viewport,drawing.height()+8);
                assertTrue(viewport+30<=204);
                assertEquals(List.of("TTT","SSSS","CCCC","TSSB","BBBB").contains(fields),viewport+30>174,fields);
                assertNull(firstFormPanelMismatch(panel,drawing,viewport,fields));
            }
        }
    }

    private String firstFormPanelMismatch(Layout<Integer> panel, Drawing<Integer> drawing, int height, String name) {
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,sprites);
        var hits = LayoutHits.of(drawing,2,null);
        var local = BuildScope.of(panel.theme(),288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> Component.text("X"));
        var page = renderer.compile(panel,drawing,hits,local,Component.text("Leave"),s -> fail(s));
        assertEquals(3,page.body().children().size());
        assertNotNull(page.exit());
        assertEquals(108,page.exit().width());
        var submit = page.actions().getFirst();
        assertEquals(108,submit.width());
        int bytes = LayoutRenderer.bytes(page.body()) + LayoutRenderer.bytes(submit.label()) + LayoutRenderer.bytes(page.exit().label());
        System.out.printf("Form %s: body+buttons=%d%n",name,bytes);
        assertTrue(bytes<=30*1024);
        for (var command : drawing.commands()) {
            if (command instanceof NativeControl control) {
                var r = control.rect();
                assertEquals(control.input() instanceof SliderInput ? 110
                        : control.input() instanceof TextInput ? 194 : 278,r.width());
                assertTrue(r.x()>=0 && r.x()+r.width()<=288);
                assertTrue(r.y()+8+r.height()<=height);
            }
        }
        for (int rim : new int[]{0x000000,0xffffff}) {
            String mismatch = submitMismatch(panel, drawing, page, height, name, rim);
            if (mismatch!=null) return mismatch;
        }
        return null;
    }

    private String submitMismatch(Layout<Integer> panel, Drawing<Integer> drawing, PanelLayout.Page page, int height, String name, int rim) {
        var image = raster(page.body(),2);
        for (var command : drawing.commands()) {
            if (!(command instanceof NativeControl c)) continue;
            var r = c.rect();
            int caption = c.input() instanceof TextInput ? 13 : 0;
            if (caption>0 || c.input() instanceof SliderInput) {
                int expected = caption>0 ? panel.theme()==Theme.LIGHT ? PAPER : 0 : 0xb8d6f7;
                assertEquals(expected,image.getRGB(160,14+r.y()+caption)&0xffffff);
                rectangle(image,16+r.x(),14+r.y()+caption,r.width(),r.height()-caption,panel.theme().background());
            }
            if (c.input() instanceof SliderInput)
                for (int x=238;x<294;x++) for (int y=c.rect().y()+16;y<c.rect().y()+32;y++) {
                    assertEquals(0x243651,image.getRGB(x,y)&0xffffff);
                    image.setRGB(x,y,panel.theme().background());
                }
        }
        int top = height+10;
        rectangle(image,106,top+6,108,20,rim);
        rectangle(image,107,top+7,106,18,INK);
        paintSubmit(image,page.actions().getFirst().label(),top);
        int bottom = height+30;
        for (int y=0; y<=bottom; y++) for (int x=0; x<320; x++) {
            // Only the title ink is outside the plate and button masks under test.
            if (y>=4 && y<20 && x>=16 && x<304) continue;
            int expected = submitPixel(panel,x,y,top,bottom,rim);
            int actual = image.getRGB(x,y+6)&0xffffff;
            if (expected!=actual) return name+" at "+x+","+y+" expected "+expected+" got "+actual;
        }
        return null;
    }

    private int submitPixel(Layout<Integer> panel, int x, int y, int top, int bottom, int rim) {
        int side = Math.min(x,319-x)-6;
        int expected = y==bottom ? 0 : panelPixel(panel.theme(),side,Math.min(y,bottom-1-y));
        if (y>=top && y<top+15 && x>=106 && x<214) {
            expected = y==top || x==106 || x==213 ? rim : submitFill(panel.theme(),y-top);
        }
        return expected;
    }

    private int submitFill(Theme theme, int y) {
        return y == 14 ? 0 : theme.accent();
    }

    private static final java.awt.Font BODY = bodyFont();

    private static java.awt.Font bodyFont() {
        var inflater = new java.util.zip.Inflater(true);
        try (var in = new java.util.zip.InflaterInputStream(new ByteArrayInputStream(
                LayoutSprites.asset("main.ttf.deflate")),inflater)) {
            return java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT,in).deriveFont(8f);
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally { inflater.end(); }
    }

    // The pack rasterizes body text at 4x. The native label starts 6px below the button top.
    private void paintLabel(BufferedImage image,TextComponent text,int cursor,int top,int scale) {
        int shift = Integer.parseInt(text.font().value().split("_")[1]);
        var ink = new BufferedImage(108*4,20*4,BufferedImage.TYPE_INT_ARGB);
        var g = ink.createGraphics();
        var target = image.createGraphics();
        try {
            g.scale(4,4);
            g.setFont(BODY);
            g.setColor(new java.awt.Color(text.color().value()));
            g.drawString(text.content(),0,6+4+shift+8*0.38f);
            target.drawImage(ink,cursor*scale/4,(top+6)*scale,108*scale,20*scale,null);
        } finally {
            g.dispose();
            target.dispose();
        }
    }

    private void paintSubmit(BufferedImage image, Component label, int top) {
        paintSubmit(image,label,top,1);
    }

    private void paintSubmit(BufferedImage image, Component label, int top, int scale) {
        int cursor = 160*4;
        for (var child : label.children()) {
            if (!child.children().isEmpty()) { paintSubmit(image,child,top,scale); continue; }
            if (child instanceof TranslatableComponent t) {
                if (t.key().endsWith(".edges") && t.font().value().endsWith("rim")) {
                    rim(image,cursor/4,top+12,((TextComponent)t.arguments().getFirst().value()).content(),t.color().value(),scale);
                    continue;
                }
                if (t.key().endsWith(".edges")) {
                    CurveOrderTest.edges(top+12,((TextComponent)t.arguments().getFirst().value()).content(),
                            r -> rectangle(image,(16+r.x())*scale,r.y()*scale,r.width()*scale,scale,t.color().value()));
                    continue;
                }
                var face = fonts.computeIfAbsent(t.font().value(),this::font);
                for (int cp : translations.get(t.key()).codePoints().toArray()) {
                    var glyph = face.get(cp);
                    glyph.paint(image,cursor/4,top+19,t.color()==null ? PAPER : t.color().value(),scale);
                    cursor += glyph.advance();
                }
            } else {
                var text = (TextComponent)child;
                if (text.content().equals("Save")) paintLabel(image,text,cursor,top,scale);
                cursor += LayoutFonts.INSTANCE.runs(text.content(),FontSize.BODY,false,0).getFirst().advance4();
            }
        }
        assertEquals(160*4,cursor);
    }

    @Test void plateStyleControlsEveryEdgeOnShortAndTallPages() {
        for (var mode : Layout.Appearance.values()) {
            var model = Layout.<Integer>builder(layout.title()).root(layout.root()).appearance(mode)
                    .style(LayoutPart.PLATE,(s,ignored) -> s.fill(INK).border(EDGE).borderWidth(2)
                            .radius(4).shadowColor(0x456789)).build();
            for (int n : List.of(2,8,17,18)) {
                var image = render(List.of(),n,model);
                int bottom = 6+n*9+7;
                assertEquals(EDGE,image.getRGB(160,6)&0xffffff);
                assertEquals(EDGE,image.getRGB(160,7)&0xffffff);
                assertEquals(INK,image.getRGB(160,8)&0xffffff);
                assertEquals(EDGE,image.getRGB(160,bottom)&0xffffff);
                assertEquals(0x456789,image.getRGB(160,bottom+1)&0xffffff);
                assertEquals(0,image.getRGB(6,6)&0xffffff);
                assertEquals(INK,image.getRGB(8,11)&0xffffff);
            }
        }
    }

    @Test void noPlateCoversOnlyTheNativeFocusOutlineAtEveryHeight() {
        for (var mode : Layout.Appearance.values()) {
            var model = Layout.<Integer>builder(layout.title()).root(layout.root()).appearance(mode).contentFill(false).build();
            for (int n=mode==Layout.Appearance.FULL ? 18 : 2; n<=18; n++) {
                var image = render(List.of(),n,model);
                for (int y=0; y<9*n+8; y++) for (int x=0; x<320; x++) {
                    boolean rim = x>=10 && x<=309 && (x==10 || x==309 || y==0 || y==9*n+7);
                    assertEquals(rim ? model.theme().background() : 0,image.getRGB(x,y+6)&0xffffff);
                }
            }
        }
    }

    @Test void fullKeepsTheSquareFocusCover() {
        var full = Layout.<Integer>builder(layout.title()).root(layout.root()).appearance(Layout.Appearance.FULL).build();
        var image = render(List.of(),18,full);
        for (int y=6; y<176; y++) for (int x=0; x<320; x++)
            assertEquals(x>=10 && x<310 ? Theme.LIGHT.background() : 0,image.getRGB(x,y)&0xffffff);
    }

    @Test void messageButtonsKeepAllFourNativeFocusEdges() {
        var purple = Theme.DARK.toBuilder().surface(0x603485).border(0xa480cf).build();
        for (var theme : List.of(Theme.DARK,purple)) {
            for (var measure : List.of(LayoutFonts.INSTANCE,LayoutFonts.CURVES)) {
                var viewer = BuildScope.of(theme,288,Locale.ENGLISH,measure,t -> ((Text.Literal)t).component());
                for (boolean confirm : List.of(false,true)) {
                    checkMessageButtons(viewer,confirm,false);
                    checkMessageButtons(viewer,confirm,true);
                }
            }
        }
    }

    private void checkMessageButtons(BuildScope viewer, boolean confirm, boolean paged) {
        var pages = MessageButtons.pages(viewer,confirm,paged);
        assertEquals(paged ? 2 : 1,pages.size());
        int width = confirm ? 142 : paged ? 94 : 286;
        boolean defaults = viewer.theme()==Theme.DARK;
        int fill = defaults ? 0x262c38 : viewer.theme().surface();
        for (var message : pages) {
            var page = message.page();
            for (var action : page.actions()) {
                assertEquals(width,action.width());
                boolean danger = action.role() instanceof ButtonRole.Yes;
                var image = assertFocusEdges(action.label(),width,defaults && danger ? 0x3a222a : fill);
                if (danger) assertEquals(defaults ? 0xeb4858 : viewer.theme().danger(),
                        image.getRGB(161-width/2,16)&0xffffff);
            }
            assertFocusEdges(page.exit().label(),286,fill);
            if (paged) {
                assertFocusEdges(message.previous(),width,fill);
                assertFocusEdges(message.next(),width,fill);
            }
        }
    }

    @Test void standalonePagedConfirmationKeepsTheNoButtonRimInTheFooter() {
        var viewer = BuildScope.of(Theme.DARK,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> ((Text.Literal)t).component());
        for (var message : MessageButtons.standaloneConfirmation(viewer)) {
            var footer = message.page().exit();
            assertInstanceOf(ButtonRole.No.class,footer.role());
            assertEquals(286,footer.width());
            assertFocusEdges(footer.label(),286,0x262c38);
            assertFocusEdges(message.page().actions().getFirst().label(),94,0x3a222a);
        }
    }

    @Test void replacingMessageFacesKeepsTheNativeSlotAndFocusEdges() {
        var theme = Theme.DARK.toBuilder().render(ButtonPart.BODY,ctx -> {
            assertEquals(286,ctx.scope().width());
            assertEquals(20,ctx.scope().height());
            return Node.box(Style.builder().fill(INK).shadow(true).build(),Node.space(286,20));
        }).render(LayoutPart.LEAVE,ctx -> {
            assertEquals(286,ctx.scope().width());
            assertEquals(20,ctx.scope().height());
            return Node.box(Style.builder().fill(EDGE).build(),Node.space(286,20));
        }).build();
        var viewer = BuildScope.of(theme,288,Locale.ENGLISH,LayoutFonts.INSTANCE,t -> ((Text.Literal)t).component());
        var page = MessageButtons.pages(viewer,false,false).getFirst().page();
        assertFocusEdges(page.actions().getFirst().label(),286,INK);
        assertFocusEdges(page.exit().label(),286,EDGE);
    }

    @Test void oddWidthMessageFacesKeepBothOuterColumnsClear() {
        var renderer = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE);
        for (int width : List.of(55,95,141)) {
            var face = Node.<Void>box(Style.builder().fill(INK).build(),Node.space(width,20));
            assertFocusEdges(renderer.messageButton(face,scope,width,false),width,INK);
        }
    }

    private BufferedImage assertFocusEdges(Component label, int width, int fill) {
        assertFocusEdges(label,width,fill,0);
        return assertFocusEdges(label,width,fill,PAPER);
    }

    private BufferedImage assertFocusEdges(Component label, int width, int fill, int rim) {
        var image = new BufferedImage(320,32,BufferedImage.TYPE_INT_RGB);
        int left = 16+(288-width)/2;
        rectangle(image,left,6,width,20,rim);
        messageRaster.paintSubmit(image,label,0);
        // The straight inner edges must be painted. Rounded corners can expose the backing.
        for (int x=left+4;x<left+width-4;x++) {
            assertNotEquals(rim,image.getRGB(x,7)&0xffffff,"inner top at "+x);
            assertNotEquals(rim,image.getRGB(x,24)&0xffffff,"inner bottom at "+x);
        }
        for (int y=10;y<22;y++) {
            assertNotEquals(rim,image.getRGB(left+1,y)&0xffffff,"inner left at "+y);
            assertNotEquals(rim,image.getRGB(left+width-2,y)&0xffffff,"inner right at "+y);
        }
        assertEquals(fill,image.getRGB(160,16)&0xffffff);
        for (int x=left;x<left+width;x++) {
            assertEquals(rim,image.getRGB(x,6)&0xffffff,"top at "+x);
            assertEquals(rim,image.getRGB(x,25)&0xffffff,"bottom at "+x);
        }
        for (int y=6;y<26;y++) {
            assertEquals(rim,image.getRGB(left,y)&0xffffff,"left at "+y);
            assertEquals(rim,image.getRGB(left+width-1,y)&0xffffff,"right at "+y);
        }
        return image;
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

    @NeedsSprites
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

    @NeedsSprites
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

    @Test void textRunningUnderAPopupNeverShowsThroughItsLabels() {
        var cover = List.<DrawCommand>of(new Box(new Rect(60,10,100,60),PAPER,EDGE,3,true),
                new Line(List.of(new Run("下载最多",EDGE,false)),66,16,FontSize.BODY),
                new Line(List.of(new Run("按名字",EDGE,false)),66,34,FontSize.BODY));
        for (int y=12; y<50; y++) {
            var commands = new ArrayList<DrawCommand>();
            commands.add(new Line(List.of(new Run("公共传送点和私人",INK,false),
                    new Run("传送点可以按分组浏览支持传送前等待和费用",INK,true)),10,y,FontSize.SMALL));
            commands.addAll(cover);
            var page = render(commands);
            for (int j=14; j<66; j++) for (int i=65; i<156; i++)
                if (rgb(page,i,j)==INK) fail("text at "+y+" shows at "+i+","+j);
            assertEquals(INK,rgb(page,20,y+3),"visible start at "+y);
            assertEquals(INK,rgb(page,200,y+3),"visible end at "+y);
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
    @Test void arbitraryDiametersMatchPixelCenterGeometry() {
        for (int d = 1; d <= 162; d++) {
            int hole = d / 2;
            for (int kind = 0; kind < 3; kind++) {
                // Existing antialiased graphics are checked separately by ChartRenderTest and ChartAssetsTest.
                if (d == 4 && kind == 0 || d == 64 && kind != 1) continue;
                var builder = switch (kind) {
                    case 0 -> Shape.circle();
                    case 1 -> Shape.ring().innerDiameter(hole);
                    default -> Shape.sector().start(315).sweep(135);
                };
                var page = render(Drawing.record(builder.size(d).fill(INK).build(), scope, 162).commands());
                for (int y = 0; y < d; y++) for (int x = 0; x < d; x++) {
                    int dx = 2*x+1-d, dy = 2*y+1-d;
                    int r2 = dx*dx + dy*dy;
                    boolean covered = r2 < d*d && switch (kind) {
                        case 0 -> true;
                        case 1 -> r2 >= hole*hole;
                        default -> dy < 0 && dx >= dy || r2 == 0;
                    };
                    if (covered != (rgb(page,x,y) == INK)) fail("kind " + kind + ", diameter " + d + " at " + x + "," + y);
                }
            }
        }
    }

    @Test void outlinesKeepHolesAndStrokeBothRays() {
        for (var b : List.of(Shape.circle(), Shape.rectangle(), Shape.ring().innerDiameter(10),
                Shape.sector().sweep(90))) {
            var commands = Drawing.record(b.size(32).fill(null).border(EDGE).borderWidth(2).build(), scope, 162);
            var page = render(commands.commands());
            assertEquals(EDGE, rgb(page, 16, 1));
            assertNotEquals(EDGE, rgb(page, 21, 5));
        }
        var sector = render(Drawing.record(Shape.sector().size(32).sweep(90)
                .fill(INK).border(EDGE).borderWidth(2).build(), scope, 162).commands());
        assertEquals(EDGE, rgb(sector, 16, 6));
        assertEquals(EDGE, rgb(sector, 25, 15));
        assertEquals(INK, rgb(sector, 21, 5));
        var ring = render(Drawing.record(Shape.ring().size(32).innerDiameter(10)
                .fill(null).border(EDGE).borderWidth(2).build(), scope, 162).commands());
        assertEquals(EDGE, rgb(ring, 21, 16));
        assertNotEquals(EDGE, rgb(ring, 20, 16));
    }

    @Test void thickerPathsAndParameterDiagnostics() {
        for (int stroke : List.of(2, 3, 4)) {
            var path = Shape.polyline().size(16).point(1,8).point(14,8).lineWidth(stroke).color(INK).build();
            var page = render(Drawing.record(path, scope, 162).commands());
            assertEquals(stroke, java.util.stream.IntStream.range(0,16).filter(y -> rgb(page,8,y)==INK).count());
        }
        for (var b : List.of(Shape.check(), Shape.arrow())) {
            var thick = render(Drawing.record(b.size(24).lineWidth(4).color(INK).build(),scope,162).commands());
            assertTrue(java.util.stream.IntStream.range(0,576).filter(i -> rgb(thick,i%24,i/24)==INK).count()>80);
        }
        Map.of("lineWidth", Shape.check().lineWidth(0), "innerDiameter", Shape.ring().size(8).innerDiameter(8),
                "borderWidth", Shape.rectangle().borderWidth(-1), "size", Shape.circle().size(163))
                .forEach((name,b) -> assertTrue(assertThrows(IllegalArgumentException.class,b::build)
                        .getMessage().contains(name)));
    }


    @Test void wrappedSectorsPartitionTheDisk() {
        for (int d : List.of(23,24,48)) {
            int[][] count = new int[d][d];
            for (int[] arc : new int[][]{{270,300},{210,17},{227,43}}) {
                var shape = Shape.sector().size(d).start(arc[0]).sweep(arc[1]).fill(INK).build();
                var page = render(Drawing.record(shape,scope,162).commands());
                for (int y=0; y<d; y++) for (int x=0; x<d; x++)
                    if (rgb(page,x,y)==INK) count[y][x]++;
            }
            for (int y=0; y<d; y++) for (int x=0; x<d; x++)
                assertEquals(Math.hypot(x+.5-d/2.0,y+.5-d/2.0)<d/2.0 ? 1 : 0,count[y][x]);
        }
    }

    @Test void wrappedRingDoesNotPaintOutsideItsRays() {
        var arc = Shape.ring().size(24).start(270).sweep(120).fill(INK).border(EDGE).build();
        var page = render(Drawing.record(arc,scope,162).commands());
        assertEquals(Theme.LIGHT.background(),rgb(page,5,18));
        assertEquals(INK,rgb(page,5,5));
    }

    @Test void packedShapesAtBothPageEdges() {
        var sizes = new HashMap<String,Integer>();
        for (var b : List.of(Shape.circle().size(4),Shape.circle().size(64),Shape.ring().size(64),
                Shape.sector().size(64),Shape.spinner(),Shape.shimmer().width(64))) {
            for (var cmd : Drawing.record(b.build(),scope,162).commands())
                if (cmd instanceof Sprite s) sizes.put(s.id(),s.rect().width());
        }
        for (int n=1; n<=16; n*=2) for (int axis=0; axis<2; axis++) for (int phase=0; phase<2; phase++)
            for (int delta=-2*n; delta<=2*n; delta++) for (int sign : List.of(-1,1)) {
                String id = "chart/line/"+axis+"/"+n+"/"+phase+"/"+delta+"/"+sign;
                if (LayoutSprites.INSTANCE.known(id)) sizes.put(id,n+3);
            }
        sizes.forEach((id,d) -> {
            for (int y : List.of(0,1,2,162-d,161-d,160-d)) {
                var sprite = new Sprite(id,new Rect(10,y,d,d),INK);
                var drawing = new Drawing<Integer>(List.of(sprite),List.of(),162);
                new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE).compile(layout,drawing,
                        LayoutHits.of(drawing,18,null),scope,Component.text("X"),s -> fail(s));
            }
        });
    }

    @Test void thinLinesPreserveSamplesAndCompressGridRules() {
        var grid = new ArrayList<DrawCommand>();
        for (int i=0; i<6; i++) {
            var line = Shape.polyline().width(280).height(130).point(0,2+i*20).point(279,2+i*20).color(INK).build();
            grid.addAll(Drawing.record(line,scope,162).commands());
        }
        var page = render(grid);
        assertEquals(6,grid.size());
        for (int y=0; y<130; y++) for (int x=0; x<288; x++)
            assertEquals(x<280 && y%20==2 && y<120,rgb(page,x,y)==INK);
        var slope = Shape.polyline().width(288).height(110).point(287,0).point(0,109).color(INK).build();
        var image = render(Drawing.record(slope,scope,162).commands());
        for (int x=0; x<288; x++) for (int y=0; y<110; y++)
            assertEquals(y==109+Math.round(-109*(x/287.0)),rgb(image,x,y)==INK);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints={0,2,4,6,7})
    void styledPlateCoversFocusAndJoinsSubmit(int radius) {
        var form = Form.builder(layout.title()).input(ToggleInput.of("gift",layout.title(),false)).build();
        for (int border : List.of(1,5,10)) for (int shadow : List.of(-4,0,4)) {
            var model = FormPage.of(form,ignored -> 1).style(LayoutPart.PLATE,(s,ignored) ->
                    s.radius(radius).borderWidth(border).shadowOffsetY(shadow).fill(INK).border(EDGE)).build();
            for (int rows : List.of(3,9,18)) {
                var image = render(List.of(),rows,layout.toBuilder().style(LayoutPart.PLATE,(s,ignored) ->
                        s.radius(radius).borderWidth(border).shadowOffsetY(shadow).fill(INK).border(EDGE)).build());
                for (int x=10;x<310;x++) {
                    assertNotEquals(PAPER,image.getRGB(x,6)&0xffffff);
                    assertNotEquals(PAPER,image.getRGB(x,13+9*rows)&0xffffff);
                }
            }
            for (int height : List.of(48,108,162)) {
                var field = form.inputs().getFirst();
                var drawing = new Drawing<Integer>(List.of(new NativeControl(field,new Rect(5,28,278,20))),List.of(),height);
                var page = new LayoutRenderer(LayoutFonts.INSTANCE,sprites).compile(model,drawing,
                        LayoutHits.of(drawing,2,null),scope,Component.text("Leave"),s -> fail(s));
                var image = raster(page.body(),2);
                paintSubmit(image,page.actions().getFirst().label(),height+18);
                for (int x=10;x<310;x++) for (int y=height+19;y<=height+24;y++)
                    assertNotEquals(0,image.getRGB(x,y)&0xffffff,"join "+x+","+y);
            }
        }
    }
}
