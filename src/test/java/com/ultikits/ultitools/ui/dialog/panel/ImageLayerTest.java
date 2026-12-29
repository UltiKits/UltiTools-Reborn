package com.ultikits.ultitools.ui.dialog.panel;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.Layout;
import com.ultikits.ultitools.ui.dialog.layout.*;
import com.ultikits.ultitools.ui.layout.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Replay the two generated packs in client line order. A translation key alone cannot prove visibility. */
class ImageLayerTest {
    private static final int RED = 0xffff0001;
    private final BuildScope scope = new BuildScope(Theme.LIGHT, 288, Locale.ENGLISH, LayoutFonts.INSTANCE,
            t -> ((Text.Literal) t).component());
    @TempDir Path dir;
    private final Map<String, byte[]> files = new HashMap<>();
    private final Map<String, String> translations = new HashMap<>();
    private final Map<Key, Map<Integer, Glyph>> fonts = new HashMap<>();

    @ParameterizedTest @ValueSource(ints = {10, 16, 24, 48, 100})
    void imageOverItsFrame(int size) throws IOException {
        assertVisible(size, Images.image("badge", size, size, Text.plain("Badge")));
    }

    @ParameterizedTest @ValueSource(ints = {10, 16, 24, 48, 100})
    void imageInFilledCard(int size) throws IOException {
        assertVisible(size, Node.box(Style.builder().fill(0x3355aa).padding(3).build(),
                new Node.Image<>("badge", size, size)));
    }

    @Test void textOverImage() throws IOException {
        var stack = new Node.Stack<String>(24, 24, List.of(
                new Node.At<>(0, 0, Images.image("badge", 24, 24, Text.plain("Badge"))),
                new Node.At<>(2, 2, Node.text(Text.plain("X")))));
        var order = new ArrayList<String>();
        for (var line : render(24, stack).children()) for (var run : line.children()) {
            if (run instanceof TranslatableComponent t && t.key().contains(".badge.")) order.add("image");
            if (run instanceof TextComponent t && t.content().equals("X")) order.add("text");
        }
        assertThat(order).containsExactly("image", "text");
    }

    @Test void badgesAtContentExtremesPreserveAllFourRoundedCorners() throws IOException {
        var badge = new Node.Image<String>("badge", 16, 16);
        var stack = new Node.Stack<String>(288, 36, List.of(
                new Node.At<>(0, 0, badge), new Node.At<>(272, 0, badge),
                new Node.At<>(0, 20, badge), new Node.At<>(272, 20, badge)));
        var page = Layout.<String>builder(Text.plain("Badge")).root(stack).build();
        // Record at the origin to exercise even the top edge normally reserved for the title.
        var canvas = raster(render(16, page, Drawing.record(stack, scope, 36)));
        int[] cut = {4, 2, 1, 1};
        for (int x : new int[]{16, 288}) for (int y : new int[]{10, 30}) {
            assertThat(canvas.getRGB(x, y, 16, 16, null, 0, 16)).containsOnly(RED);
        }
        // A four-row plate spans x=6..313 and y=6..49 on this canvas.
        for (int dy = 0; dy < cut.length; dy++) for (int dx = 0; dx <= cut[dy]; dx++) {
            for (int x : new int[]{6 + dx, 313 - dx}) for (int y : new int[]{6 + dy, 49 - dy}) {
                assertThat(canvas.getRGB(x, y) >>> 24).as("alpha at %d,%d", x, y)
                        .isEqualTo(dx < cut[dy] ? 0 : 255);
            }
        }
    }

