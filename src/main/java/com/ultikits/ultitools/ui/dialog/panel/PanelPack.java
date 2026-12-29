package com.ultikits.ultitools.ui.dialog.panel;

import com.google.gson.Gson;
import com.ultikits.ultitools.ui.dialog.layout.LayoutSprites;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import com.ultikits.ultitools.ui.dialog.layout.LayoutFonts;
import java.util.*;
import java.util.zip.*;
import org.jetbrains.annotations.ApiStatus;

/** The translation dictionary is the drawing protocol. Bump its version for any asset change. */
@ApiStatus.Internal
public record PanelPack(byte[] bytes, String sha1) {
    public static final UUID ID = UUID.fromString("34a5b37c-78cd-4705-bb56-9050bda39764");
    public static final int VERSION = 2;
    public static final String FILE_NAME = "ultitools-dialog-panel-" + VERSION + ".zip";
    static final String PREFIX = "ultitools.p" + VERSION + ".";
    static final String FONT = "panel" + VERSION;
    static final int WIDTH = 326;
    private static final String ROOT = "assets/ultitools/";
    private static final Gson JSON = new Gson();

    public PanelPack { bytes = bytes.clone(); }
    @Override public byte[] bytes() { return bytes.clone(); }

    public static PanelPack generate() throws IOException {
        var files = new TreeMap<String, byte[]>();
        var lang = new TreeMap<String, String>();
        addFont(files, lang);
        var compressed = LayoutFonts.write(files);
        files.put(ROOT + "lang/en_us.json", new byte[0]);
        LayoutSprites.INSTANCE.write(files, lang);
        files.put(ROOT + "lang/en_us.json", json(lang));
        var version = List.of(97,1);
        var overlay = new TreeMap<>(Map.of("directory","trial","min_format",version,"max_format",version));
        files.put("pack.mcmeta", json(new TreeMap<>(Map.of("pack", new TreeMap<>(Map.of("description", "UltiTools panels",
                "min_format", 90, "max_format", 9999)), "overlays", Map.of("entries",List.of(overlay))))));
        for (String file : List.of("position_tex_color.vsh","position_tex_color.fsh","text.vsh","text.fsh","gui.vsh")) {
            try (var stream = PanelPack.class.getResourceAsStream("/dialog-assets/trial/"+file)) {
                files.put("trial/assets/minecraft/shaders/core/"+file, Objects.requireNonNull(stream).readAllBytes());
            }
        }
        try (var stream = PanelPack.class.getResourceAsStream("/dialog-assets/trial/shape.png")) {
            files.put(ROOT + "textures/font/shape.png", Objects.requireNonNull(stream).readAllBytes());
        }
        var glyph = new TreeMap<>(Map.of("type", "bitmap", "file", "ultitools:font/shape.png",
                "height", 132, "ascent", 7, "chars", List.of("\uE901")));
        files.put(ROOT + "font/shape.json", json(Map.of("providers", List.of(glyph))));
        String dictionary = ROOT+"lang/en_us.json";
        byte[] bytes = files.get(dictionary);
        var crc = new CRC32();
        crc.update(bytes);
        try (var out = new ByteArrayOutputStream(); var deflater = new Deflater(9,true);
             var zip = new DeflaterOutputStream(out,deflater)) {
            zip.write(bytes);
            zip.finish();
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt((int)crc.getValue()).putInt(bytes.length).array());
            files.put(dictionary,out.toByteArray());
            compressed.add(dictionary);
        }
        return archive(files, compressed);
    }

    private static void addFont(Map<String, byte[]> files, Map<String, String> lang) throws IOException {
        var providers = new ArrayList<Object>();
        var advances = new TreeMap<String, Number>();
        for (int distance = -WIDTH; distance <= WIDTH; distance++) {
            advances.put(move(distance), distance);
            lang.put(PREFIX + distance, move(distance));
        }
        advances.put(move(WIDTH+1), 0.5);
        lang.put(PREFIX + "half", move(WIDTH+1));
        providers.add(new TreeMap<>(Map.of("type", "space", "advances", advances)));
        var tiles = new Tiles(files, providers);
        var sheet = new StringBuilder();
        var frame = new StringBuilder();
        for (int row = 0; row < 12; row++) {
            int ascent = 20 - row*192;
            String half = tiles.tile(162, 192, ascent, 228);
            String edge = tiles.tile(1, 192, ascent, 255);
            sheet.append(half.repeat(2)).append(move(-324));
            frame.append(move(-1)).append(edge).append(move(324)).append(edge).append(move(-325));
        }
        lang.put(PREFIX + "sheet", sheet.toString());
        lang.put(PREFIX + "frame", frame + tiles.tile(162, 1, -12, 255).repeat(2) + move(-324));
        lang.put(PREFIX + "footer", move(-162) + tiles.tile(162, 1, 20, 255).repeat(2) + move(-162));
        lang.put(PREFIX + "stripe", tiles.tile(2, 18, 12, 255));
        for (int cols = 1; cols <= 3; cols++) {
            int half = buttonWidth(cols)/2 - 2;
            lang.put(PREFIX + "shine" + cols, tiles.tile(half, 1, 12, 255).repeat(2) + move(-2*half));
            lang.put(PREFIX + "face" + cols, tiles.tile(half, 17, 11, 255).repeat(2) + move(-2*half));
        }
        files.put(ROOT + "font/" + FONT + ".json", json(Map.of("providers", providers)));
    }

    public static PanelPack archive(Map<String, byte[]> files) throws IOException {
        return archive(files, Set.of());
    }

    // ZIP32, UTF-8 names and a fixed DOS date. Copy raw DEFLATE streams without invoking host zlib.
    private static PanelPack archive(Map<String,byte[]> files, Set<String> compressed) throws IOException {
        if (files.size() >= 65535) throw new IOException("Too many pack entries");
        var out = new ByteArrayOutputStream();
        var directory = new ByteArrayOutputStream();
        for (var file : new TreeMap<>(files).entrySet()) {
            byte[] name = file.getKey().getBytes(StandardCharsets.UTF_8);
            byte[] data = file.getValue();
            if (name.length > 65535) throw new IOException("Pack path too long");
            boolean raw = compressed.contains(file.getKey());
            int length = data.length - (raw ? 8 : 0);
            var header = ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN);
            header.putShort((short)20).putShort((short)0x800).putShort((short)(raw ? 8 : 0)).putInt(0x28210000);
            if (raw) {
                header.put(data,length,4).putInt(length).put(data,length+4,4);
            } else {
                var crc = new CRC32();
                crc.update(data);
                header.putInt((int)crc.getValue()).putInt(length).putInt(length);
            }
            header.putShort((short)name.length).putShort((short)0);
            directory.write(ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN).putInt(0x02014b50)
                    .putShort((short)20).put(header.array()).position(42).putInt(out.size()).array());
            directory.write(name);
            out.write(new byte[]{80,75,3,4});
            out.write(header.array());
            out.write(name);
            out.write(data,0,length);
        }
        int offset = out.size();
        directory.writeTo(out);
        out.write(ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN).putInt(0x06054b50).putInt(0)
                .putShort((short)files.size()).putShort((short)files.size()).putInt(directory.size()).putInt(offset).array());
        byte[] bytes = out.toByteArray();
        try {
            // Minecraft requires SHA-1 for the resource pack identifier. It provides no authentication.
            var digest = MessageDigest.getInstance("SHA-1"); // nosemgrep
            return new PanelPack(bytes, HexFormat.of().formatHex(digest.digest(bytes)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IOException(ex);
        }
    }

    public static byte[] white(int width, int height, int rows, int alpha) throws IOException {
        return Tiles.png(width, height, rows, alpha);
    }

    static int buttonWidth(int cols) { return (286 - 2*(cols-1))/cols; }

    private static String move(int distance) { return Character.toString(0xe200 + distance); }
    private static byte[] json(Object value) { return JSON.toJson(value).getBytes(StandardCharsets.UTF_8); }

    @ApiStatus.Internal
    private record Tiles(Map<String, byte[]> files, List<Object> providers) {
        String tile(int width, int rows, int ascent, int alpha) throws IOException {
            // Pad short rules with transparent rows. Bitmap ascent cannot exceed height.
            int height = Math.max(rows, ascent);
            String file = "font/" + width + "_" + height + "_" + alpha + ".png";
            String path = ROOT + "textures/" + file;
            int scale = width == 162 && rows == 192 ? 6 : 1; // Uniform fill with the same display aspect ratio.
            if (!files.containsKey(path)) files.put(path, png(width/scale, height/scale, rows/scale, alpha));
            String glyph = Character.toString(0xe400 + providers.size());
            providers.add(new TreeMap<>(Map.of("type", "bitmap", "file", "ultitools:" + file,
                    "height", height, "ascent", ascent, "chars", List.of(glyph))));
            return glyph + move(-1);
        }

        // White with alpha, one uncompressed DEFLATE block independent of system zlib.
        private static byte[] png(int width, int height, int rows, int alpha) throws IOException {
            var image = new ByteArrayOutputStream();
            var out = new DataOutputStream(image);
            out.writeLong(0x89504e470d0a1a0aL);
            chunk(out, "IHDR", new byte[]{0,0,0,(byte)width,0,0,0,(byte)height,8,4,0,0,0});
            byte[] raw = new byte[height*(2*width+1)];
            for (int row = 0; row < rows*(2*width+1); row += 2*width+1) {
                for (int pixel = row+1; pixel < row+2*width+1; pixel += 2) {
                    raw[pixel] = (byte)255;
                    raw[pixel+1] = (byte)alpha;
                }
            }
            var checksum = new Adler32();
            checksum.update(raw);
            var data = new ByteArrayOutputStream();
            var block = new DataOutputStream(data);
            block.write(new byte[]{120,1,1});
            block.writeShort(Short.reverseBytes((short)raw.length));
            block.writeShort(Short.reverseBytes((short)~raw.length));
            block.write(raw);
            block.writeInt((int)checksum.getValue());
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
