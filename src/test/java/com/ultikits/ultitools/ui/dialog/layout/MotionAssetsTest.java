package com.ultikits.ultitools.ui.dialog.layout;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.dialog.panel.PanelPack;
import com.ultikits.ultitools.ui.layout.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.kyori.adventure.text.Component;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MotionAssetsTest {
    private final BuildScope scope = BuildScope.of(Theme.DARK, 288, Locale.ENGLISH, (ignored, ignored2) -> 4, ignored -> Component.text("x"));

    @Test void drawsOneRowOfTintedTilesInsideTheRequestedBounds() {
        var label = Text.plain("Loading");
        var row = Node.row(0, Spinner.of(label), Skeleton.of(label, 80));
        var frame = Drawing.record(row, scope, 8);
        assertEquals(8, frame.height());
        assertEquals(11, frame.commands().size());
        assertTrue(frame.actions().isEmpty());
        for (int i = 0; i < 11; i++) {
            var tile = assertInstanceOf(DrawCommand.Sprite.class, frame.commands().get(i));
            assertEquals(new Rect(i * 8, 0, 8, 8), tile.rect());
            assertEquals(i == 0 ? "motion/spinner" : "motion/bar" + (i - 1) % 8, tile.id());
            assertEquals(i == 0 ? Theme.DARK.accent() : Theme.DARK.muted(), tile.tint());
        }
        for (int width : new int[]{-8, 0, 7, 296}) {
            assertThrows(IllegalArgumentException.class, () -> Skeleton.of(label, width));
        }
        var narrow = BuildScope.of(Theme.LIGHT, 7, scope.locale(), scope.measure(), scope.resolve());
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(Spinner.of(label), narrow, 8));
        assertThrows(IllegalArgumentException.class, () -> Drawing.record(Skeleton.of(label), narrow, 8));
    }

    @Test void scaledPartsUseThePaddedContentArea() {
        var label = Text.plain("Wait");
        var curves = BuildScope.of(Theme.DARK, 288, Locale.ENGLISH, (TextMeasure.Curves) (ignored, ignored2) -> 4, ignored -> Component.text("x"));
        var spinner = Spinner.<String>of(label).style(SpinnerPart.INDICATOR,
                (s, ignored) -> s.width(27).height(27).padding(2).textColor(123));
        var strip = Skeleton.<String>of(label, 105).style(SkeletonPart.SHIMMER,
                (s, ignored) -> s.height(21).padding(2).textColor(456));
        var row = Node.row(0, spinner, strip);
        var frame = Drawing.record(row, curves, 27);
        var tiles = frame.commands().stream().filter(DrawCommand.Sprite.class::isInstance)
                .map(DrawCommand.Sprite.class::cast).toList();
        assertEquals(new Rect(2, 2, 23, 23), tiles.getFirst().rect());
        assertEquals(123, tiles.getFirst().tint());
        var bars = tiles.subList(1, tiles.size());
        assertEquals(101, bars.stream().mapToInt(s -> s.rect().width()).sum());
        assertTrue(bars.stream().allMatch(s -> s.rect().height() == 17 && s.tint() == 456));
        assertEquals(27, Drawing.record(row, scope, 27).height());
    }

    @Test void generatedFramesAndStaticAlternativesShareDimensionsAndClock() throws Exception {
        var files = new TreeMap<String,byte[]>();
        LayoutSprites.INSTANCE.write(files, new TreeMap<>());
        var copy = new TreeMap<String,byte[]>();
        new LayoutSprites(LayoutAssets::register).write(copy, new TreeMap<>());
        assertArrayEquals(PanelPack.archive(files).bytes(), PanelPack.archive(copy).bytes());
        for (int i = -1; i < 8; i++) {
            String id = "motion/" + (i < 0 ? "spinner" : "bar" + i);
            for (String key : List.of(id, id + "/static")) {
                var tile = assertInstanceOf(LayoutSprites.ObjectTile.class, LayoutSprites.INSTANCE.paint(key, 4));
                assertEquals(32, tile.advance4());
                assertEquals("minecraft:gui", tile.atlas().asString());
                assertEquals("ultitools:" + LayoutSprites.BASE + key, tile.sprite().asString());
            }
            String path = LayoutSprites.ROOT + "textures/gui/sprites/" + LayoutSprites.BASE
                    + id;
            var frames = ImageIO.read(new ByteArrayInputStream(files.get(path + ".png")));
            var still = ImageIO.read(new ByteArrayInputStream(files.get(path + "/static.png")));
            assertEquals(16, frames.getWidth());
            assertEquals(256, frames.getHeight());
            assertEquals(16, still.getHeight());
            assertFalse(files.containsKey(path + "/static.png.mcmeta"));
            assertEquals(1, JsonParser.parseString(new String(files.get(path + ".png.mcmeta"), StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonObject("animation").get("frametime").getAsInt());
            var unique = new HashSet<Integer>();
            for (int f = 0; f < 16; f++) {
                int[] pixels = frames.getRGB(0, f * 16, 16, 16, null, 0, 16);
                unique.add(Arrays.hashCode(pixels));
                if (i >= 0) {
                    int x = (8 * f + 128 - i * 16) % 128;
                    if (x < 16) assertTrue((pixels[128 + x] >>> 24) > 150);
                }
            }
            assertTrue(unique.size() > 1);
        }
    }

    @Test void veilCoversOnlySupportedRowsAndEndsTransparent() throws Exception {
        var files = new TreeMap<String,byte[]>();
        LayoutSprites.INSTANCE.write(files, new TreeMap<>());
        String root = LayoutSprites.ROOT + "items/" + LayoutSprites.BASE + "veil";
        for (int n = 1; n <= 18; n++) {
            var item = JsonParser.parseString(new String(files.get(root + n + ".json"), StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue(item.get("oversized_in_gui").getAsBoolean());
            var entries = item.getAsJsonObject("model").getAsJsonArray("entries");
            assertEquals(9, entries.size());
            for (int i = 0; i <= 8; i++) {
                var entry = entries.get(i).getAsJsonObject();
                assertEquals(i == 0 ? 0 : .75 + (i - .5) / 32, entry.get("threshold").getAsDouble());
                assertTrue(entry.getAsJsonObject("model").get("model").getAsString().endsWith("/fade" + i));
                var tints = entry.getAsJsonObject("model").getAsJsonArray("tints");
                assertNotNull(tints);
                assertEquals("minecraft:dye", tints.get(0).getAsJsonObject().get("type").getAsString());
                var transform = entry.getAsJsonObject("model").getAsJsonArray("transformation");
                assertEquals(List.of(18d,0d,0d,-143/16d,0d,9*n/16d,0d,30/16d,0d,0d,1d,0d,0d,0d,0d,1d),
                        transform.asList().stream().map(value -> value.getAsDouble()).toList());
            }
            for (int ticks = 1; ticks <= 8; ticks++) {
                int total = ticks * 4;
                for (int elapsed = 0; elapsed <= total; elapsed++) {
                    float ratio = (float) (total - elapsed) / total;
                    int frame = -1;
                    for (var entry : entries) {
                        if (entry.getAsJsonObject().get("threshold").getAsFloat() <= ratio) frame++;
                    }
                    assertEquals(Math.max(0, Math.round(8f * (ticks - elapsed) / ticks)), frame);
                }
            }
        }
        assertFalse(files.containsKey(root + "19.json"));
        for (int i = 0; i <= 8; i++) {
            var png = files.get(LayoutSprites.ROOT + "textures/item/" + LayoutSprites.BASE + "fade" + i + ".png");
            assertEquals(0xffffff, ImageIO.read(new ByteArrayInputStream(png)).getRGB(0, 0) & 0xffffff);
            var model = files.get(LayoutSprites.ROOT + "models/item/" + LayoutSprites.BASE + "fade" + i + ".json");
            assertTrue(new String(model, StandardCharsets.UTF_8).contains("\"tintindex\":0"));
            assertEquals(Math.round(255.0 * i / 8), ImageIO.read(new ByteArrayInputStream(png)).getRGB(0, 0) >>> 24);
        }
    }

    @Test void scaledSpritesStoreTheFrameInSubThresholdTexels() throws Exception {
        var files = new TreeMap<String,byte[]>();
        LayoutSprites.INSTANCE.write(files, new TreeMap<>());
        for (int kind=0; kind<=5; kind++) {
            String root = LayoutSprites.ROOT+"textures/gui/sprites/"+LayoutSprites.BASE+"motion/scaled/"
                    +(kind==0 ? "spinner" : "bar"+(kind-1));
            for (var suffix : List.of(".png","/static.png")) {
                var sprite = ImageIO.read(new ByteArrayInputStream(files.get(root+suffix)));
                assertEquals(16,sprite.getWidth());
                assertEquals(suffix.equals(".png") ? 256 : 16,sprite.getHeight());
                for (int y=0; y<sprite.getHeight(); y+=16) {
                    assertEquals(0x015dad13,sprite.getRGB(0,y));
                    assertEquals(0x01f17e88,sprite.getRGB(1,y));
                    assertEquals(0x01ac0000 | kind << 8 | y/16,sprite.getRGB(2,y));
                }
            }
        }
    }
}
