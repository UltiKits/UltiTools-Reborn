package com.ultikits.ultitools.ui.dialog.layout;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static com.ultikits.ultitools.ui.dialog.layout.LayoutSprites.*;
import static org.junit.jupiter.api.Assertions.*;

class UnderMaskTest {
    // The v2 sheet has 180 cells, each a 16x16 canvas with a white rectangle.
    @Test void allMasksRetainTheirPixelsAndMetricsAtEveryBand() throws IOException {
        var files = new HashMap<String, byte[]>();
        var lang = new HashMap<String, String>();
        INSTANCE.write(files, lang);
        for (int band = -1; band < 18; band++) {
            if (band == 0) continue;
            String font = BASE + "u" + band;
            String json = new String(files.get(ROOT + "font/" + font + ".json"), StandardCharsets.UTF_8);
            var providers = JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("providers");
            var masks = new HashMap<String, BufferedImage>();
            for (var element : providers) {
                JsonObject provider = element.getAsJsonObject();
                if (!provider.has("height") || provider.get("height").getAsInt() != 16) continue;
                assertEquals(7 - 9 * band, provider.get("ascent").getAsInt());
                readCells(files, provider, masks);
            }
            assertEquals(180, masks.size());
            for (int i = 0; i < 180; i++) {
                int width = 1 << (i % 5);
                int height = 1 << (i / 5 % 4);
                int offset = i / 20;
                Tile tile = INSTANCE.under(width, height, 9 * band + offset);
                assertEquals(font, tile.font().value());
                assertEquals((width + 1) * 4, tile.advance4());
                checkMask(masks.get(lang.get(tile.translationKey())), width, height, offset);
            }
        }
    }

    private static void readCells(Map<String, byte[]> files, JsonObject provider,
                                  Map<String, BufferedImage> masks) throws IOException {
        String path = provider.get("file").getAsString().substring("ultitools:".length());
        var sheet = ImageIO.read(new ByteArrayInputStream(files.get(ROOT + "textures/" + path)));
        var rows = provider.getAsJsonArray("chars");
        assertEquals(rows.size() * 16, sheet.getHeight());
        for (int y = 0; y < rows.size(); y++) {
            String row = rows.get(y).getAsString();
            int size = sheet.getWidth() / row.length();
            assertEquals(sheet.getWidth(), size * row.length());
            for (int x = 0; x < row.length(); x++) {
                var cell = sheet.getSubimage(x * size, y * 16, size, 16);
                assertNull(masks.put(row.substring(x, x + 1), cell));
            }
        }
    }

    private static void checkMask(BufferedImage cell, int width, int height, int top) {
        assertNotNull(cell);
        assertTrue(cell.getWidth() <= 16);
        int right = 0;
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                int pixel = x < cell.getWidth() ? cell.getRGB(x, y) : 0;
                assertEquals(x < width && y >= top && y < top + height ? -1 : 0, pixel);
                if (pixel >>> 24 != 0) right = Math.max(right, x + 1);
            }
        }
        assertEquals(width + 1, right + 1);
    }
}
