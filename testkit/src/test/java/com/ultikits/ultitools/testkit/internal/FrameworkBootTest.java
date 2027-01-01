package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.bukkit.plugin.PluginDescriptionFile;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.utils.PluginYmlReader;

import fixture.inprocess.FixtureModule;

class FrameworkBootTest {
    @Test
    void bootDoesNotReportTheFrameworksOwnJarAsABrokenModule(@TempDir Path dir) throws Exception {
        var reader = Logger.getLogger(PluginYmlReader.class.getName());
        var previous = reader.getFilter();
        var messages = new ArrayList<String>();
        // Starting MockBukkit removes every log handler but keeps filters.
        reader.setFilter(entry -> {
            messages.add(entry.getMessage());
            return true;
        });
        try {
            try (var boot = FrameworkBoot.start(List.of(FixtureModule.class), List.of(), Map.of())) {
                assertThat(boot.server()).isNotNull();
                // Control: the same filter sees the warning for a module JAR that really is empty.
                assertThat(messages).isEmpty();
                PluginYmlReader.readFromJarFile(Files.createFile(dir.resolve("broken-module.jar")).toFile());
                assertThat(messages).singleElement().asString().contains("ULTI-6006", "broken-module.jar");
            }
        } finally {
            reader.setFilter(previous);
        }
    }

    @Test
    void rejectsAnUnexpectedDataFolderEvenInsideTheTemporaryRoot() {
        var framework = mock(UltiTools.class);
        when(framework.isEnabled()).thenReturn(true);
        when(framework.getPluginManager()).thenReturn(mock(com.ultikits.ultitools.manager.PluginManager.class));

        try (var mockBukkit = mockStatic(MockBukkit.class, invocation -> {
            if (invocation.getMethod().getName().equals("loadWith")
                    && invocation.getArgument(0) == UltiTools.class
                    && invocation.getArgument(1) instanceof PluginDescriptionFile) {
                var root = MockBukkit.getMock().getPluginManager().getParentTemporaryDirectory();
                var unexpected = Files.createDirectory(root.toPath().resolve("unexpected-data")).toFile();
                when(framework.getDataFolder()).thenReturn(unexpected);
                return framework;
            }
            return invocation.callRealMethod();
        })) {
            assertThatThrownBy(() -> {
                try (var boot = FrameworkBoot.start(List.of(FixtureModule.class), List.of(), Map.of())) {
                    assertThat(boot).isNotNull();
                }
            }).hasMessageContaining("ULTI-TEST-INPROC-003").hasMessageContaining("unexpected-data");
            assertThat(MockBukkit.isMocked()).isFalse();
        }
    }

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
