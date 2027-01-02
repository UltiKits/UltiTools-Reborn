package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.WRITE;

/** Stages only the probe bytecode, never the test kit's JUnit or MockBukkit classes. */
final class ProbeJar {
    static final String FILE_NAME = "UltiTools-TestProbe.jar";
    private static final String PACKAGE = ProbeJar.class.getPackageName();
    // Do not resolve the Paper plugin class in the test JVM.
    private static final String MAIN = PACKAGE + ".ProbePlugin";

    private ProbeJar() {
    }

    static void write(Path plugins) throws IOException {
        // The oldest supported version, because a server refuses a plugin made for a newer one.
        try (var jar = new JarOutputStream(Files.newOutputStream(plugins.resolve(FILE_NAME),
                CREATE_NEW, WRITE))) {
            jar.putNextEntry(new JarEntry("paper-plugin.yml"));
            jar.write("""
                    name: %s
                    version: '1'
                    main: %s
                    api-version: '%s'
                    dependencies:
                      server:
                        UltiTools:
                          load: BEFORE
                          required: true
                          join-classpath: true
                    """.formatted(ProbeProtocol.PLUGIN, MAIN, PaperTarget.BUILDS.sequencedKeySet().getFirst()).getBytes(StandardCharsets.UTF_8));
            jar.closeEntry();
            copyClass(jar, MAIN);
            copyClass(jar, ProbeProtocol.class.getName());
            for (String testPlayerClass : List.of("ProbeClient", "PaperInternals", "PaperReflection",
                    "PaperReflection$Call", "PaperReflection$Invocation")) {
                copyClass(jar, PACKAGE + "." + testPlayerClass);
            }
            jar.putNextEntry(new JarEntry(PlayerChannel.NAME.replace('.', '/') + ".class"));
            jar.write(PlayerChannel.bytes());
            jar.closeEntry();
        }
    }

    private static void copyClass(JarOutputStream jar, String name) throws IOException {
        String entry = name.replace('.', '/') + ".class";
        try (var bytes = ProbeJar.class.getResourceAsStream("/" + entry)) {
            if (bytes == null) {
                throw new IOException("The test kit is missing probe bytecode: " + entry);
            }
            jar.putNextEntry(new JarEntry(entry));
            bytes.transferTo(jar);
            jar.closeEntry();
        }
    }
}
