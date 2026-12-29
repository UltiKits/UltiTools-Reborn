package com.ultikits.ultitools.ui.dialog.layout;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChartAssetsTest {
    @Test void everyRegisteredTileExistsAndRunsCoverAllDegrees() {
        var sprites = mock(LayoutSprites.class);
        var tiles = new HashSet<String>();
        var runs = new HashSet<String>();
        doAnswer(call -> {
            String path = call.getArgument(0);
            int px = call.getArgument(1);
            int size = call.getArgument(2);
            List<String> ids = call.getArgument(3);
            var image = ImageIO.read(Path.of("src/main/dialog-assets", path).toFile());
            assertEquals(2 * size, px);
            int columns = image.getWidth() / px;
            assertEquals(ids.size(), columns * (image.getHeight() / px));
            for (int i = 0; i < ids.size(); i++) {
                if (ids.get(i).isEmpty()) continue;
                assertTrue(tiles.add(ids.get(i)));
                assertTrue(hasInk(image, px, i % columns, i / columns), ids.get(i));
                if (ids.get(i).startsWith("chart/line/")) {
                    String[] parts = ids.get(i).split("/");
                    boolean vertical = parts[2].equals("1");
                    int length = 2 * Integer.parseInt(parts[3]);
                    int phase = Integer.parseInt(parts[4]);
                    int delta = Integer.parseInt(parts[5]);
                    int dx = vertical ? delta : length;
                    int dy = vertical ? length * Integer.parseInt(parts[6]) : delta;
                    int x = i % columns * px + 1 + (vertical ? phase : 0);
                    int y = i / columns * px + 1 + (vertical ? 0 : phase) - Math.min(dy, 0);
                    for (int k = 0; k < 2; k++) {
                        for (int j = 0; j < 2; j++) {
                            assertEquals(255, image.getRGB(x+k, y+j) >>> 24, ids.get(i));
                            assertEquals(255, image.getRGB(x+k+dx, y+j+dy) >>> 24, ids.get(i));
                        }
                    }
                }
            }
            return null;
        }).when(sprites).registerAtlas(anyString(), anyInt(), anyInt(), anyList());
        doAnswer(call -> {
            List<String> members = call.getArgument(1);
            assertEquals(8, members.size());
            assertEquals(members.getFirst() + "/8", call.getArgument(0));
            members.forEach(id -> assertTrue(tiles.contains(id) && runs.add(id)));
            return null;
        }).when(sprites).registerRun(anyString(), anyList());
        ChartAssets.register(sprites);
        assertEquals(1195, tiles.size());
        assertEquals(720, runs.size());
    }

    private boolean hasInk(java.awt.image.BufferedImage image, int px, int column, int row) {
        for (int x = 0; x < px; x++) {
            for (int y = 0; y < px; y++) {
                if (image.getRGB(column * px + x, row * px + y) >>> 24 > 0) return true;
            }
        }
        return false;
    }

    private int size(LayoutSprites catalog) throws java.io.IOException {
        var files = new java.util.TreeMap<String, byte[]>();
        var lang = new java.util.TreeMap<String, String>();
        catalog.write(files, lang);
        files.put("assets/ultitools/lang/en_us.json", new com.google.gson.Gson().toJson(lang)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return com.ultikits.ultitools.ui.dialog.panel.PanelPack.archive(files).bytes().length;
    }

    @Test void includesRunTextAndAllOffsetsInPackDelta() throws java.io.IOException {
        int base = size(new LayoutSprites(s -> {}));
        int charts = size(new LayoutSprites(ChartAssets::register));
        System.out.printf("Chart sprites %d - %d = %d bytes%n", charts, base, charts - base);
        assertTrue(charts > base && charts - base <= 160_000);
    }
}