    @Test void transparentStarPreservesEveryOtherPixelOfTheScreenOrLoadedBackground() throws IOException {
        var image = new BufferedImage(108, 72, BufferedImage.TYPE_INT_RGB);
        for (int y=0; y<72; y++) for (int x=0; x<108; x++) image.setRGB(x,y,(x<<16)+(y<<8)+15);
        var path = Files.createDirectories(dir.resolve("dialog-images/background")).resolve("bay.png");
        ImageIO.write(image, "png", path.toFile());
        var pack = ImagePack.generate("plugin:Bay", PluginCodeSource.fromPath(dir));
        unpack(PanelPack.generate().bytes());
        unpack(pack.zip().bytes());
        var entry = new ImageRegistry.Entry("plugin:Bay", (level, message) -> {});
        entry.load(pack, null, null, false);
        int t = PixelArt.TRANSPARENT, gold = 0xffcc00;
        int[][] star = {{t,t,gold,t,t},{gold,gold,gold,gold,gold},{t,gold,gold,gold,t},
                {t,gold,t,gold,t},{gold,t,t,t,gold}};
        for (int base : new int[]{0x195669,0x813966,-1}) {
            var theme = Theme.LIGHT.toBuilder().background(base<0 ? 0x123456 : base).build();
            var local = new BuildScope(theme,288,scope.locale(),scope.measure(),scope.resolve());
            var builder = Layout.<String>builder(Text.plain("Bay")).noTitle().appearance(Layout.Appearance.FULL)
                    .theme(theme).contentFill(false);
            if (base<0) builder.backgroundImage("bay");
            var root = Canvas.<String>builder(288,162);
            var results = new ArrayList<BufferedImage>();
            for (boolean show : List.of(false,true)) {
                if (show) root.at(134,71,new PixelArt<>(star,4,Text.plain("Star")));
                var model = builder.root(root.build()).build();
                var drawing = Drawing.layout(model,local.locale(),local.measure(),local.resolve());
                var page = new LayoutRenderer(LayoutFonts.INSTANCE,LayoutSprites.INSTANCE,new ImageFrame(entry))
                        .compile(model,drawing,LayoutHits.of(drawing,18,null),local,Component.text("Leave"),m -> {});
                var canvas = new BufferedImage(320,200,BufferedImage.TYPE_INT_ARGB);
                paint(canvas,Component.empty().append(page.title()),true);
                paint(canvas,page.body(),false);
                results.add(canvas);
            }
            for (int y=0; y<162; y++) for (int x=0; x<288; x++) {
                int under = base<0 ? image.getRGB((x+18)/3,(y+10)/3) : 0xff000000 | base;
                boolean ink = x>=134 && x<154 && y>=71 && y<91 && star[(y-71)/4][(x-134)/4]==gold;
                assertEquals(under,results.getFirst().getRGB(x+16,y+10));
                assertEquals(ink ? 0xff000000 | gold : under,results.getLast().getRGB(x+16,y+10));
            }
        }
    }

    private Component render(int size, Node<String> node) throws IOException {
        var page = Layout.<String>builder(Text.plain("Badge")).root(Node.column(0, new Node.Space<>(1, 5), node)).build();
        return render(size, page, Drawing.layout(page, scope.locale(), LayoutFonts.INSTANCE, scope.resolve()));
    }

