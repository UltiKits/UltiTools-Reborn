package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModuleUninstallTest {
    /** The class this test writes into a fixture JAR: its own, which is a real class file. */
    private static final String FIXTURE_CLASS =
            ModuleUninstallTest.class.getName().replace('.', '/');

    @TempDir
    File dataFolder;

    @Test
    @DisplayName("the code source of a class loaded from a JAR is that JAR, and of one loaded from a directory is nothing")
    void codeSourceOf_readsWhatTheClassWasLoadedFrom() throws Exception {
        // Hermetic: a class written into a JAR here and loaded through a throwaway loader, rather
        // than a library that happens to ship as one on this classpath.
        File jar = new File(dataFolder, "code-source-fixture.jar");
        // The path comes from this class's own getResource, not from input.
        // nosemgrep
        byte[] classFile = Files.readAllBytes(Paths.get(compiledFixture())); // nosemgrep
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jar))) {
            out.putNextEntry(new JarEntry(FIXTURE_CLASS + ".class"));
            out.write(classFile);
            out.closeEntry();
        }
        try (java.net.URLClassLoader loader =
                     new java.net.URLClassLoader(new java.net.URL[]{jar.toURI().toURL()}, null)) {
            Class<?> fromJar = loader.loadClass(FIXTURE_CLASS.replace('/', '.'));

            assertThat(ModuleUninstall.codeSourceJarOf(fromJar))
                    .as("a class loaded from a JAR names that JAR")
                    .isEqualTo(jar);
        }
        assertThat(ModuleUninstall.codeSourceJarOf(ModuleUninstallTest.class))
                .as("an exploded class directory names no JAR, and must not be mistaken for one")
                .isNull();
    }

    /** This test class's own compiled form, which is a real class file to put in a fixture JAR. */
    private static String compiledFixture() throws Exception {
        java.net.URL resource = ModuleUninstallTest.class.getResource(
                "/" + ModuleUninstallTest.class.getName().replace('.', '/') + ".class");
        assertThat(resource).as("the test's own class file must be readable from the class path").isNotNull();
        return Paths.get(resource.toURI()).toString();
    }
}
