package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

import fixture.inprocess.FixtureModule;

class FrameworkBootTest {
    @Test
    void mockBukkitFirstProducesAnActionableConfigurationError() throws Exception {
        var mockBukkit = MockBukkit.class.getProtectionDomain().getCodeSource().getLocation();
        var kit = FrameworkBoot.class.getProtectionDomain().getCodeSource().getLocation();
        Path kitSource = Path.of(kit.toURI());
        try (var classPath = new URLClassLoader(new URL[]{mockBukkit, kit}, null)) {
            var selected = classPath.getResource(FrameworkBoot.REGISTRY_MAPPING);
            assertThat(selected).isNotNull();
            assertThatThrownBy(() -> FrameworkBoot.requireKitRegistryMapping(selected, kitSource))
                    .hasMessageContaining("ULTI-TEST-INPROC-001")
                    .hasMessageContaining("Declare ultitools-testkit before any direct MockBukkit dependency")
                    .hasMessageContaining("or remove that dependency");
        }
    }

    @Test
    void jarModuleIsRejectedBeforeMockBukkitStarts(@TempDir Path dir) throws Exception {
        String moduleName = FixtureModule.class.getName();
        String classEntry = moduleName.replace('.', '/') + ".class";
        Path jar = dir.resolve("dependency-module.jar");
        try (var out = new JarOutputStream(Files.newOutputStream(jar));
             var compiled = FixtureModule.class.getResourceAsStream("/" + classEntry)) {
            assertThat(compiled).isNotNull();
            out.putNextEntry(new JarEntry(classEntry));
            compiled.transferTo(out);
            out.closeEntry();
        }
        class ModuleLoader extends URLClassLoader {
            ModuleLoader(URL source) {
                super(new URL[]{source}, FixtureModule.class.getClassLoader());
            }

            Class<? extends UltiToolsPlugin> loadModule() throws ClassNotFoundException {
                return findClass(moduleName).asSubclass(UltiToolsPlugin.class);
            }
        }
        try (var loader = new ModuleLoader(jar.toUri().toURL())) {
            var module = loader.loadModule();
            assertThatThrownBy(() -> FrameworkBoot.start(List.of(module), List.of(), Map.of()))
                    .hasMessageContaining("ULTI-TEST-INPROC-001")
                    .hasMessageContaining(moduleName)
                    .hasMessageContaining(jar.toString())
                    .hasMessageContaining("@UltiToolsServerTest");
            assertThat(MockBukkit.isMocked()).isFalse();
        }
    }
}
