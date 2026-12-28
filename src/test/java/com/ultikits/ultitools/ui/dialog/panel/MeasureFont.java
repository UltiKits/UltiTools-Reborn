package com.ultikits.ultitools.ui.dialog.panel;

import com.google.gson.JsonParser;
import javax.imageio.ImageIO;
import java.nio.file.*;
import java.util.zip.ZipFile;

/** Run with the 26.3 client JAR, asset index minecraft/font/include/unifont.json and output path.
 * Bitmap advance is the rightmost ink column (one based) plus one at native scale.
 * Only include the fixed unihex ranges and BMP punctuation actually used here.
 */
final class MeasureFont {
    public static void main(String[] args) throws Exception {
        char[] table = "0".repeat(65536).toCharArray();
        var providers = JsonParser.parseString(Files.readString(Path.of(args[1]))).getAsJsonObject()
                .getAsJsonArray("providers");
        for (var element : providers.get(1).getAsJsonObject().getAsJsonArray("size_overrides")) {
            var range = element.getAsJsonObject();
            int width = range.get("right").getAsInt() - range.get("left").getAsInt() + 1;
            java.util.Arrays.fill(table, range.get("from").getAsString().charAt(0),
                    range.get("to").getAsString().charAt(0) + 1, (char) ('A' + width / 2));
        }
        // Unihex uses '@' + advance to distinguish its half-pixel bold offset.
        table[0x3000] = 'I'; // Blank 16-bit unihex glyph.
        try (var jar = new ZipFile(args[0])) {
            var prefix = "assets/minecraft/";
            var json = jar.getInputStream(jar.getEntry(prefix + "font/include/default.json"));
            var bitmaps = JsonParser.parseString(new String(json.readAllBytes())).getAsJsonObject().getAsJsonArray("providers");
            for (var bitmap : bitmaps.asList().reversed()) {
                var provider = bitmap.getAsJsonObject();
                var path = prefix + "textures/" + provider.get("file").getAsString().substring(10);
                var image = ImageIO.read(jar.getInputStream(jar.getEntry(path)));
                var rows = provider.getAsJsonArray("chars");
                int h = image.getHeight() / rows.size();
                for (int i = 0; i < rows.size(); i++) {
                    var chars = rows.get(i).getAsString().codePoints().toArray();
                    int w = image.getWidth() / chars.length;
                    for (int j = 0; j < chars.length; j++) {
                        int cp = chars[j];
                        if (!(cp >= 33 && cp <= 126 || cp >= 0xa1 && cp <= 0xff || cp >= 0x2010 && cp <= 0x2026 || cp < 65536 && table[cp] != '0')) continue;
                        int ink = 0;
                        for (int x = 0; x < w; x++) for (int y = 0; y < h; y++)
                            if (image.getRGB(j*w+x,i*h+y) >>> 24 != 0) ink = x+1;
                        table[cp] = (char) ('1' + ink);
                    }
                }
            }
        }
        table[32] = '4';
        table[0xa7] = '0'; // Legacy formatting control.
        Files.writeString(Path.of(args[2]), new String(table));
    }
}
