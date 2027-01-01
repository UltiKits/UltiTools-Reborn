package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.ui.layout.*;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import java.util.logging.Level;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

class ImagePackTest {
    private static final String GRAY8 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAACklEQVR4nGNoAAAAggCBd81ytgAAAABJRU5ErkJggg==";

    @TempDir Path root;
    final String key = "module:Harbor";

    Path picture(String name, int w, int h) throws IOException {
        Path png = root.resolve("dialog-images").resolve(name + ".png");
        Files.createDirectories(png.getParent());
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        // nosemgrep: java.lang.security.audit.crypto.weak-random.weak-random -- deterministic test pixels.
        var pixels = new Random(123).ints(w*h).toArray();
        image.setRGB(0, 0, w, h, pixels, 0, w);
        ImageIO.write(image, "png", png.toFile());
        return png;
    }

    ImagePack generate() throws IOException {
        return ImagePack.generate(key, PluginCodeSource.fromPath(root));
    }

    private int pixel(String data) throws IOException {
        var png = Files.createDirectories(root.resolve("dialog-images")).resolve("badge.png");
        Files.write(png, Base64.getDecoder().decode(data));
        var pack = generate();
        try (var zip = new ZipFile(pack.write(root.resolve("out")).toFile())) {
            var tile = zip.getEntry("assets/" + pack.namespace() + "/textures/font/1.png");
            return ImageIO.read(zip.getInputStream(tile)).getRGB(0, 0);
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "8,255," + GRAY8,
            "16,255,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABEAAAAABq7kcWAAAAC0lEQVR4nGNoaAAAAYMBARg1IhUAAAAASUVORK5CYII=",
            "8,64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR4nGNocAAAAUMAwV/UlQ0AAAAASUVORK5CYII=",
            "16,64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABEAQAAADljNBBAAAADUlEQVR4nGNoaHBwAAAERQGBHceivwAAAABJRU5ErkJggg=="
    })
    void grayscaleMatchesRgb(int depth, int alpha, String data) throws IOException {
        int rgb = pixel("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNoaGgAAAMEAYFL09IQAAAAAElFTkSuQmCC");
        assertThat(rgb).isEqualTo(0xff808080);
        assertThat(pixel(data)).as("%s-bit gray", depth).isEqualTo((alpha << 24) | (rgb & 0xffffff));
    }

    @Test void rgb16UsesHighBytes() throws IOException {
        // Channels are 0x00ff, rounded conversion would turn them into 1.
        assertThat(pixel("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABEAIAAADA54+dAAAADElEQVR4nGNg+A+CAAj+Av5GJ00oAAAAAElFTkSuQmCC"))
                .isEqualTo(0xff000000);
    }

    @Test void reportNameAndActualLimit() throws IOException {
        var path = picture("Badge", 1, 1);
        assertThatThrownBy(this::generate).hasMessageContainingAll("Badge.png", "[a-z0-9_-]{1,48}");
        Files.delete(path);
        picture("background/port", 1025, 8);
        assertThatThrownBy(this::generate).hasMessageContainingAll("background/port.png", "1025x8", "1024x1024");
        Files.delete(root.resolve("dialog-images/background/port.png"));
        for (int i = 0; i < 5; i++) picture("badge" + i, 288, 162);
        assertThatThrownBy(this::generate).hasMessageContainingAll("badge4.png", "2052864", "2000000");
    }

    @Test void publishedPackHash() throws IOException {
        pixel(GRAY8);
        // Changing this value invalidates the SHA-1 pinned by authors of published packs.
        assertThat(generate().zip().sha1()).isEqualTo("8a1359bc927171226b34a5f0d2aa0f80a9f57aa6");
    }

    @Test void fullBudget() throws Exception {
        picture("background/harbor", 900, 500);
        var clock = java.lang.management.ManagementFactory.getThreadMXBean();
        long start = System.nanoTime();
        long cpu = clock.isCurrentThreadCpuTimeSupported() ? clock.getCurrentThreadCpuTime() : -1;
        var pack = generate();
        pack.write(root.resolve("out"));
        if (cpu >= 0) System.out.println("450000 pixels, thread CPU (ms): " + (clock.getCurrentThreadCpuTime()-cpu)/1e6);
        System.out.println("450000 pixels, generation and disk (ms): " + (System.nanoTime()-start)/1e6);
        assertThat(pack.zip().bytes().length).isBetween(1800000, 2000000);
        picture("extra", 1, 1);
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
    }

