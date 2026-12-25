package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.exceptions.DiagnosticAssertions.assertDiagnostic;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.withSettings;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.io.File;
import java.io.Reader;
import java.io.StringReader;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.bootstrap.BootstrapFixtures;
import com.ultikits.ultitools.exceptions.ErrorCode;
import net.bytebuddy.ByteBuddy;

/**
 * {@link PluginYmlReader#readFromJarFile(File)} tests -- plan 17-30.
 * <p>
 * {@link PluginYmlReader#read(Class)} (exercised by {@code PluginDependencyResolverTest}) needs an
 * already-loaded class's own code source; {@code readFromJarFile} is the entry point
 * {@code PluginManager}'s main-class discovery uses instead, before any class from the module jar
 * has been loaded. These tests exercise it directly, independent of {@code PluginManager}.
 */
@DisplayName("PluginYmlReader.readFromJarFile 测试")
class PluginYmlReaderTest {

    @TempDir
    File tempDir;

    @Test
    @DisplayName("null jar 文件返回 EMPTY")
    void nullJarFileReturnsEmpty() {
        PluginYmlReader.PluginYmlInfo info = PluginYmlReader.readFromJarFile(null);

        assertThat(info.getName()).isNull();
        assertThat(info.getMain()).isNull();
        assertThat(info.getLoadAfter()).isEmpty();
    }

    @Test
    @DisplayName("不存在的文件返回 EMPTY")
    void nonExistentFileReturnsEmpty() {
        File missing = new File(tempDir, "does-not-exist.jar");

        PluginYmlReader.PluginYmlInfo info = PluginYmlReader.readFromJarFile(missing);

        assertThat(info.getMain()).isNull();
    }

    @Test
    @DisplayName("目录（非文件）返回 EMPTY")
    void directoryReturnsEmpty() {
        PluginYmlReader.PluginYmlInfo info = PluginYmlReader.readFromJarFile(tempDir);

        assertThat(info.getMain()).isNull();
    }

    @Test
    @DisplayName("jar 中没有 plugin.yml 条目时返回 EMPTY")
    void jarWithNoPluginYmlEntryReturnsEmpty() throws Exception {
        File jar = new File(tempDir, "no-yml.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            output.putNextEntry(new JarEntry("com/example/SomeClass.class"));
            output.closeEntry();
        }

        PluginYmlReader.PluginYmlInfo info = PluginYmlReader.readFromJarFile(jar);

        assertThat(info.getName()).isNull();
        assertThat(info.getMain()).isNull();
        assertThat(info.getLoadAfter()).isEmpty();
    }

    @Test
    @DisplayName("jar 中有效的 plugin.yml 应解析出 name、main 与 loadAfter")
    void validPluginYmlIsParsed() throws Exception {
        File jar = writePluginYmlJar(
                "name: TestModule\n"
                        + "main: com.example.TestModule\n"
                        + "loadAfter:\n"
                        + "  - OtherModule\n");

        PluginYmlReader.PluginYmlInfo info = PluginYmlReader.readFromJarFile(jar);

        assertThat(info.getName()).isEqualTo("TestModule");
        assertThat(info.getMain()).isEqualTo("com.example.TestModule");
        assertThat(info.getLoadAfter()).containsExactly("OtherModule");
    }

    @Test
    @DisplayName("plugin.yml 中没有 main: 时 getMain() 为 null")
    void pluginYmlWithoutMainReturnsNullMain() throws Exception {
        File jar = writePluginYmlJar("name: TestModule\n");

        PluginYmlReader.PluginYmlInfo info = PluginYmlReader.readFromJarFile(jar);

        assertThat(info.getName()).isEqualTo("TestModule");
        assertThat(info.getMain()).isNull();
    }

    @Test
    @DisplayName("格式错误的 plugin.yml 返回 EMPTY 而不抛出异常")
    void malformedPluginYmlReturnsEmpty() throws Exception {
        File jar = writePluginYmlJar("name: [this is not closed\n");

        LogRecord warning = captureEmptyDescriptorWarning(() -> PluginYmlReader.readFromJarFile(jar));
        assertDiagnostic(warning.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                jar.getName(), "plugin.yml");
    }

    @ParameterizedTest
    @MethodSource("com.ultikits.ultitools.bootstrap.BootstrapFixtures#malformedDescriptorLines")
    void descriptorThatBreaksTheParserReturnsEmptyAndNamesTheJar(String line) throws Exception {
        File jar = writePluginYmlJar("name: Broken\nmain: fixture.Broken\napi-version: 700\n" + line);

        LogRecord warning = captureEmptyDescriptorWarning(() -> PluginYmlReader.readFromJarFile(jar));
        assertDiagnostic(warning.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                "Malformed plugin.yml in module JAR '" + jar.getName() + "'");
    }

