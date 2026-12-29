package com.ultikits.ultitools.ui.dialog.panel;

import com.google.gson.Gson;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.ui.Layout;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import static java.nio.charset.StandardCharsets.UTF_8;

record ImagePack(PanelPack zip, String file, String namespace, Map<String, Size> sizes) {
    record Size(int width, int height, int tiles) {}
    static final class Invalid extends IOException {
        Invalid(String reason) { super(reason); }
    }
    private static final String ROOT = "dialog-images/";
    private static final Gson JSON = new Gson();
    private static final int LIMIT = 2_000_000;

    Path write(Path dir) throws IOException {
        Path target = dir.resolve(file);
        if (Files.isSymbolicLink(dir) || Files.isSymbolicLink(target)) throw new Invalid("Linked output path");
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "images-", ".tmp");
        try {
            Files.write(tmp, zip.bytes());
            if (!Arrays.equals(Files.readAllBytes(tmp), zip.bytes())) throw new Invalid("ZIP verification failed");
            if (Files.isRegularFile(target) && Files.mismatch(tmp, target) == -1) return target;
            return Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    static ImagePack generate(String owner, PluginCodeSource source) throws IOException {
        if (source == null || Files.isSymbolicLink(source.path())) throw new Invalid("No local code source");
        var input = new TreeMap<String, byte[]>();
        if (source.isDirectory()) {
            Path root = source.path().resolve(ROOT);
            try (var paths = Files.walk(root, 2)) {
                for (Path path : (Iterable<Path>)paths::iterator) {
                    if (Files.isSymbolicLink(path)) throw new Invalid("Linked input path");
                    if (Files.isDirectory(path) && !path.equals(root) && !path.equals(root.resolve("background")))
                        throw new Invalid("Unexpected image directory");
                    if (path.toString().endsWith(".png") && Files.isRegularFile(path))
                        add(input, root.relativize(path).toString().replace(File.separatorChar, '/'), Files.newInputStream(path));
                }
            }
        } else try (var jar = new ZipFile(source.path().toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String path = entry.getName();
                if (path.startsWith(ROOT) && path.endsWith(".png"))
                    add(input, path.substring(ROOT.length()), jar.getInputStream(entry));
            }
        }
        if (input.isEmpty()) throw new Invalid("No PNG in dialog-images");
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException failure) { throw new IOException(failure); }
        String file = HexFormat.of().formatHex(digest.digest(owner.getBytes(UTF_8))) + ".zip";
        digest.update(("v1/" + file).getBytes(UTF_8));
        input.forEach((name, data) -> {
            digest.update(name.getBytes(UTF_8));
            digest.update(ByteBuffer.allocate(4).putInt(data.length).array());
            digest.update(data);
        });
        return new Atlas("uti_" + HexFormat.of().formatHex(digest.digest())).build(file, input);
    }

    private static void add(Map<String, byte[]> input, String path, InputStream stream) throws IOException {
        try (stream) {
            if (!path.matches("(background/)?[a-z0-9_-]{1,48}\\.png") || input.containsKey(path))
                throw new Invalid("Invalid or duplicate PNG name");
            if (input.size() >= 32) throw new Invalid("More than 32 PNGs");
            byte[] data = stream.readNBytes(LIMIT + 1);
            if (data.length > LIMIT || data.length + input.values().stream().mapToInt(a -> a.length).sum() > 2 * LIMIT)
                throw new Invalid("PNG exceeds 2 MB or inputs exceed 4 MB");
            input.put(path, data);
        }
    }

    private static final class Atlas {
        final String namespace, root;
        final Map<String, byte[]> files = new TreeMap<>();
        final Map<String, String> lang = new TreeMap<>();
        final Map<String, Integer> moves = new TreeMap<>();
        final List<Object> providers = new ArrayList<>();
        final Map<String, Size> sizes = new HashMap<>();
        int pixels, glyphPixels, tiles;

        Atlas(String namespace) { this.namespace = namespace; root = "assets/" + namespace + "/"; }

        ImagePack build(String file, Map<String, byte[]> input) throws IOException {
            for (var entry : input.entrySet()) {
                String name = entry.getKey();
                image(name.substring(0, name.length()-4), entry.getValue());
            }
            providers.add(new TreeMap<>(Map.of("type", "space", "advances", moves)));
            files.put(root + "font/images.json", JSON.toJson(Map.of("providers", providers)).getBytes(UTF_8));
            files.put(root + "lang/en_us.json", JSON.toJson(lang).getBytes(UTF_8));
            files.put("pack.mcmeta", "{\"pack\":{\"description\":\"Dialog images\",\"min_format\":90,\"max_format\":9999}}".getBytes(UTF_8));
            PanelPack archive = PanelPack.archive(files);
            if (archive.bytes().length > LIMIT) throw new Invalid("ZIP exceeds 2 MB");
            return new ImagePack(archive, file, namespace, Map.copyOf(sizes));
        }

