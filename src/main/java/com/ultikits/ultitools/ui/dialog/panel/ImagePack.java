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
    private static final String ROOT = "dialog-images/";
    private static final Gson JSON = new Gson();
    private static final int LIMIT = 2_000_000;

    record Size(int width, int height, int tiles) {}
    static final class Invalid extends IOException {
        Invalid(String reason) { super(reason); }
    }

    Path write(Path dir) throws IOException {
        Path target = dir.resolve(file);
        if (Files.isSymbolicLink(dir) || Files.isSymbolicLink(target)) throw new Invalid("Linked output path for " + file);
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "images-", ".tmp");
        try {
            Files.write(tmp, zip.bytes());
            if (!Arrays.equals(Files.readAllBytes(tmp), zip.bytes())) throw new Invalid("ZIP verification failed for " + file);
            if (Files.isRegularFile(target) && Files.mismatch(tmp, target) == -1) return target;
            return Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(tmp); }
    }

    private static Map<String, byte[]> read(PluginCodeSource source) throws IOException {
        var input = new TreeMap<String, byte[]>();
        if (source.isDirectory()) {
            Path root = source.path().resolve(ROOT);
            try (var paths = Files.walk(root, 2)) {
                for (Path path : (Iterable<Path>)paths::iterator) {
                    if (Files.isSymbolicLink(path)) throw new Invalid("Linked input path: " + label(root.relativize(path).toString()));
                    if (Files.isDirectory(path) && !path.equals(root) && !path.equals(root.resolve("background")))
                        throw new Invalid("Only background/ is allowed under dialog-images/: " + label(root.relativize(path).toString()));
                    if (path.toString().endsWith(".png") && Files.isRegularFile(path))
                        add(input, root.relativize(path).toString().replace(File.separatorChar, '/'), Files.size(path), Files.newInputStream(path));
                }
            }
        } else try (var jar = new ZipFile(source.path().toFile())) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                String path = entry.getName();
                if (path.startsWith(ROOT) && path.endsWith(".png"))
                    add(input, path.substring(ROOT.length()), entry.getSize(), jar.getInputStream(entry));
            }
        }
        return input;
    }

    static ImagePack generate(String owner, PluginCodeSource source) throws IOException {
        if (source == null || (source.isDirectory() && Files.isSymbolicLink(source.path()))) throw new Invalid("No local code source");
        var input = read(source);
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

    private static String label(String path) {
        return path.substring(0, Math.min(128, path.length())).replaceAll("[^a-zA-Z0-9_./ -]", "?");
    }

    private static void limit(String name, String unit, long value, int max) throws Invalid {
        if (value > max) throw new Invalid(name + " has " + value + " " + unit + " (maximum " + max + ")");
    }

    private static void add(Map<String, byte[]> input, String path, long size, InputStream stream) throws IOException {
        try (stream) {
            if (!path.matches("(background/)?[a-z0-9_-]{1,48}\\.png") || input.containsKey(path))
                throw new Invalid(label(path) + " must be unique and match (background/)?[a-z0-9_-]{1,48}\\.png");
            limit(path, "PNGs in pack", input.size()+1, 32);
            limit(path, "PNG bytes", size, LIMIT);
            byte[] data = stream.readNBytes(LIMIT + 1);
            if (data.length > LIMIT) throw new Invalid(path + " has at least " + data.length + " bytes (maximum " + LIMIT + ")");
            limit(path, "total input bytes", data.length + input.values().stream().mapToInt(a -> a.length).sum(), 2 * LIMIT);
            input.put(path, data);
        }
    }

    private static final class Atlas {
        final String namespace;
        final String root;
        final Map<String, byte[]> files = new TreeMap<>();
        final Map<String, String> lang = new TreeMap<>();
        final Map<String, Integer> moves = new TreeMap<>();
        final List<Object> providers = new ArrayList<>();
        final Map<String, Size> sizes = new HashMap<>();
        int pixels;
        int glyphPixels;
        int tiles;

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
            limit(file, "ZIP bytes", archive.bytes().length, LIMIT);
            return new ImagePack(archive, file, namespace, Map.copyOf(sizes));
        }

        private static ByteBuffer header(String name, byte[] data) throws Invalid {
            var buf = ByteBuffer.wrap(data);
            if (data.length < 45 || buf.getLong() != 0x89504e470d0a1a0aL || buf.getInt(8) != 13 || buf.getInt(12) != 0x49484452)
                throw new Invalid("Invalid PNG header: " + name + ".png");
            return buf;
        }

        private static void validateSize(String name, int w, int h, boolean background) throws Invalid {
            int maxW = background ? 1024 : Layout.contentWidth();
            int maxH = background ? 1024 : Layout.contentHeight();
            if (w < 1 || h < 1 || w > maxW || h > maxH)
                throw new Invalid(name + ".png is " + w + "x" + h + " (expected 1x1 to " + maxW + "x" + maxH + ")");
        }

        private void image(String name, byte[] data) throws IOException {
            boolean background = name.startsWith("background/");
            var buf = header(name, data);
            int w = buf.getInt(16);
            int h = buf.getInt(20);
            validateSize(name, w, h, background);
            pixels += w*h;
            limit(name + ".png", "total pixels", pixels, 450000);
            validateChunks(buf, name + ".png");
            var reader = ImageIO.getImageReadersByFormatName("png").next();
            try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
                reader.setInput(stream, true, true);
                BufferedImage image;
                try { image = reader.read(0); }
                catch (IOException | RuntimeException failure) { throw new Invalid("Cannot decode " + name + ".png"); }
                int before = tiles;
                int firstProvider = providers.size();
                int step = background ? 85 : 256;
                for (int y = 0; y < h; y += step)
                    for (int x = 0; x < w; x += step)
                        tile(name, image.getSubimage(x, y, Math.min(step,w-x), Math.min(step,h-y)), x, y, background);
                sizes.put(name, new Size(w, h, providers.size() == firstProvider ? 0 : tiles-before));
            } finally { reader.dispose(); }
        }

        private static void validateChunks(ByteBuffer buf, String name) throws IOException {
            while (buf.remaining() >= 12) {
                int size = buf.getInt();
                int start = buf.position();
                int type = buf.getInt();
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
            int scale = background ? 3 : 1;
            int count = background ? 1 : 9;
            int width = image.getWidth();
            int height = Math.max(7, image.getHeight());
            tiles++;
            glyphPixels += count*width*height;
            limit(name + ".png", "total tiles", tiles, 128);
            limit(name + ".png", "bitmap providers", providers.size()+count, 512);
            limit(name + ".png", "total glyph pixels", glyphPixels, LIMIT);
            int right = 0;
            for (int row = 0; row < image.getHeight(); row++)
                for (int col = width-1; col >= right; col--)
                    if ((rgba(image, col, row) & 255) != 0) { right = col+1; break; }
            if (right == 0) return;
            String path = "font/" + tiles + ".png";
            files.put(root + "textures/" + path, png(image, width, height));
            String left = move(x*scale);
            String back = move(-(x+right)*scale-1);
            for (int dy = 0; dy < count; dy++) {
                String glyph = Character.toString(0xe400 + providers.size());
                providers.add(new TreeMap<>(Map.of("type", "bitmap", "file", namespace + ":" + path,
                        "height", scale*height, "ascent", (background ? 20 : 7)-dy-y*scale, "chars", List.of(glyph))));
                lang.merge(namespace + "." + name.replace('/', '.') + "." + dy, left + glyph + back, String::concat);
            }
        }
    }

    // Keep PNG samples. getRGB brightens linear gray and rounds 16-bit channels.
    private static int rgba(BufferedImage image, int x, int y) {
        var raster = image.getRaster();
        int bits = raster.getSampleModel().getSampleSize(0);
        if (image.getColorModel() instanceof java.awt.image.IndexColorModel || bits < 8)
            return Integer.rotateLeft(image.getRGB(x, y), 8);
        int shift = bits - 8;
        int bands = raster.getNumBands();
        int red = raster.getSample(x, y, 0) >>> shift;
        int rgb = bands <= 2 ? red * 0x010101 : (red << 16)
                | ((raster.getSample(x, y, 1) >>> shift) << 8) | (raster.getSample(x, y, 2) >>> shift);
        int alpha = image.getColorModel().hasAlpha() ? raster.getSample(x, y, bands-1) >>> shift : 255;
        return (rgb << 8) | alpha;
    }

    private static byte[] png(BufferedImage image, int w, int h) throws IOException {
        var raw = ByteBuffer.allocate(h*(4*w+1));
        for (int row = 0; row < image.getHeight(); row++) {
            raw.put((byte)0);
            for (int col = 0; col < w; col++) raw.putInt(rgba(image, col, row));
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
