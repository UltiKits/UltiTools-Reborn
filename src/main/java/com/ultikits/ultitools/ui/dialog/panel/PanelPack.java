package com.ultikits.ultitools.ui.dialog.panel;

import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;
import org.jetbrains.annotations.ApiStatus;

/** The translation dictionary is the drawing protocol. Bump its version for any asset change. */
@ApiStatus.Internal
public record PanelPack(byte[] bytes, String sha1) {
    public static final UUID ID = UUID.fromString("34a5b37c-78cd-4705-bb56-9050bda39764");
    public static final int VERSION = 1;
    public static final String FILE_NAME = "ultitools-dialog-panel-" + VERSION + ".zip";
    static final String PREFIX = "ultitools.p" + VERSION + ".";
    static final String FONT = "panel" + VERSION;
    static final int WIDTH = 302;
    private static final String ROOT = "assets/ultitools/";
    private static final Gson JSON = new Gson();

    public PanelPack { bytes = bytes.clone(); }
    @Override public byte[] bytes() { return bytes.clone(); }

    public static PanelPack generate() throws IOException {
        var files = new TreeMap<String, byte[]>();
        var lang = new TreeMap<String, String>();
        addFont(files, lang);
        addBands(lang);
        files.put(ROOT + "lang/en_us.json", json(lang));
        files.put("pack.mcmeta", json(Map.of("pack", new TreeMap<>(Map.of("description", "UltiTools panels",
                "min_format", 90, "max_format", 9999)))));
        return archive(files);
    }

    private static void addFont(Map<String, byte[]> files, Map<String, String> lang) throws IOException {
        var providers = new ArrayList<Object>();
        var advances = new TreeMap<String, Number>();
        for (int n = -WIDTH; n <= WIDTH; n++) {
            advances.put(move(n), n);
            lang.put(PREFIX + n, move(n));
        }
        advances.put(move(WIDTH+1), 0.5);
        lang.put(PREFIX + "half", move(WIDTH+1));
        providers.add(new TreeMap<>(Map.of("type", "space", "advances", advances)));
        for (Tile tile : Tile.values()) {
            for (int size : List.of(1, 8, 64)) {
                String file = "font/" + tile.ordinal() + "_" + size + ".png";
                files.put(ROOT + "textures/" + file, tile.png(size));
                providers.add(new TreeMap<>(Map.of("type", "bitmap", "file", "ultitools:" + file,
                        "height", tile.height, "ascent", tile.ascent, "chars", List.of(tile.glyph(size)))));
            }
        }
        files.put(ROOT + "font/" + FONT + ".json", json(Map.of("providers", providers)));
    }

    private static void addBands(Map<String, String> lang) {
        // Each line advances 304, including the peak before the final bitmap backstep.
        lang.put(PREFIX + "top", move(1) + Tile.LINE.strip(WIDTH) + move(1) + "\n");
        lang.put(PREFIX + "pad", move(1) + Tile.BODY.strip(WIDTH) + move(1) + "\n");
        for (var tile : List.of(Tile.BODY, Tile.END))
            lang.put(PREFIX + tile, move(1) + tile.strip(WIDTH) + move(-294));
        for (int cols = 1; cols <= 3; cols++) {
            int w = buttonWidth(cols);
            lang.put(PREFIX + "b" + cols, move(1-w/2) + Tile.FACE.strip(w-2) + move(w/2-w+1));
            for (int i = 0; i < cols; i++) {
                for (int count = i+1; count <= cols; count++) {
                    int margin = 8 + (cols-count)*(w+2)/2;
                    int left = i == 0 ? margin : 1;
                    int right = i+1 == count ? margin : 1;
                    for (boolean last : List.of(false, true)) {
                        Tile side = last ? Tile.LAST : Tile.ROW;
                        String band = move(-w/2-left) + side.strip(left) + move(w)
                                + side.strip(right) + move(w/2-w-right);
                        if (!last) band += move(-w/2) + Tile.JOIN.strip(w) + move(w/2-w);
                        lang.put(PREFIX + bandKey(cols, i, count, last), band);
                    }
                }
            }
        }
    }

    private static PanelPack archive(Map<String, byte[]> files) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            for (var file : files.entrySet()) {
                var entry = new ZipEntry(file.getKey());
                entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
                entry.setMethod(ZipEntry.STORED);
                byte[] data = file.getValue();
                entry.setSize(data.length);
                var crc = new CRC32();
                crc.update(data);
                entry.setCrc(crc.getValue());
                zip.putNextEntry(entry);
                zip.write(data);
                zip.closeEntry();
            }
        }
        byte[] bytes = out.toByteArray();
        try {
            // Minecraft requires SHA-1 for the resource pack identifier. It provides no authentication.
            var digest = MessageDigest.getInstance("SHA-1"); // nosemgrep
            return new PanelPack(bytes, HexFormat.of().formatHex(digest.digest(bytes)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
    }

    static int buttonWidth(int cols) { return (WIDTH - 16 - 2*(cols-1))/cols; }
    static String bandKey(int cols, int column, int count, boolean last) {
        return (last ? "l" : "r") + cols + column + count;
    }

    private static String move(int n) { return Character.toString(0xe200 + n); }
    private static byte[] json(Object value) { return JSON.toJson(value).getBytes(StandardCharsets.UTF_8); }

    @ApiStatus.Internal
    private enum Tile {
        LINE(9, 7), BODY(9, 7), END(23, 7), FACE(18, 12), ROW(22, 13), LAST(20, 13), JOIN(2, -7);
        final int height;
        final int ascent;
        Tile(int height, int ascent) { this.height = height; this.ascent = ascent; }

        String glyph(int size) { return Character.toString(0xe400 + ordinal()*80 + size); }

        String strip(int width) {
            int remaining = width;
            var text = new StringBuilder();
            for (int size : List.of(64, 8, 1)) {
                text.append((glyph(size) + move(-1)).repeat(remaining / size));
                remaining %= size;
            }
            return text.toString();
        }

        // Grayscale PNG with a single uncompressed DEFLATE block, independent of system zlib.
        byte[] png(int width) throws IOException {
            var image = new ByteArrayOutputStream();
            var out = new DataOutputStream(image);
            out.writeLong(0x89504e470d0a1a0aL);
            chunk(out, "IHDR", new byte[]{0,0,0,(byte)width,0,0,0,(byte)height,8,0,0,0,0});
            byte[] raw = new byte[height*(width+1)];
            for (int y = 0; y < height; y++) {
                int tone = switch (this) {
                    case FACE -> 255 - 4*y;
                    case LINE -> y < 2 ? 255 : 155;
                    default -> 255;
                };
                Arrays.fill(raw, y*(width+1)+1, (y+1)*(width+1), (byte)tone);
            }
            var checksum = new Adler32();
            checksum.update(raw);
            var data = new ByteArrayOutputStream();
            var z = new DataOutputStream(data);
            z.write(new byte[]{120,1,1});
            z.writeShort(Short.reverseBytes((short)raw.length));
            z.writeShort(Short.reverseBytes((short)~raw.length));
            z.write(raw);
            z.writeInt((int)checksum.getValue());
            chunk(out, "IDAT", data.toByteArray());
            chunk(out, "IEND", new byte[0]);
            return image.toByteArray();
        }

        private static void chunk(DataOutputStream out, String name, byte[] data) throws IOException {
            var crc = new CRC32();
            crc.update(name.getBytes(StandardCharsets.US_ASCII));
            crc.update(data);
            out.writeInt(data.length);
            out.writeBytes(name);
            out.write(data);
            out.writeInt((int)crc.getValue());
        }
    }
}