        private void image(String name, byte[] data) throws IOException {
            boolean background = name.startsWith("background/");
            var buf = ByteBuffer.wrap(data);
            if (data.length < 45 || buf.getLong() != 0x89504e470d0a1a0aL || buf.getInt(8) != 13 || buf.getInt(12) != 0x49484452)
                throw new Invalid("Invalid PNG header: " + name);
            int w = buf.getInt(16), h = buf.getInt(20);
            if (w < 1 || h < 1 || w > (background ? 1024 : Layout.CONTENT_WIDTH)
                    || h > (background ? 1024 : Layout.CONTENT_HEIGHT) || (pixels += w*h) > 450000)
                throw new Invalid(name + " " + w + "x" + h + " exceeds image bounds or 450000 total pixels");
            validateChunks(buf, name);
            var reader = ImageIO.getImageReadersByFormatName("png").next();
            try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
                reader.setInput(stream, true, true);
                BufferedImage image = reader.read(0);
                int before = tiles, step = background ? 85 : 256;
                for (int y = 0; y < h; y += step)
                    for (int x = 0; x < w; x += step)
                        tile(name, image.getSubimage(x, y, Math.min(step,w-x), Math.min(step,h-y)), x, y, background);
                sizes.put(name, new Size(w, h, tiles-before));
            } finally { reader.dispose(); }
        }

        private static void validateChunks(ByteBuffer buf, String name) throws IOException {
            while (buf.remaining() >= 12) {
                int size = buf.getInt(), start = buf.position(), type = buf.getInt();
                if (size < 0 || size > buf.remaining()-4 || type == 0x6163544c
                        || (type == 0x49484452 && start != 12)) break;
                var crc = new CRC32();
                crc.update(buf.array(), start, size+4);
                buf.position(buf.position()+size);
                if (buf.getInt() != (int)crc.getValue()) break;
                if (type == 0x49454e44) {
                    if (size == 0 && !buf.hasRemaining()) return;
                    break;
                }
            }
            throw new Invalid("Damaged or animated PNG: " + name);
        }

        private String move(int distance) {
            String ch = Character.toString(0xe000 + moves.size());
            moves.put(ch, distance);
            return ch;
        }

        private void tile(String name, BufferedImage image, int x, int y, boolean background) throws IOException {
            int scale = background ? 3 : 1, count = background ? 1 : 9;
            int width = image.getWidth(), height = Math.max(7, image.getHeight());
            if (++tiles > 128 || providers.size()+count > 512 || (glyphPixels += count*width*height) > LIMIT)
                throw new Invalid("Too many tiles or glyph pixels: " + name);
            int right = 0;
            for (int row = 0; row < image.getHeight(); row++)
                for (int col = width-1; col >= right; col--)
                    if ((image.getRGB(col, row) >>> 24) != 0) { right = col+1; break; }
            if (right == 0) return;
            String path = "font/" + tiles + ".png";
            files.put(root + "textures/" + path, png(image, width, height));
            String left = move(x*scale), back = move(-(x+right)*scale-1);
            for (int dy = 0; dy < count; dy++) {
                String glyph = Character.toString(0xe400 + providers.size());
                providers.add(new TreeMap<>(Map.of("type", "bitmap", "file", namespace + ":" + path,
                        "height", scale*height, "ascent", (background ? 20 : 7)-dy-y*scale, "chars", List.of(glyph))));
                lang.merge(namespace + "." + name.replace('/', '.') + "." + dy, left + glyph + back, String::concat);
            }
        }
    }

    private static byte[] png(BufferedImage image, int w, int h) throws IOException {
        var raw = ByteBuffer.allocate(h*(4*w+1));
        int[] line = new int[w];
        for (int row = 0; row < image.getHeight(); row++) {
            raw.put((byte)0);
            image.getRGB(0, row, w, 1, line, 0, w);
            for (int color : line) raw.putInt(Integer.rotateLeft(color, 8));
        }
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        out.writeLong(0x89504e470d0a1a0aL);
        chunk(out, "IHDR", ByteBuffer.allocate(13).putInt(w).putInt(h).putShort((short)0x0806).array());
        var compressed = new ByteArrayOutputStream();
        var block = new DataOutputStream(compressed);
        block.writeShort(0x7801);
        for (int i = 0; i < raw.capacity(); i += 65535) {
            int n = Math.min(65535, raw.capacity()-i);
            block.writeByte(i+n == raw.capacity() ? 1 : 0);
            block.writeShort(Short.reverseBytes((short)n));
            block.writeShort(Short.reverseBytes((short)~n));
            block.write(raw.array(), i, n);
        }
        var checksum = new Adler32();
        checksum.update(raw.array());
        block.writeInt((int)checksum.getValue());
        chunk(out, "IDAT", compressed.toByteArray());
        chunk(out, "IEND", new byte[0]);
        return bytes.toByteArray();
    }

    private static void chunk(DataOutputStream out, String type, byte[] data) throws IOException {
        var crc = new CRC32();
        crc.update(type.getBytes(UTF_8));
        crc.update(data);
        out.writeInt(data.length);
        out.writeBytes(type);
        out.write(data);
        out.writeInt((int)crc.getValue());
    }
}