    @Test
    void refusedSignatureIsNotReportedAsAMalformedDescriptor() {
        SecurityException digest = new SecurityException("digest error for plugin.yml");
        Reader signed = mock(Reader.class, invocation -> {
            throw digest;
        });

        assertThatThrownBy(() -> PluginYmlReader.load(signed)).isSameAs(digest);
    }

    @Test
    void anchorsThatDoNotContainThemselvesAreAccepted() throws Exception {
        File jar = writePluginYmlJar("name: Shared\nauthors: &people [Ann, Bob]\ncredits: [*people, *people]\n"
                + "defaults: &defaults {a: 1}\nfirst: *defaults\nsecond: *defaults\n"
                + "merged: &merged\n  <<: *merged\n  b: 2\n");

        assertThat(PluginYmlReader.readFromJarFile(jar).getName()).isEqualTo("Shared");
    }

    @Test
    void descriptorBeyondTheParsersDefaultLimitsIsAccepted() throws Exception {
        String yaml = "name: Large\nshared: &shared [a]\nuses: [" + "*shared, ".repeat(60) + "*shared]\n"
                + "deep: " + "[".repeat(60) + "]".repeat(60) + "\n";

        assertThat(PluginYmlReader.load(new StringReader(yaml)).getString("name")).isEqualTo("Large");
    }

    /** The exact message also shows that the anchor was found before the parser ran out of stack, which takes seconds. */
    @ParameterizedTest
    @ValueSource(strings = {"extra: &self {again: *self}", "extra: &self [*self]", "extra: &self [{again: *self}]",
            "extra: &self {again: [*self]}", "extra: &self {? *self : value}"})
    void anchorThatRefersToItselfIsNamedAsTheMistake(String line) {
        assertThatThrownBy(() -> PluginYmlReader.load(new StringReader("name: Broken\n" + line + "\n")))
                .isInstanceOf(InvalidConfigurationException.class).hasMessage("an anchor refers to itself");
    }

    /** The walk skips merge keys, so only the parser notices this one. A small stack runs out at once. */
    @Test
    void anchorThatReachesItselfThroughAMergeKeyIsRefused() throws Exception {
        String yaml = "name: Broken\nextra: &self\n  <<: {again: *self}\n";
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread smallStack = new Thread(null, () -> failure.set(
                catchThrowable(() -> PluginYmlReader.load(new StringReader(yaml)))), "small-stack", 256 * 1024);
        smallStack.start();
        smallStack.join();

        assertThat(failure.get()).isInstanceOf(InvalidConfigurationException.class)
                .hasMessage("an anchor refers to itself, or values are nested too deeply");
    }

    @ParameterizedTest
    @MethodSource("com.ultikits.ultitools.bootstrap.BootstrapFixtures#malformedDescriptorLines")
    void malformedDescriptorInAClassDirectoryNamesItsPath(String line) throws Exception {
        Path directory = tempDir.toPath().resolve("directory-classes");
        Files.createDirectories(directory.resolve("fixture"));
        Files.write(directory.resolve("fixture/Loose.class"), BootstrapFixtures.plainClass("fixture.Loose"));
        Path descriptor = Files.writeString(directory.resolve("plugin.yml"), "name: Broken\n" + line);
        try (URLClassLoader loader = new URLClassLoader(new URL[] {directory.toUri().toURL()}, null)) {
            Class<?> loose = loader.loadClass("fixture.Loose");
            LogRecord warning = captureEmptyDescriptorWarning(() -> PluginYmlReader.read(loose));
            assertThat(warning.getMessage()).contains(descriptor.toString());
        }
    }

    @Test
    @DisplayName("非 jar 格式的坏文件返回 EMPTY 而不抛出异常")
    void corruptArchiveReturnsEmpty() throws Exception {
        File jar = new File(tempDir, "corrupt.jar");
        Files.write(jar.toPath(), new byte[]{0x00, 0x01, 0x02, 0x03});

        LogRecord warning = captureEmptyDescriptorWarning(() -> PluginYmlReader.readFromJarFile(jar));
        assertDiagnostic(warning.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                jar.getName(), "plugin.yml");
    }

