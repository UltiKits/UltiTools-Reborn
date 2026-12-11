package com.ultikits.ultitools.stub;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.example.upmfixture.DemoModule;
import org.example.upmfixture.FailingBootstrap;

public final class DemoFixtureJars {
    private DemoFixtureJars() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            throw new IllegalArgumentException("Usage: DemoFixtureJars <output-directory>");
        }
        Path output = Files.createDirectories(Path.of(args[0]));
        Files.write(output.resolve("demo-1.0.0.jar"), jar("1.0.0", false));
        Files.write(output.resolve("demo-1.1.0.jar"), jar(StubCatalogue.VERSION, false));
        Files.write(output.resolve("demo-1.1.0-bootstrap-failure.jar"), jar(StubCatalogue.VERSION, true));
    }

    static byte[] jar(String version, boolean failBootstrap) throws IOException {
        String descriptor = """
                name: Demo
                version: '%s'
                main: %s
                identify-string: demo
                api-version: 700
                """.formatted(version, DemoModule.class.getName());
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (JarOutputStream jar = new JarOutputStream(output)) {
            if (failBootstrap) {
                descriptor += "bootstrapper: " + FailingBootstrap.class.getName() + '\n';
                addClass(jar, FailingBootstrap.class);
            }
            addClass(jar, DemoModule.class);
            jar.putNextEntry(new JarEntry("plugin.yml"));
            jar.write(descriptor.getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
        }
        return output.toByteArray();
    }

    private static void addClass(JarOutputStream jar, Class<?> type) throws IOException {
        String resource = type.getName().replace('.', '/') + ".class";
        try (var data = type.getResourceAsStream('/' + resource)) {
            if (data == null) {
                throw new IOException("Missing compiled fixture " + resource);
            }
            jar.putNextEntry(new JarEntry(resource));
            data.transferTo(jar);
            jar.closeEntry();
        }
    }
}
