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
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;

class ImagePackTest {
    @TempDir Path root;
    final String key = "module:Harbor";

    Path picture(String name, int w, int h) throws IOException {
        Path png = root.resolve("dialog-images").resolve(name + ".png");
        Files.createDirectories(png.getParent());
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        var pixels = new Random(123).ints(w*h).toArray();
        image.setRGB(0, 0, w, h, pixels, 0, w);
        ImageIO.write(image, "png", png.toFile());
        return png;
    }

    ImagePack generate() throws IOException {
        return ImagePack.generate(key, PluginCodeSource.fromPath(root));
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
        assertThat(ImagePack.generate(key, PluginCodeSource.fromPath(jar)).zip().bytes()).isEqualTo(zip.bytes());
        assertThat(ImagePack.generate("plugin:Harbor", PluginCodeSource.fromPath(jar)).zip().sha1()).isNotEqualTo(zip.sha1());
        assertThat(zip.sha1()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(zip.bytes())));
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
        Files.write(path, new byte[2000001]);
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
        Files.writeString(path, "not an image");
        assertThatThrownBy(this::generate).isInstanceOf(IOException.class);
    }

    @Test void plainTextAndGeometryShareOneComponent() {
        Text alt = Text.plain("海港 Harbor");
        var image = Images.<String>image("badge", 24, 24, alt);
        assertThat(image.buildPlain(null)).isEqualTo(Node.text(alt));
        var scope = new BuildScope(Theme.LIGHT, 24, Locale.CHINESE, null, null);
        assertThat(Drawing.record(image, scope, 24).commands())
                .containsExactly(new DrawCommand.Box(new Rect(0, 0, 24, 24), Theme.LIGHT.surface(), Theme.LIGHT.border(), 0, false),
                        new DrawCommand.Image("badge", new Rect(0, 0, 24, 24)));
        assertThatThrownBy(() -> Drawing.record(image, scope, 23)).isInstanceOf(IllegalArgumentException.class);
        var longAlt = Text.plain("harbor".repeat(200));
        assertThat(Images.image("badge", 24, 24, longAlt).buildPlain(null)).isEqualTo(Node.text(longAlt));
    }

    @Test void registerOnlyTheOwnerAndInvalidateStaleHandles() throws IOException {
        picture("badge", 4, 3);
        var pack = generate();
        var messages = new ArrayList<String>();
        var registry = new ImageRegistry();
        Object module = new Object(), plugin = new Object();
        var source = PluginCodeSource.fromPath(root);
        var api = registry.bind(module, key, source, () -> root, messages::add);
        api.offer("https://example.org/file", pack.zip().sha1().toUpperCase(Locale.ROOT));
        var registered = registry.entries.get(module);
        assertThat(registered.uri.toString()).isEqualTo("https://example.org/file");
        assertThat(registered.sizes.get("badge")).isEqualTo(new ImagePack.Size(4, 3, 1));
        assertThat(messages).singleElement().asString().contains(key, pack.zip().sha1(), pack.file(), pack.namespace());
        registry.bind(plugin, "plugin:Harbor", source, () -> root, messages::add).generate();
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
            var api = registry.bind(token, key, PluginCodeSource.fromPath(root), () -> root, messages::add);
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
        var api = registry.bind(token, key, source, () -> root, messages::add);
        api.generate();
        api.generate();
        assertThat(messages).hasSize(1);
        assertThat(registry.entries.get(token).namespace).isNull();
        assertThat(messages.getFirst()).contains(key).doesNotContain(root.toString());
    }
}