    private Component render(int size, Layout<String> page, Drawing<String> drawing) throws IOException {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) image.setRGB(x, y, RED);
        ImageIO.write(image, "png", Files.createDirectory(dir.resolve("dialog-images")).resolve("badge.png").toFile());
        var pack = ImagePack.generate("module:Badge", PluginCodeSource.fromPath(dir));
        unpack(PanelPack.generate().bytes());
        unpack(pack.zip().bytes());
        var entry = new ImageRegistry.Entry("module:Badge", (level, message) -> {});
        entry.load(pack, null, null, false);
        var hits = LayoutHits.of(drawing, (drawing.height() + 8) / 9, null);
        return new LayoutRenderer(LayoutFonts.INSTANCE, LayoutSprites.INSTANCE, new ImageFrame(entry))
                .compile(page, drawing, hits, scope, Component.text("Leave"), m -> {}).body();
    }

    private void assertVisible(int size, Node<String> node) throws IOException {
        var canvas = raster(render(size, node));
        int[] pixels = canvas.getRGB(0, 0, 320, 200, null, 0, 320);
        assertThat(Arrays.stream(pixels).filter(p -> p == RED).count()).isEqualTo(size * size);
    }

    private BufferedImage raster(Component body) {
        var canvas = new BufferedImage(320, 200, BufferedImage.TYPE_INT_ARGB);
        paint(canvas,body,false);
        return canvas;
    }

    private void paint(BufferedImage canvas, Component body, boolean title) {
        var brush = canvas.createGraphics();
        try {
            int row = 0;
            for (var line : body.children()) {
                if (line instanceof TextComponent t && t.content().equals("\n")) {
                    row++;
                    continue;
                }
                // The first move centers the line. Title and body have separate origins.
                var start = (TranslatableComponent)line.children().getFirst();
                float x = title ? 160 - (272 + 10 + 20) / 2f : 160 - Integer.parseInt(start.key().substring(start.key().lastIndexOf('.')+1))/4f;
                for (var run : line.children()) if (run instanceof TranslatableComponent t) {
                    var glyphs = fonts.computeIfAbsent(t.font(), this::readFont);
                    for (int cp : translations.get(t.key()).codePoints().toArray()) {
                        var g = glyphs.get(cp);
                        if (g.image != null) {
                            int top = (title ? 20 : 17 + row*9) - g.ascent;
                            var bitmap = g.image;
                            if (t.color()!=null && t.color().value()!=0xffffff) {
                                bitmap = new BufferedImage(g.image.getWidth(),g.image.getHeight(),BufferedImage.TYPE_INT_ARGB);
                                for (int j=0; j<bitmap.getHeight(); j++) for (int i=0; i<bitmap.getWidth(); i++)
                                    bitmap.setRGB(i,j,(g.image.getRGB(i,j)&0xff000000) | t.color().value());
                            }
                            brush.drawImage(bitmap,Math.round(x),top,g.width,g.height,null);
                        }
                        x += g.advance;
                    }
                }
            }
        } finally {
            brush.dispose();
        }
    }

    private void unpack(byte[] zip) throws IOException {
        try (var in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (var entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                String path = entry.getName();
                files.put(path, in.readAllBytes());
                if (path.endsWith("/lang/en_us.json")) json(path).asMap().forEach((k, v) -> translations.put(k, v.getAsString()));
            }
        }
    }

    private JsonObject json(String path) {
        return JsonParser.parseString(new String(files.get(path), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private record Glyph(float advance, BufferedImage image, int width, int height, int ascent) {}

    private Map<Integer, Glyph> readFont(Key font) {
        var glyphs = new HashMap<Integer, Glyph>();
        var data = json("assets/" + font.namespace() + "/font/" + font.value() + ".json");
        for (var provider : data.getAsJsonArray("providers")) {
            var p = provider.getAsJsonObject();
            switch (p.get("type").getAsString()) {
                case "space" -> p.getAsJsonObject("advances").asMap().forEach((c, a) ->
                        glyphs.putIfAbsent(c.codePointAt(0), new Glyph(a.getAsFloat(), null, 0, 0, 0)));
                case "bitmap" -> bitmap(p, glyphs);
                default -> throw new AssertionError("Unsupported font provider " + p.get("type"));
            }
        }
        return glyphs;
    }

    private void bitmap(JsonObject provider, Map<Integer, Glyph> glyphs) {
        var path = "assets/" + provider.get("file").getAsString().replace(":", "/textures/");
        try {
            var sheet = ImageIO.read(new ByteArrayInputStream(files.get(path)));
            var rows = provider.getAsJsonArray("chars");
            int h = sheet.getHeight() / rows.size();
            int height = provider.get("height").getAsInt();
            float scale = (float) height / h;
            for (int r = 0; r < rows.size(); r++) {
                int[] codes = rows.get(r).getAsString().codePoints().toArray();
                int w = sheet.getWidth() / codes.length;
                for (int c = 0; c < codes.length; c++) {
                    if (codes[c] == 0) continue;
                    var cell = sheet.getSubimage(c * w, r * h, w, h);
                    int right = 0;
                    for (int y = 0; y < h; y++) for (int x = right; x < w; x++)
                        if ((cell.getRGB(x, y) >>> 24) != 0) right = x + 1;
                    glyphs.putIfAbsent(codes[c], new Glyph(Math.round(right * scale) + 1, cell,
                            Math.round(w * scale), height, provider.get("ascent").getAsInt()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
