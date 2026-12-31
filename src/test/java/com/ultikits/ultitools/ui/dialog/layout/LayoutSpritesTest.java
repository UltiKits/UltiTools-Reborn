package com.ultikits.ultitools.ui.dialog.layout;

import java.util.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import com.google.gson.JsonParser;
import net.kyori.adventure.key.Key;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Isolated("Temporarily changes the ImageIO cache directory")
class LayoutSpritesTest {
    private final LayoutSprites sprites = LayoutSprites.INSTANCE;

    @Test void positions() {
        for (int w = 1; w <= 128; w *= 2) for (int h = 1; h <= 128; h *= 2) {
            String id = "solid/" + w + "x" + h;
            int base = Math.max(0, 7-h);
            for (int i = 0; i < 9; i++) {
                var tile = sprites.tile(id, i+base);
                assertEquals(4*(w+1), tile.advance4());
                if (w != 1 || h != 128) {
                    var click = sprites.tile("click/"+w+"x"+h, i+base);
                    assertEquals(w == 1 ? 4 : tile.advance4(), click.advance4());
                }
                assertEquals(w,tile.width());
                assertEquals(h,tile.height());
                if (i < base) assertEquals(h, sprites.tile("paint/"+w+"x"+h, i).height());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> sprites.tile("solid/1x1", 5));
        assertEquals(4, sprites.tile("click/1x64",0).advance4());
        assertEquals(132, sprites.tile("solid/32x16",-4).advance4());
        assertEquals(644, sprites.tile("full/5",0).advance4());
    }

    @Test void movement() {
        for (int i = -2609; i <= 2609; i++)
            assertEquals(i, sprites.move4(i).stream().mapToInt(LayoutSprites.Tile::advance4).sum());
    }

    @Test void atlasAndObjects() {
        byte[] model = {3,4};
        String path = "assets/ultitools/models/item/a.json";
        var marker = new LayoutSprites.ObjectTile(Key.key("minecraft:items"),Key.key("ultitools:marker"),36);
        var catalog = new LayoutSprites(s -> {
            s.registerRun("overlap",List.of("left","right"));
            s.registerAtlas("test/layers.png",2,8,List.of("left","","right"));
            s.registerObject("marker",marker);
            s.addFile(path,model);
        });
        model[0]=0;
        var files = new TreeMap<String,byte[]>();
        var lang = new TreeMap<String,String>();
        catalog.write(files,lang);
        assertArrayEquals(new byte[]{3,4},files.get(path));
        assertEquals(marker,catalog.paint("marker",0));
        assertThrows(IllegalArgumentException.class, () -> catalog.paint("absent",0));
        assertEquals(20,catalog.paint("left",1).advance4());
        assertEquals(36,catalog.paint("right",1).advance4());
        var run = catalog.tile("overlap",0);
        String text = lang.get(run.translationKey());
        assertEquals(4,text.length());
        assertEquals(0,run.advance4());
        assertArrayEquals(LayoutSprites.asset("test/layers.png"),
                files.get(LayoutSprites.ROOT+"textures/"+LayoutSprites.BASE+"test/layers.png"));
        for (int i=0; i<9; i++) {
            var tile = catalog.tile("overlap",i);
            assertEquals(run.translationKey(),tile.translationKey());
            var providers = JsonParser.parseString(new String(files.get(LayoutSprites.ROOT+"font/"+tile.font().value()+".json")))
                    .getAsJsonObject().getAsJsonArray("providers");
            var advances = providers.get(0).getAsJsonObject().getAsJsonObject("advances");
            assertEquals(-5,advances.get(text.substring(1,2)).getAsInt());
            assertEquals(-9,advances.get(text.substring(3,4)).getAsInt());
            var sheet = providers.asList().stream().map(p -> p.getAsJsonObject())
                    .filter(p -> p.has("file") && p.get("file").getAsString().endsWith("/test/layers.png"))
                    .findFirst().orElseThrow();
            assertEquals(7-i,sheet.get("ascent").getAsInt());
            assertEquals(text.substring(0,1)+"\0"+text.substring(2,3),sheet.getAsJsonArray("chars").get(0).getAsString());
        }
    }

    @Test void registrationRejectsConflicts() {
        assertThrows(IllegalArgumentException.class, () -> new LayoutSprites(s -> {
            s.addFile("assets/test/a.png",new byte[0]);
            s.addFile("assets/test/a.png",new byte[0]);
        }));
        assertThrows(IllegalArgumentException.class, () -> new LayoutSprites(s -> s.addFile("assets/test/../a",new byte[0])));
        assertThrows(IllegalArgumentException.class, () -> new LayoutSprites(s -> s.registerRun("a",List.of("x"))));
        assertThrows(IllegalArgumentException.class, () -> new LayoutSprites(s ->
                s.registerAtlas("test/layers.png",2,8,List.of("dup","dup",""))));
        assertThrows(IllegalArgumentException.class, () -> new LayoutSprites(s ->
                s.registerAtlas("test/layers.png",3,8,List.of("a","b"))));
        assertThrows(IllegalArgumentException.class, () -> sprites.registerRun("late",List.of("x")));
    }

    @Test void item16() {
        for (int dy=0; dy<=8; dy++) {
            var diamond = sprites.item16("diamond",dy).orElseThrow();
            assertEquals(60,diamond.advance4());
            assertEquals(diamond,sprites.paint("item16/diamond",dy));
            assertTrue(diamond.font().value().endsWith("_"+(dy/3*3+1)));
            assertEquals(68,sprites.item16("stone",dy).orElseThrow().advance4());
        }
        assertTrue(sprites.item16("water_still",4).isEmpty());
        assertTrue(sprites.item16("missing",4).isEmpty());
    }

    @Test void registersAtlasWithoutTemporaryDirectory(@TempDir Path root) throws IOException {
        var previous = ImageIO.getCacheDirectory();
        boolean useCache = ImageIO.getUseCache();
        try {
            Path cache = Files.createDirectory(root.resolve("cache"));
            ImageIO.setUseCache(true);
            ImageIO.setCacheDirectory(cache.toFile());
            Files.delete(cache);
            var catalog = new LayoutSprites(s -> s.registerAtlas("test/layers.png",2,8,List.of("left","","right")));
            assertEquals(20, catalog.tile("left",0).advance4());
            assertFalse(Files.exists(cache));
        } finally {
            ImageIO.setCacheDirectory(previous);
            ImageIO.setUseCache(useCache);
        }
    }
}
