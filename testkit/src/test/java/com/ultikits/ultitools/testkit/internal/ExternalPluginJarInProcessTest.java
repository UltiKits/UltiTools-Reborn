package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import com.ultikits.ultitools.UltiTools;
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
        Path log = root.resolve("fixture.log");
        // The MockBukkit proxy links against the system classpath. Put the fixture JAR before the
        // compiled test classes in a fresh JVM so it cannot pick the same-named directory copy.
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        // nosemgrep: java.lang.security.audit.command-injection-process-builder.command-injection-process-builder -- JVM and fixture paths are separate arguments, not shell input.
        Process process = new ProcessBuilder(java, "-cp", jar + File.pathSeparator + classpath,
                ExternalPluginJarInProcessTest.class.getName(), root.toString())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertThat(process.waitFor(90, TimeUnit.SECONDS)).as("fixture JVM exited").isTrue();
            assertThat(process.exitValue()).as("fixture JVM output:%n%s", Files.readString(log)).isZero();
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        try (var boot = FrameworkBoot.start(root.resolve("server"), List.of())) {
            boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
            var plugin = (ExternalFixturePlugin) boot.server().getPluginManager().getPlugin("KitExternalFixture");
            assertThat(plugin.getClass().getSuperclass()).isEqualTo(ExternalFixturePlugin.class);
            var generatedSource = plugin.getClass().getProtectionDomain().getCodeSource();
            assertThat(generatedSource == null ? null : generatedSource.getLocation()).isNull();
            assertThat(ExternalFixturePlugin.class.getProtectionDomain().getCodeSource().getLocation())
                    .isEqualTo(root.resolve("external.jar").toUri().toURL());

            assertAll(() -> {
                var player = boot.server().addPlayer();
                assertThat(boot.server().dispatchCommand(player, "kitexternal localized")).isTrue();
                assertThat(player.nextComponentMessage())
                        .isEqualTo(Component.text("Hello from the bundled catalogue", NamedTextColor.GREEN));
            }, () -> assertPersistsInOwnFolder(plugin));
        }
    }

    private static void assertPersistsInOwnFolder(ExternalFixturePlugin plugin) throws IOException {
        var row = new ExternalEntry();
        row.setId("entry-1");
        row.setLabel("external data");
        var operator = UltiToolsAPI.getDataOperator(plugin, ExternalEntry.class);
        operator.insert(row);
        assertThat(operator.getById(row.getId()).getLabel()).isEqualTo("external data");
        assertThat(plugin.getDataFolder().toPath().resolve("data.db")).isRegularFile();
        ExternalPluginInProcessTest.assertNoExternalData(UltiTools.getInstance().getDataFolder().toPath(), plugin.getName());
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

}
