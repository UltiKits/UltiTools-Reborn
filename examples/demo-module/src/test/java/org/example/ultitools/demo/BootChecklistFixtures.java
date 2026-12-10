package org.example.ultitools.demo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.example.fixtures.RequiredPluginProbe;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Prepares the extra module JARs before the real-server extension stages them. */
public final class BootChecklistFixtures implements BeforeAllCallback {
    static final String COPY = "zz-duplicate-copy.jar";
    static final String DIRECTORY = "target/boot-checklist/";
    static final String REQUIRED = "RequiredPluginProbe";
    static final String PROBE = DIRECTORY + REQUIRED + ".jar";

    @Override
    public void beforeAll(ExtensionContext context) throws Exception {
        Path demo = Path.of(DemoModule.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path probe = stage(demo);
        context.publishReportEntry("probe", probe.getFileName() + " bytes=" + Files.size(probe) + " sha256="
                + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(probe))));
    }

    static Path stage(Path demo) throws IOException {
        Path project = Path.of(System.getProperty("basedir", System.getProperty("user.dir")));
        Path dir = Files.createDirectories(project.resolve(DIRECTORY));
        Files.copy(demo, dir.resolve(COPY), StandardCopyOption.REPLACE_EXISTING);
        Path probe = dir.resolve(REQUIRED + ".jar");
        writeProbe(probe);
        writeModule(dir.resolve("first.jar"), org.example.fixtures.first.AliasFirst.class, "SharedName", "1.0.0", "");
        writeModule(dir.resolve("second.jar"), org.example.fixtures.second.AliasSecond.class, "SharedName", "2.0.0", "");
        return probe;
    }

    static void writeProbe(Path path) throws IOException {
        writeModule(path, RequiredPluginProbe.class, REQUIRED, "1.0.0", "depend: [Vault]\n");
    }

    private static void writeModule(Path path, Class<?> type, String name, String version, String requirements) throws IOException {
        String main = type.getName();
        String entry = main.replace('.', '/') + ".class";
        try (var jar = new JarOutputStream(Files.newOutputStream(path));
             var bytes = type.getResourceAsStream("/" + entry)) {
            if (bytes == null) {
                throw new IOException("Missing test module class: " + entry);
            }
            jar.putNextEntry(new JarEntry(entry));
            bytes.transferTo(jar);
            jar.closeEntry();
            jar.putNextEntry(new JarEntry("plugin.yml"));
            jar.write(("name: " + name + "\nmain: " + main + "\nversion: '" + version + "'\napi-version: 700\n" + requirements)
                    .getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
    }
}
