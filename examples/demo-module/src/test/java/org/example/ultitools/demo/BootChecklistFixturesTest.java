package org.example.ultitools.demo;

import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarFile;
import java.util.stream.StreamSupport;
import org.example.fixtures.RequiredPluginProbe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BootChecklistFixturesTest {
    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void stagesExtraJarsRelativeToTheMavenProject(@TempDir Path project) throws Exception {
        Path demo = project.resolve("demo.jar");
        BootChecklistFixtures.writeProbe(demo);
        String previous = System.setProperty("basedir", project.toString());
        try {
            assertEquals(project.resolve(BootChecklistFixtures.PROBE), BootChecklistFixtures.stage(demo));
            try (var staged = Files.list(project.resolve(BootChecklistFixtures.DIRECTORY))) {
                assertEquals(List.of("RequiredPluginProbe.jar", "first.jar", "second.jar", "zz-duplicate-copy.jar"),
                        staged.map(path -> path.getFileName().toString()).sorted().toList());
            }
        } finally {
            if (previous == null) {
                System.clearProperty("basedir");
            } else {
                System.setProperty("basedir", previous);
            }
        }
    }

    @Test
    void probeReferencesVaultButDoesNotPackageIt(@TempDir Path directory) throws Exception {
        var fixture = RequiredPluginProbe.class;
        assertEquals(List.of(fixture.getDeclaredConstructor()), List.of(fixture.getConstructors()));
        var path = directory.resolve("RequiredPluginProbe.jar");
        BootChecklistFixtures.writeProbe(path);
        String entry = fixture.getName().replace('.', '/') + ".class";
        try (var jar = new JarFile(path.toFile()); var compiled = fixture.getResourceAsStream("/" + entry);
             var packaged = jar.getInputStream(jar.getJarEntry(entry))) {
            assertEquals(List.of(entry, "plugin.yml"), jar.stream().map(e -> e.getName()).toList());
            try (var descriptor = jar.getInputStream(jar.getJarEntry("plugin.yml"))) {
                assertTrue(new String(descriptor.readAllBytes(), StandardCharsets.UTF_8).lines().toList()
                        .containsAll(List.of("name: RequiredPluginProbe", "depend: [Vault]")));
            }
            byte[] bytes = packaged.readAllBytes();
            assertArrayEquals(compiled.readAllBytes(), bytes);
            var parsed = ClassFile.of().parse(bytes);
            assertEquals(ClassFile.JAVA_21_VERSION, parsed.majorVersion(), "Paper 1.21.8 runs on Java 21");
            var pool = parsed.constantPool();
            assertTrue(StreamSupport.stream(pool.spliterator(), false).anyMatch(constant ->
                    constant instanceof ClassEntry type && type.asInternalName().equals("net/milkbowl/vault/economy/Economy")));
        }
    }
}
