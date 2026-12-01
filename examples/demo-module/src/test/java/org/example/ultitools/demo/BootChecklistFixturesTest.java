package org.example.ultitools.demo;

import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarFile;
import java.util.stream.StreamSupport;
import org.example.fixtures.RequiredPluginProbe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BootChecklistFixturesTest {
    @Test
    void probeReferencesVaultButDoesNotPackageIt(@TempDir Path directory) throws Exception {
        var fixture = RequiredPluginProbe.class;
        assertEquals(List.of(fixture.getDeclaredConstructor()), List.of(fixture.getDeclaredConstructors()));
        var path = directory.resolve("RequiredPluginProbe.jar");
        BootChecklistFixtures.writeProbe(path);
        String entry = fixture.getName().replace('.', '/') + ".class";
        try (var jar = new JarFile(path.toFile()); var compiled = fixture.getResourceAsStream("/" + entry);
             var packaged = jar.getInputStream(jar.getJarEntry(entry))) {
            assertEquals(List.of(entry, "plugin.yml"), jar.stream().map(e -> e.getName()).toList());
            byte[] bytes = packaged.readAllBytes();
            assertArrayEquals(compiled.readAllBytes(), bytes);
            var pool = ClassFile.of().parse(bytes).constantPool();
            assertTrue(StreamSupport.stream(pool.spliterator(), false).anyMatch(constant ->
                    constant instanceof ClassEntry type && type.asInternalName().equals("net/milkbowl/vault/economy/Economy")));
        }
    }
}
