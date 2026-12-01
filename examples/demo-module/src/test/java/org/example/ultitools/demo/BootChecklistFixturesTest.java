package org.example.ultitools.demo;

import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarFile;
import net.milkbowl.vault.economy.Economy;
import org.example.fixtures.RequiredPluginProbe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class BootChecklistFixturesTest {
    @Test
    void probeReferencesVaultButDoesNotPackageIt(@TempDir Path directory) throws Exception {
        var fixture = RequiredPluginProbe.class;
        assertEquals(fixture, fixture.getConstructor(Economy.class).getDeclaringClass());
        var path = directory.resolve("RequiredPluginProbe.jar");
        BootChecklistFixtures.writeProbe(path);
        String entry = fixture.getName().replace('.', '/') + ".class";
        try (var jar = new JarFile(path.toFile()); var compiled = fixture.getResourceAsStream("/" + entry);
             var packaged = jar.getInputStream(jar.getJarEntry(entry))) {
            assertEquals(List.of(entry, "plugin.yml"), jar.stream().map(e -> e.getName()).toList());
            assertArrayEquals(compiled.readAllBytes(), packaged.readAllBytes());
        }
    }
}
