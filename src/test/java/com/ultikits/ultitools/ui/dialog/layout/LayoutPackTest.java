package com.ultikits.ultitools.ui.dialog.layout;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.ui.dialog.panel.PanelPack;
import com.ultikits.ultitools.ui.layout.FontSize;
import java.io.*;
import java.security.MessageDigest;
import static java.nio.charset.StandardCharsets.UTF_8;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.ultikits.ultitools.ui.dialog.layout.LayoutSprites.*;

class LayoutPackTest {
    @Test void interfaceSymbolsFollowEveryMainFontShift() {
        String symbols = "…⋯▲▼◀▶△▽✓✔✕✖×●○■□◆◇★☆♥♡→←↑↓•·—–※№℃￥€©®♪☀+−÷≤≥∞";
        for (var size : FontSize.values()) for (int dy = -4; dy <= 4; dy++) {
            var runs = LayoutFonts.INSTANCE.runs("A" + symbols + "中", size, false, dy);
            assertEquals(1, runs.size(), () -> runs.toString());
            var run = runs.getFirst();
            assertEquals("A" + symbols + "中", run.text());
            assertEquals(0, run.residualY());
            assertEquals(BASE + "t" + (size.pixels() - 3) + "_" + dy, run.font().value());
        }
    }

    @Test void controlSheetsPreserveEveryCornerAndStretchOnlyTheMiddle() throws IOException {
        var original = ImageIO.read(new ByteArrayInputStream(asset("control-caps.png")));
        var masks = ImageIO.read(new ByteArrayInputStream(asset("control-masks.png")));
        for (int[] spec : new int[][]{{20,30,36,60,66,90,96},{38,48,54,78,84,114},{56,66,72,102,132}}) {
            int height = spec[0];
            for (int i=1; i<spec.length; i++) {
                String suffix = height+"_"+spec[i]+".png";
                var caps = ImageIO.read(new ByteArrayInputStream(asset("control-caps"+suffix)));
                var strips = ImageIO.read(new ByteArrayInputStream(asset("control-masks"+suffix)));
                assertEquals(spec[i]+7,caps.getHeight());
                assertEquals(caps.getHeight(),strips.getHeight());
                for (int y=0; y<caps.getHeight(); y++) {
                    int source = y<10 ? y : y<height-10 ? 9 : y-height+20;
                    for (int x=0; x<486; x++) {
                        if (x>=36 && x<54) continue;
                        int expected = original.getRGB(x,source);
                        if (y==caps.getHeight()-1) {
                            expected = x%9==2 ? 0x5dad30+height : original.getRGB(x,132);
                        }
                        assertEquals(expected,caps.getRGB(x<36 ? x : x-18,y));
                    }
                    if (height==20) {
                        for (int x=0; x<440; x++) assertEquals(masks.getRGB(x,y),strips.getRGB(x,y));
                    } else {
                        for (int x=0; x<88; x++) {
                            assertEquals(masks.getRGB(220+x,source),strips.getRGB(x%22,y));
                            assertEquals(masks.getRGB(330+x,source),strips.getRGB(22+x%22,y));
                        }
                        int end = height+(spec[i]==height+10 ? 14 : 10);
                        assertEquals(y>=height && y<end ? 255 : 0,strips.getRGB(65,y)>>>24);
                    }
                }
            }
        }
    }

    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    @Test void itemSheetMapsEveryDrawingToItsGlyphAtAllNineOffsets() throws IOException {
        var files = new TreeMap<String,byte[]>();
        var lang = new TreeMap<String,String>();
        INSTANCE.write(files,lang);
        var sheet = ImageIO.read(new ByteArrayInputStream(files.get(ROOT+"textures/"+BASE+"item/icons.png")));
        var ids = new String(asset("item/icons.txt"),UTF_8).split("\\s+");
        assertEquals(80,ids.length);
        var pixels = new HashSet<String>();
        for (int i=0; i<ids.length; i++) {
            if (ids[i].equals("-")) continue;
            int[] cell = sheet.getRGB(i%10*16,i/10*16,16,16,null,0,16);
            assertTrue(pixels.add(Arrays.toString(cell)), ids[i]);
            int right = 0;
            for (int j=0; j<cell.length; j++) if ((cell[j]>>>24)!=0) right = Math.max(right,j%16+1);
            assertTrue(right>0,ids[i]);
            assertEquals(4*(right+1),INSTANCE.item16(ids[i],0).orElseThrow().advance4(),ids[i]);
        }
        assertEquals(77,pixels.size());
        for (int dy=0; dy<9; dy++) {
            var font = BASE+"g"+dy;
            var json = new String(files.get(ROOT+"font/"+font+".json"),UTF_8);
            var providers = JsonParser.parseString(json).getAsJsonObject().getAsJsonArray("providers");
            var provider = providers.asList().stream().map(p -> p.getAsJsonObject())
                    .filter(p -> p.has("file") && p.get("file").getAsString().equals("ultitools:"+BASE+"item/icons.png"))
                    .findFirst().orElseThrow();
            assertEquals(16,provider.get("height").getAsInt());
            assertEquals(7-dy,provider.get("ascent").getAsInt());
            var rows = provider.getAsJsonArray("chars");
            for (int i=0; i<ids.length; i++) {
                if (ids[i].equals("-")) continue;
                Tile tile = INSTANCE.item16(ids[i],dy).orElseThrow();
                assertEquals(font,tile.font().value(),ids[i]);
                assertEquals(lang.get(tile.translationKey()),rows.get(i/10).getAsString().substring(i%10,i%10+1),ids[i]);
            }
        }
    }

