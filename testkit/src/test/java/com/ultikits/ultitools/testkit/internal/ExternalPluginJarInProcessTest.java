package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.api.UltiToolsAPI;

import fixture.external.ExternalCommand;
import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

@Isolated
class ExternalPluginJarInProcessTest {
    @Test
    void loadsBundledMessagesAndDiscoversEntitiesFromThePluginJar(@TempDir Path root) throws Exception {
        Path jar = buildFixtureJar(root.resolve("external.jar"));
        try (var loader = new FixtureLoader(jar.toUri().toURL());
             var boot = FrameworkBoot.start(root.resolve("server"), List.of())) {
            var main = loader.loadClass(ExternalFixturePlugin.class.getName()).asSubclass(JavaPlugin.class);
            boot.enableExternalPlugins(List.of(main));
            var plugin = (JavaPlugin) boot.server().getPluginManager().getPlugin("KitExternalFixture");
            var generatedSource = plugin.getClass().getProtectionDomain().getCodeSource();
            assertThat(generatedSource == null ? null : generatedSource.getLocation()).isNull();
            assertThat(main.getProtectionDomain().getCodeSource().getLocation()).isEqualTo(jar.toUri().toURL());

            assertAll(() -> {
                var player = boot.server().addPlayer();
                assertThat(boot.server().dispatchCommand(player, "kitexternal localized")).isTrue();
                assertThat(player.nextComponentMessage())
                        .isEqualTo(Component.text("Hello from the bundled catalogue", NamedTextColor.GREEN));
            }, () -> assertPersistsInOwnFolder(plugin, loader));
        }
    }

    private static void assertPersistsInOwnFolder(JavaPlugin plugin, ClassLoader loader) throws Exception {
        @SuppressWarnings("unchecked") // The packaged fixture extends BaseDataEntity<String>.
        var entity = (Class<? extends BaseDataEntity<String>>) loader.loadClass(ExternalEntry.class.getName())
                .asSubclass(BaseDataEntity.class);
        assertEntityRoundTrip(plugin, entity);
        assertThat(plugin.getDataFolder().toPath().resolve("data.db")).isRegularFile();
        ExternalPluginInProcessTest.assertNoExternalData(UltiTools.getInstance().getDataFolder().toPath(), plugin.getName());
    }

    private static <T extends BaseDataEntity<String>> void assertEntityRoundTrip(JavaPlugin plugin, Class<T> entity) throws Exception {
        var row = entity.getConstructor().newInstance();
        row.setId("entry-1");
        var operator = UltiToolsAPI.getDataOperator(plugin, entity);
        operator.insert(row);
        assertThat(operator.getById(row.getId())).isNotNull();
    }

    private static Path buildFixtureJar(Path jar) throws IOException {
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (var type : List.of(ExternalFixturePlugin.class, ExternalCommand.class, ExternalEntry.class)) {
                String entry = type.getName().replace('.', '/') + ".class";
                copyResource(out, entry, entry);
            }
            copyResource(out, "paper-plugin.yml", "paper-plugin.yml");
            copyResource(out, "external-fixture/en.yml", "messages/en.yml");
        }
        return jar;
    }

    private static void copyResource(JarOutputStream out, String resource, String entry) throws IOException {
        try (var input = ExternalPluginJarInProcessTest.class.getResourceAsStream("/" + resource)) {
            if (input == null) {
                throw new IOException("Missing fixture resource " + resource);
            }
            out.putNextEntry(new JarEntry(entry));
            input.transferTo(out);
            out.closeEntry();
        }
    }

    private static final class FixtureLoader extends URLClassLoader {
        private FixtureLoader(URL jar) {
            super(new URL[]{jar}, ExternalFixturePlugin.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("fixture.external.")) {
                return super.loadClass(name, resolve);
            }
            // Only the fixture classes must come from the JAR, not the copies on the test classpath.
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) {
                    type = findClass(name);
                }
                if (resolve) {
                    resolveClass(type);
                }
                return type;
            }
        }
    }
}