    @Test void sameArchiveForDirectoryAndReorderedJar() throws Exception {
        Path a = picture("badge", 257, 12);
        Path b = picture("background/sky", 640, 360);
        var first = generate();
        var jar = root.resolve("plugin.jar");
        try (var out = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Path png : List.of(b, a)) {
                out.putNextEntry(new ZipEntry(root.relativize(png).toString().replace('\\', '/')));
                Files.copy(png, out);
                out.closeEntry();
            }
        }
        var zip = first.zip();
        var link = Files.createSymbolicLink(root.resolve("linked.jar"), jar);
        assertThat(ImagePack.generate(key, PluginCodeSource.fromPath(link)).zip().bytes()).isEqualTo(zip.bytes());
        assertThat(ImagePack.generate(key, PluginCodeSource.fromPath(jar)).zip().bytes()).isEqualTo(zip.bytes());
        assertThat(ImagePack.generate("plugin:Harbor", PluginCodeSource.fromPath(jar)).zip().sha1()).isNotEqualTo(zip.sha1());
        // Minecraft requires SHA-1 for the pack identifier. This checks the protocol field.
        var digest = MessageDigest.getInstance("SHA-1"); // nosemgrep
        assertThat(zip.sha1()).isEqualTo(HexFormat.of().formatHex(digest.digest(zip.bytes())));
        var path = first.write(root.resolve("out"));
        assertThat(Files.readAllBytes(path)).isEqualTo(zip.bytes());
        try (var content = new ZipFile(path.toFile())) {
            var entries = content.entries();
            int tiles = 0;
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                assertThat(entry.getName()).matches("pack.mcmeta|assets/uti_[a-f0-9]+/(font|lang|textures/font)/[a-z0-9_.-]+");
                if (entry.getName().endsWith(".png")) {
                    var image = ImageIO.read(content.getInputStream(entry));
                    assertThat(image.getWidth()).isBetween(1, 256);
                    assertThat(image.getHeight()).isBetween(1, 256);
                    tiles++;
                }
            }
            assertThat(tiles).isGreaterThan(2);
        }
        picture("badge", 256, 12);
        assertThat(generate().zip().sha1()).isNotEqualTo(zip.sha1());
    }

    @Test void rejectLinkedPngAndOutput() throws IOException {
        Path badge = picture("badge", 1, 1);
        var pack = generate();
        var link = Files.createSymbolicLink(root.resolve("out"), root);
        assertThatThrownBy(() -> pack.write(link)).hasMessageContaining("Linked output");
        Files.createSymbolicLink(badge.resolveSibling("link.png"), badge);
        assertThatThrownBy(this::generate).hasMessageContaining("link.png");
    }

    @Test void rejectInvalidAndOversized() throws IOException {
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
        var path = picture("badge", 289, 1);
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
        picture("badge", 1, 163);
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
        var raw = Files.readAllBytes(picture("badge", 24, 24));
        raw[raw.length-1] ^= 1;
        Files.write(path, raw);
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
        Files.write(path, new byte[2000123]);
        assertThatThrownBy(this::generate).hasMessageContainingAll("badge.png", "2000123", "2000000");
        Files.writeString(path, "not an image");
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
    }

    /** Each file is intact, so only the animation chunk can be the reason for the refusal. */
    @Test void rejectAnimatedPng() throws IOException {
        var path = picture("badge", 4, 3);
        var still = Files.readAllBytes(path);
        Files.write(path, withChunk(still, "tEXt", "Title\0Badge".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
        assertThat(generate().sizes()).containsKey("badge");
        // One frame, played forever.
        Files.write(path, withChunk(still, "acTL", new byte[]{0, 0, 0, 1, 0, 0, 0, 0}));
        assertThatThrownBy(this::generate).hasMessageContaining("Damaged or animated PNG: badge.png");
    }

    /** Inserts a chunk with a valid checksum after the header, which ends at byte 33. */
    private static byte[] withChunk(byte[] png, String type, byte[] data) {
        var chunk = java.nio.ByteBuffer.allocate(data.length + 12).putInt(data.length)
                .put(type.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).put(data);
        var crc = new CRC32();
        crc.update(chunk.array(), 4, data.length + 4);
        chunk.putInt((int) crc.getValue());
        return java.nio.ByteBuffer.allocate(png.length + chunk.capacity()).put(png, 0, 33).put(chunk.array())
                .put(png, 33, png.length - 33).array();
    }

    @Test void plainTextAndGeometryShareOneComponent() {
        Text alt = Text.plain("海港 Harbor");
        var image = Node.<String>image("badge", 24, 24, alt);
        assertThat(image.alt()).isEqualTo(alt);
        var scope = BuildScope.of(Theme.LIGHT, 24, Locale.CHINESE, null, null);
        assertThat(Drawing.record(image, scope, 24).commands())
                .containsExactly(new DrawCommand.Image("badge", new Rect(0, 0, 24, 24)));
        assertThatThrownBy(() -> Drawing.record(image, scope, 23)).isInstanceOf(IllegalArgumentException.class);
        var longAlt = Text.plain("harbor".repeat(200));
        assertThat(Node.image("badge", 24, 24, longAlt).alt()).isEqualTo(longAlt);
    }

    @Test void registerOnlyTheOwnerAndInvalidateStaleHandles() throws IOException {
        picture("badge", 4, 3);
        var pack = generate();
        var messages = new ArrayList<String>();
        var registry = new ImageRegistry();
        Object module = new Object();
        Object plugin = new Object();
        var source = PluginCodeSource.fromPath(root);
        var api = registry.bind(module, key, source, () -> root,
                (level, message) -> { assertThat(level).isEqualTo(Level.INFO); messages.add(message); });
        api.offer("https://example.org/file", pack.zip().sha1().toUpperCase(Locale.ROOT));
        var registered = registry.entries.get(module);
        assertThat(registered.uri.toString()).isEqualTo("https://example.org/file");
        assertThat(registered.sizes.get("badge")).isEqualTo(new ImagePack.Size(4, 3, 1));
        assertThat(messages).singleElement().asString().contains(key, pack.zip().sha1(), pack.file(), pack.namespace());
        registry.bind(plugin, "plugin:Harbor", source, () -> root,
                (level, message) -> { assertThat(level).isEqualTo(Level.INFO); messages.add(message); }).generate();
        assertThat(registry.entries.get(plugin).uri).isNull();
        assertThat(registry.entries.get(plugin).namespace).isNotEqualTo(registered.namespace);
        assertThat(Files.readAllBytes(root.resolve("dialog-images").resolve(pack.file()))).isEqualTo(pack.zip().bytes());
        registry.remove(module);
        api.generate();
        assertThat(registry.entries).containsOnlyKeys(plugin);
        registry.clear();
        assertThat(registry.entries).isEmpty();
    }

    @Test void malformedSourcesStayLocal() throws IOException {
        picture("badge", 4, 3);
        var pack = generate();
        var registry = new ImageRegistry();
        for (String url : List.of("http://example.org/", "https://name@example.org/", "https://example.org/#foo",
                "https://example.org:0/", "/foo", "https://example.org:65536", "https://example.org/" + "x".repeat(2048),
                "https://example.org/invalid path", "https://example.org/wrong-sha")) {
            var messages = new ArrayList<String>();
            var token = new Object();
            var api = registry.bind(token, key, PluginCodeSource.fromPath(root), () -> root,
                    (level, message) -> { assertThat(level).isEqualTo(Level.WARNING); messages.add(message); });
            api.offer(url, url.endsWith("wrong-sha") ? "0".repeat(40) : pack.zip().sha1());
            assertThat(registry.entries.get(token).uri).as(url).isNull();
            assertThat(messages).singleElement().asString().contains(key, pack.zip().sha1()).doesNotContain("example.org");
            registry.remove(token);
        }
    }

    @Test void invalidFilesAreDiagnosedOnceAndOldOutputIsNotRegistered() throws IOException {
        var token = new Object();
        var registry = new ImageRegistry();
        var messages = new ArrayList<String>();
        var source = PluginCodeSource.fromPath(root);
        var api = registry.bind(token, key, source, () -> root,
                (level, message) -> { assertThat(level).isEqualTo(Level.WARNING); messages.add(message); });
        api.generate();
        api.generate();
        api.generate();
        assertThat(messages).hasSize(2);
        assertThat(messages.getLast()).contains("first call");
        assertThat(registry.entries.get(token).namespace).isNull();
        var frame = new ImageFrame(registry.entries.get(token));
        assertThat(frame.image("badge", new Rect(0, 0, 8, 4), 0)).isNull();
        assertThat(messages.getLast()).contains("badge", "8x4", "failed").doesNotContain("Call DialogImages");
        assertThat(messages.getFirst()).contains(key).doesNotContain(root.toString());
    }

    @Test void unavailableImagesKeepTheirRegisteredDimensionsInWarnings() {
        var logs = new ArrayList<String>();
        var entry = new ImageRegistry.Entry(key, (level, message) -> logs.add(message));
        entry.sizes = Map.of("badge", new ImagePack.Size(20, 10, 1));
        var frame = new ImageFrame(entry, ImageFrame.Status.UNAVAILABLE, (name, message) -> logs.add(message));
        var rect = new Rect(0, 0, 20, 10);
        assertThat(frame.image("badge", rect, 0)).isNull();
        assertThat(frame.image("badge", rect, 0)).isNull();
        assertThat(logs).singleElement().asString().contains("unavailable", "badge", "20x10");
        var absent = new ImageFrame(null, ImageFrame.Status.UNAVAILABLE, (name, message) -> logs.add(message));
        assertThat(absent.image("shield", rect, 0)).isNull();
        assertThat(logs.getLast()).contains("registration", "shield", "20x10");
        var unregistered = new ImageRegistry.Entry(key, (level, message) -> logs.add(message));
        assertThat(new ImageFrame(unregistered).image("flag", rect, 0)).isNull();
        assertThat(logs.getLast()).contains("flag", "20x10", "DialogImages.generate()");
    }

    @Test void logsEachBadImageOnceWithItsDimensions() {
        var logs = new ArrayList<String>();
        var entry = new ImageRegistry.Entry(key, (level, message) -> logs.add(message));
        entry.sizes = Map.of("badge", new ImagePack.Size(20, 10, 1));
        var frame = new ImageFrame(entry);
        frame.image("badge", new Rect(0, 0, 19, 8), 0);
        frame.image("badge", new Rect(0, 0, 18, 8), 0);
        frame.image("missing", new Rect(0, 0, 1, 1), 0);
        assertThat(logs).hasSize(2);
        assertThat(logs.getFirst()).contains("badge", "19x8", "20x10");
        assertThat(logs.getLast()).contains("missing", "1x1");
    }
}