    @Test
    void malformedLooseDescriptor_remainsAnUncodedFallback() throws Exception {
        Path directory = tempDir.toPath().resolve("loose-classes");
        Path classFile = directory.resolve("fixture/Loose.class");
        Files.createDirectories(classFile.getParent());
        Files.write(classFile, BootstrapFixtures.plainClass("fixture.Loose"));
        Files.writeString(directory.resolve("plugin.yml"), "name: [this is not closed\n");
        try (URLClassLoader loader = new URLClassLoader(new URL[] {directory.toUri().toURL()}, null)) {
            Class<?> loose = loader.loadClass("fixture.Loose");
            LogRecord warning = captureEmptyDescriptorWarning(() -> PluginYmlReader.read(loose));
            assertThat(warning.getMessage()).contains("plugin.yml").doesNotContain("[ULTI-", "How to fix:");
        }
    }

    @Test
    void malformedDescriptorWithNoExceptionMessageNamesTheException() throws Exception {
        File jar = writePluginYmlJar("name: Example\n");
        try (var ignored = mockConstruction(YamlConfiguration.class,
                withSettings().defaultAnswer(RETURNS_DEEP_STUBS), (configuration, context) ->
                doThrow(new InvalidConfigurationException()).when(configuration).load(any(Reader.class)))) {
            LogRecord warning = captureEmptyDescriptorWarning(() -> PluginYmlReader.readFromJarFile(jar));
            assertDiagnostic(warning.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING,
                    jar.getName(), InvalidConfigurationException.class.getName());
            assertThat(warning.getMessage()).doesNotContain(": null");
        }
    }

    @Test
    void stagedReadLeavesRefusalReportingToItsCaller() throws Exception {
        File malformed = writePluginYmlJar("name: [malformed\n");
        File valid = writePluginYmlJar("name: Example\napi-version: 710\n");
        Logger logger = Logger.getLogger(PluginYmlReader.class.getName());
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            assertThat(PluginYmlReader.readFromStagedJar(malformed)).isSameAs(PluginYmlReader.PluginYmlInfo.EMPTY);
            assertThat(PluginYmlReader.readFromStagedJar(valid).getApiVersion()).isEqualTo("710");
            verifyNoInteractions(handler);
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void malformedDescriptorOfLoadedModuleUsesTheModuleCode() throws Exception {
        String main = "fixture.LoadedModule";
        byte[] definition = new ByteBuddy().subclass(UltiToolsPlugin.class).name(main).make().getBytes();
        Path archive = BootstrapFixtures.jar(tempDir.toPath().resolve("loaded-module.jar"),
                "name: [malformed\n", Map.of(main, definition));
        try (URLClassLoader loader = new URLClassLoader(new URL[] {archive.toUri().toURL()}, getClass().getClassLoader())) {
            Class<?> module = loader.loadClass(main);
            LogRecord warning = captureEmptyDescriptorWarning(() -> PluginYmlReader.read(module));
            assertDiagnostic(warning.getMessage(), ErrorCode.MODULE_DESCRIPTOR_MAIN_MISSING, "loaded-module.jar", "plugin.yml");
        }
    }

    private static LogRecord captureEmptyDescriptorWarning(
            java.util.function.Supplier<PluginYmlReader.PluginYmlInfo> read) {
        Logger logger = Logger.getLogger(PluginYmlReader.class.getName());
        Handler handler = mock(Handler.class);
        logger.addHandler(handler);
        try {
            assertThat(read.get()).isSameAs(PluginYmlReader.PluginYmlInfo.EMPTY);
            ArgumentCaptor<LogRecord> record = ArgumentCaptor.forClass(LogRecord.class);
            verify(handler).publish(record.capture());
            LogRecord warning = record.getValue();
            assertThat(warning.getLevel()).isEqualTo(Level.WARNING);
            assertThat(warning.getThrown()).isNull();
            return warning;
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void optionalBootstrapper_isReadFromTheModulesOwnDescriptor() throws Exception {
        File declared = writePluginYmlJar("name: Early\nmain: fixture.Main\napi-version: 700\n"
                + "bootstrapper: fixture.Early\n");
        File absent = writePluginYmlJar("name: Ordinary\nmain: fixture.Main\napi-version: 700\n");
        assertThat(PluginYmlReader.readFromJarFile(declared).getBootstrapper()).isEqualTo("fixture.Early");
        assertThat(PluginYmlReader.readFromJarFile(absent).getBootstrapper()).isNull();
        assertThat(PluginYmlReader.PluginYmlInfo.EMPTY.getBootstrapper()).isNull();
    }

    private File writePluginYmlJar(String pluginYmlContent) throws Exception {
        File jar = new File(tempDir, "plugin-" + System.nanoTime() + ".jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar.toPath()))) {
            output.putNextEntry(new JarEntry("plugin.yml"));
            output.write(pluginYmlContent.getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
        }
        return jar;
    }
}
