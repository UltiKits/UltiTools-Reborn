package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import com.ultikits.ultitools.api.ExternalPluginTypeInjectionTest;
import fixture.external.AssemblyProbe;
import fixture.external.AuthorHandlers;
import fixture.external.AuthorPluginBase;
import fixture.external.ExternalCommand;
import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

@Isolated
class ExternalPluginJarInProcessTest {
    enum Setup { WITH_CONFIGURATION, CONTROL_ROLLBACK, CONTROL_RECOVERY, NO_HANDLERS_JAR, NO_HANDLERS_DIRECTORY }

    @Test
    void loadsBundledMessagesAndDiscoversEntitiesFromThePluginJar(@TempDir Path root) throws Exception {
        runFixture(root, Setup.WITH_CONFIGURATION);
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The fixture JVM reads the SQLite row after rollback.
    void sameServiceRollsBackWithoutConfiguration(@TempDir Path root) throws Exception {
        runFixture(root, Setup.CONTROL_ROLLBACK);
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The fixture JVM checks the exception fallback.
    void sameServiceHandlesExceptionWithoutConfiguration(@TempDir Path root) throws Exception {
        runFixture(root, Setup.CONTROL_RECOVERY);
    }

    @Test
    void pluginSuperinterfacesWithoutALocalServiceNeverReceiveUltiTools(@TempDir Path root) {
        assertAll(() -> runFixture(Files.createDirectory(root.resolve("jar")), Setup.NO_HANDLERS_JAR),
                () -> runFixture(Files.createDirectory(root.resolve("directory")), Setup.NO_HANDLERS_DIRECTORY));
    }

    private static void runFixture(Path root, Setup setup) throws Exception {
        Path source = buildFixtureJar(root.resolve("external.jar"), setup);
        if (setup == Setup.NO_HANDLERS_DIRECTORY) {
            Path directory = Files.createDirectory(root.resolve("classes"));
            // Copy only the fixture this test just built, preserving its selected set of classes.
            try (var zip = java.nio.file.FileSystems.newFileSystem(source);
                 var entries = Files.walk(zip.getPath("/"))) {
                for (Path entry : entries.filter(Files::isRegularFile).toList()) {
                    Path target = directory.resolve(zip.getPath("/").relativize(entry).toString());
                    Files.createDirectories(target.getParent());
                    Files.copy(entry, target);
                }
            }
            source = directory;
        }
        Path log = root.resolve("fixture.log");
        // The MockBukkit proxy links against the system classpath. Put the fixture JAR before the
        // compiled test classes in a fresh JVM so it cannot pick the same-named directory copy.
        String classpath = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        // nosemgrep: java.lang.security.audit.command-injection-process-builder.command-injection-process-builder -- JVM and fixture paths are separate arguments, not shell input.
        Process process = new ProcessBuilder(java, "-cp", source + File.pathSeparator + classpath,
                ExternalPluginJarInProcessTest.class.getName(), root.toString(), setup.name())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                throw new AssertionError("Fixture JVM did not exit within 90 seconds. Output:\n" + Files.readString(log));
            }
            assertThat(process.exitValue()).as("fixture JVM output:%n%s", Files.readString(log)).isZero();
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args[0]);
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
            boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
            var plugin = (ExternalFixturePlugin) boot.server().getPluginManager().getPlugin("KitExternalFixture");
            assertThat(plugin.getClass().getSuperclass()).isEqualTo(ExternalFixturePlugin.class);
            var generatedSource = plugin.getClass().getProtectionDomain().getCodeSource();
            assertThat(generatedSource == null ? null : generatedSource.getLocation()).isNull();
            Setup setup = Setup.valueOf(args[1]);
            boolean directory = setup == Setup.NO_HANDLERS_DIRECTORY;
            var source = root.resolve(directory ? "classes" : "external.jar");
            var sourceUrl = source.toUri().toURL();
            assertThat(ExternalFixturePlugin.class.getProtectionDomain().getCodeSource().getLocation()).isEqualTo(sourceUrl);
            assertThat(ExternalFixturePlugin.PreviousEntry.class.getProtectionDomain().getCodeSource().getLocation())
                    .isEqualTo(sourceUrl);

            var packageResource = plugin.getClass().getClassLoader().getResource("fixture/external");
            assertThat(packageResource).isNotNull();
            if (directory) {
                assertThat(Path.of(packageResource.toURI())).isEqualTo(source.resolve("fixture/external"));
            } else {
                assertThat(packageResource.openConnection()).isInstanceOfSatisfying(java.net.JarURLConnection.class,
                        connection -> assertThat(connection.getJarFileURL()).isEqualTo(sourceUrl));
            }

            switch (setup) {
                case NO_HANDLERS_DIRECTORY, NO_HANDLERS_JAR -> {
                    ExternalPluginTypeInjectionTest.assertSuperinterfaces(plugin, false);
                    return;
                }
                case CONTROL_ROLLBACK -> { ExternalPluginAssemblyTest.assertRollback(plugin); return; }
                case CONTROL_RECOVERY -> { ExternalPluginAssemblyTest.assertRecovery(plugin); return; }
                case WITH_CONFIGURATION -> { /* Verify the complete fixture below. */ }
                default -> throw new AssertionError("Unhandled fixture setup: " + setup);
            }
            assertAll(() -> {
                var player = boot.server().addPlayer();
                assertThat(boot.server().dispatchCommand(player, "kitexternal localized")).isTrue();
                assertThat(player.nextComponentMessage())
                        .isEqualTo(Component.text("Hello from the bundled catalogue", NamedTextColor.GREEN));
            }, () -> ExternalPluginInProcessTest.assertPersistsInOwnFolder(plugin),
                    () -> ExternalPluginAssemblyTest.assertRollback(plugin),
                    () -> ExternalPluginAssemblyTest.assertRecovery(plugin),
                    () -> ExternalPluginAssemblyTest.assertInjectedOwners(plugin),
                    () -> ExternalPluginTypeInjectionTest.assertPluginTypes(plugin),
                    () -> ExternalPluginTypeInjectionTest.assertSuperinterfaces(plugin, true),
                    () -> ExternalPluginAssemblyTest.assertRegistrationOwners(boot.server(), plugin));
        }
    }

    private static Path buildFixtureJar(Path jar, Setup setup) throws IOException {
        try (var out = new JarOutputStream(Files.newOutputStream(jar))) {
            // The package itself must be a JAR resource, not the directory later on the classpath.
            out.putNextEntry(new JarEntry("fixture/external/"));
            out.closeEntry();
            var types = new java.util.ArrayList<>(List.of(ExternalFixturePlugin.class,
                    ExternalFixturePlugin.PreviousEntry.class, AuthorPluginBase.class,
                    ExternalCommand.class, ExternalEntry.class, AssemblyProbe.class, AssemblyProbe.Operations.class,
                    AssemblyProbe.MarkerListener.class));
            if (setup != Setup.NO_HANDLERS_JAR && setup != Setup.NO_HANDLERS_DIRECTORY) {
                types.add(AuthorHandlers.class);
            }
            if (setup != Setup.CONTROL_ROLLBACK && setup != Setup.CONTROL_RECOVERY) {
                types.add(AssemblyProbe.EagerConfiguration.class);
            }
            for (var type : types) {
                String entry = type.getName().replace('.', '/') + ".class";
                copyResource(out, entry, entry);
            }
            copyResource(out, "paper-plugin.yml", "paper-plugin.yml");
            copyResource(out, "external-fixture/en.yml", "messages/en.yml");
        }
        return jar;
    }

    private static void copyResource(JarOutputStream out, String resource, String entry) throws IOException {
        Path fixtureRoot;
        try {
            fixtureRoot = Path.of(ExternalFixturePlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (java.net.URISyntaxException invalid) {
            throw new IOException("Invalid external fixture root", invalid);
        }
        try (var input = Files.newInputStream(fixtureRoot.resolve(resource))) {
            out.putNextEntry(new JarEntry(entry));
            input.transferTo(out);
            out.closeEntry();
        }
    }

}