    @Test void checkAssets() throws Exception {
        var files = new LinkedHashMap<String,byte[]>();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(PanelPack.generate().bytes()))) {
            for (var e=zip.getNextEntry(); e!=null; e=zip.getNextEntry()) {
                assertNull(files.put(e.getName(),zip.readAllBytes()));
            }
        }
        assertEquals(new ArrayList<>(new TreeSet<>(files.keySet())),new ArrayList<>(files.keySet()));
        String font = ROOT+"font/"+BASE;
        assertEquals("7bcba86d02d4c391e6f30154b79642bba62836b4821fc4ef9fa01027ce434850",hash(files.get(font+"main.ttf")));
        assertEquals("fd51ab2acdcaa5f61ba45f899a79b879fdbd21f61f0020399d5f22286521ea6b",hash(files.get(font+"extra.ttf")));
        assertEquals("071213d97910aaa9c28d06a535c44d660da348a9bc18132a7b6130612f5c7e77",hash(asset("widths.bin")));
        assertTrue(new String(files.get(ROOT+"OFL.txt"),UTF_8).contains("Adobe"));
        assertTrue(new String(files.get(ROOT+"UNICODE.txt"),UTF_8).contains("Unicode"));
        var lang = JsonParser.parseString(new String(files.get(ROOT+"lang/en_us.json"),UTF_8)).getAsJsonObject();
        long decoded = 0;
        long itemBytes = 0;
        int main=0;
        var extra = new TreeSet<String>();
        int icons=0;
        for (var e : files.entrySet()) {
            if (!e.getKey().startsWith(ROOT+"font/") || !e.getKey().endsWith(".json")) continue;
            var providers = JsonParser.parseString(new String(e.getValue(),UTF_8)).getAsJsonObject().getAsJsonArray("providers");
            for (var element : providers) {
                var p = element.getAsJsonObject();
                if (!p.has("file")) continue;
                String file = p.get("file").getAsString();
                if ("ttf".equals(p.get("type").getAsString())) {
                    assertEquals(4,p.get("oversample").getAsInt());
                    assertTrue(files.containsKey(ROOT+"font/"+file.substring(10)));
                    if (file.endsWith("main.ttf")) main++;
                    else {
                        assertEquals("ultitools:"+BASE+"extra.ttf",file);
                        int size = p.get("size").getAsInt();
                        double shift = p.getAsJsonArray("shift").get(1).getAsDouble();
                        int dy = (int) Math.round(shift+3-size*0.38);
                        assertEquals(dy-3+size*0.38,shift,1e-6);
                        assertEquals(font+(size == 10 ? "t9_" : "t8_")+dy+".json",e.getKey());
                        assertTrue(extra.add(size+"_"+dy));
                    }
                    continue;
                }
                int height = p.get("height").getAsInt();
                int ascent = p.get("ascent").getAsInt();
                assertTrue(ascent <= height);
                if (file.startsWith("minecraft:")) {
                    icons++;
                    assertTrue(providers.size() <= 128);
                    assertEquals(16,height);
                    String name = file.substring(file.indexOf('/')+1,file.length()-4);
                    Tile tile = INSTANCE.item16(name,7-ascent).orElseThrow();
                    assertEquals(ROOT+"font/"+tile.font().value()+".json",e.getKey());
                    assertEquals(lang.get(tile.translationKey()).getAsString(),p.getAsJsonArray("chars").get(0).getAsString());
                    assertTrue(file.matches("minecraft:(item|block)/[a-z0-9_]+[.]png"));
                } else {
                    long bytes = checkBitmap(files, file, p.getAsJsonArray("chars"), height);
                    if (file.equals("ultitools:"+BASE+"item/icons.png")) itemBytes += bytes;
                    else decoded += bytes;
                }
            }
        }
        checkPlates(files);
        assertEquals(36,main);
        assertEquals(Set.of("8_-4","8_-2","8_0","8_2","8_4","10_-3","10_0","10_3"),extra);
        assertEquals(3*1984,icons);
        assertTrue(decoded <= 74_000_000L, "Original bitmap providers decode to " + decoded + " bytes");
        assertEquals(9L * 160 * 128 * 4, itemBytes);
        long total = decoded + itemBytes;
        assertTrue(total <= 74_000_000L, "Pack bitmap providers decode to " + total + " bytes");
        assertThrows(IllegalArgumentException.class, () -> INSTANCE.tile("click/1x128",0));
    }

    private static void checkPlates(Map<String,byte[]> files) throws IOException {
        for (int i=1; i<=18; i++) {
            Tile tile = INSTANCE.tile("plate/"+i,0);
            assertEquals(636,tile.advance4());
            assertEquals(9*i+8,tile.height());
            var image = ImageIO.read(new ByteArrayInputStream(files.get(ROOT+"textures/"+BASE+"plate/"+i+".png")));
            assertEquals(474,image.getWidth());
            assertEquals(tile.height(),image.getHeight());
            assertEquals(0,image.getRGB(158,0) >>> 24);
            assertEquals(-1,image.getRGB(162,0));
            assertEquals(-1,image.getRGB(473,4));
            assertEquals(0,image.getRGB(0,0) >>> 24);
            assertEquals(-1,image.getRGB(4,0));
        }
    }

    private static long checkBitmap(Map<String,byte[]> files, String file, JsonArray grid, int height)
            throws IOException {
        var image = ImageIO.read(new ByteArrayInputStream(files.get(ROOT+"textures/"+file.substring(10))));
        String first = grid.get(0).getAsString();
        int cols = first.codePointCount(0,first.length());
        assertEquals(0,image.getWidth()%cols,file);
        assertEquals(0,image.getHeight()%grid.size(),file);
        assertTrue(image.getWidth()/cols <= 256 && image.getHeight()/grid.size() <= 256,file);
        // Each bitmap provider retains its own RGBA image, even for repeated paths.
        long bytes = 4L * image.getWidth() * image.getHeight();
        if (!file.startsWith("ultitools:"+BASE+"c/") && !file.startsWith("ultitools:"+BASE+"r/")) return bytes;
        assertEquals(file.contains("/c/") ? 1 : 255,image.getRGB(0,0) >>> 24);
        double width = (double) image.getWidth()*height/image.getHeight();
        assertTrue(width == Math.rint(width) || (file.contains("/c/") && width < 0.5));
        return bytes;
    }

    @Test void archiveStoresArbitraryPayloadsInOrder() throws Exception {
        byte[] archive = PanelPack.archive(Map.of("z.ttf",new byte[]{1},"a",new byte[0])).bytes();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            assertEquals("a",zip.getNextEntry().getName());
            assertEquals(ZipEntry.STORED,zip.getNextEntry().getMethod());
            assertArrayEquals(new byte[]{1},zip.readAllBytes());
            assertNull(zip.getNextEntry());
        }
    }
}
