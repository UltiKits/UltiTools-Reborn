package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.utils.ModuleContentLedger;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.PluginYmlReader;

import fixture.classpathboot.ClasspathProbeBootstrap;

class ClasspathTestBootPreparationTest {
    private static final String PROBE = "BootstrapProbe";
    private static final String HOOK = ClasspathProbeBootstrap.class.getName();

    @TempDir Path server;
    private final ModuleContentLedger previousLedger = ModuleContentLedgers.current();
    private final List<String> hookMessages = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();

    ClasspathTestBootPreparationTest() {
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord record) {
                if (record.getLoggerName() != null && record.getLoggerName().startsWith("UltiTools/")) {
                    hookMessages.add(record.getMessage());
                }
            }
            @Override public void flush() { /* No buffered output. */ }
            @Override public void close() { /* No owned resource. */ }
        });
    }

    @AfterEach
    void restoreLedger() {
        ModuleContentLedgers.install(previousLedger);
    }

    @Test
    void classDirectoryOnly_declaredTagRequiresRealPaper() throws Exception {
        Path data = dataFolder();
        Path root = probeRoot();
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), logger, List.of(source(PROBE, root)));
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapsRun()).isEqualTo(1);
            assertThat(result.bootstrapFailures()).isEmpty();
            assertThat(result.modulesRequiringRealServer()).containsExactly(PROBE);
            assertThat(result.admission().entries()).isEmpty();
            assertThat(hookMessages).containsExactly("Bootstrap source: " + root);
            assertThat(data.resolve("bootstrap")).doesNotExist();
        }
    }

    @Test
    void installedJarOnly_declaredTagStillRequiresRealPaper() throws Exception {
        Path data = dataFolder();
        String hook = "fixture.InstalledTagHook"; // This binary name is supplied only by the JAR.
        Path installed = BootstrapFixtures.jar(moduleJar(data), BootstrapFixtures.descriptor(PROBE, hook),
                Map.of(hook, BootstrapFixtures.tagHook(hook)));
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), logger, List.of());
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapsRun()).isEqualTo(1);
            assertThat(result.bootstrapFailures()).isEmpty();
            assertThat(result.modulesRequiringRealServer()).containsExactly(PROBE);
            assertThat(result.admission().entries()).containsOnlyKeys(installed);
        }
    }

    @Test
    void sameHookBytesInBothSources_refusesJarButRunsDirectory() throws Exception {
        Path data = dataFolder();
        Path root = probeRoot();
        byte[] bytes = Files.readAllBytes(root.resolve(HOOK.replace('.', '/') + ".class"));
        Path installed = BootstrapFixtures.jar(moduleJar(data), BootstrapFixtures.descriptor(PROBE, HOOK),
                Map.of(HOOK, bytes));
        var directory = new ModuleSource(PluginYmlReader.readFromJarFile(installed.toFile()), root);
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), logger, List.of(directory));
        try (var ignored = result.classLoader()) {
            // Parent-first loading selects the directory's definition even for the JAR's attempt.
            assertThat(result.bootstrapFailures()).containsOnlyKeys(installed);
            Throwable refusal = result.bootstrapFailures().get(installed);
            assertThat(refusal).isInstanceOf(IllegalStateException.class)
                    .hasMessage("bootstrapper class is not in this module's JAR");
            assertThat(result.admission().entries().get(installed).getBootstrapFailure()).isSameAs(refusal);
            assertThat(result.bootstrapsRun()).isEqualTo(2);
            assertThat(result.modulesRequiringRealServer()).containsExactly(PROBE);
            assertThat(hookMessages).containsExactly("Bootstrap source: " + root);
        }
    }

    @Test
    void classDirectoryHookWithoutContent_doesNotBlockOrTouchTheLedger() throws Exception {
        Path data = dataFolder();
        Path root = probeRoot();
        Path ledgerFile = Files.writeString(Files.createDirectory(data.resolve("bootstrap")).resolve("contributions.json"),
                "Existing record: test preparation must not read or quarantine it");
        ModuleContentLedger sentinel = mock(ModuleContentLedger.class);
        ModuleContentLedgers.install(sentinel);
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), logger,
                List.of(source("WithoutContent", root)));
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapsRun()).isEqualTo(1);
            assertThat(result.bootstrapFailures()).isEmpty();
            assertThat(result.modulesRequiringRealServer()).isEmpty();
            assertThat(result.transactions()).isNotNull();
            assertThat(hookMessages).containsExactly("Bootstrap source: " + root);
            assertThat(ledgerFile).hasContent("Existing record: test preparation must not read or quarantine it");
            assertThat(ModuleContentLedgers.current()).isSameAs(sentinel);
        }
    }

    @Test
    void classDirectoryWithDifferentCodeRoot_refusesTheHookWithoutAdmittingTheDirectory() throws Exception {
        Path root = Files.createDirectory(server.resolve("another-root"));
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder().toFile(), logger, List.of(source(PROBE, root)));
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapFailures()).containsOnlyKeys(root);
            assertThat(result.bootstrapFailures().get(root)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("code root directory");
            assertThat(result.admission().entries()).isEmpty();
            assertThat(result.modulesRequiringRealServer()).isEmpty();
            assertThat(hookMessages).isEmpty();
        }
    }

    @Test
    void classDirectoryEmbeddedPack_requiresRealPaperWithoutStagingIt() throws Exception {
        Path data = dataFolder();
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), logger,
                List.of(source("ClasspathPack", probeRoot())));
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapFailures()).isEmpty();
            assertThat(result.modulesRequiringRealServer()).containsExactly("ClasspathPack");
            assertThat(data.resolve("bootstrap")).doesNotExist();
        }
    }

    @Test
    void classDirectoryPackWithWorldgen_refusesTheSameContentAsAJar() throws IOException {
        Path pack = Files.createDirectories(server.resolve("datapacks/probe"));
        Files.writeString(pack.resolve("pack.mcmeta"), "{}");
        Files.createDirectories(pack.resolve("overlay/data/example/worldgen"));
        var contributions = new ModuleContributions(PROBE, server, true);

        assertThatThrownBy(() -> contributions.datapacks().embedded("probe"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("contains world-generation data (overlay/data/example/worldgen/)");
        assertThat(contributions.ledgerEntries()).isEmpty();
    }

    private Path dataFolder() throws IOException {
        return Files.createDirectories(server.resolve("plugins/UltiTools"));
    }

    private static Path moduleJar(Path data) {
        return ModuleFileTransactions.modulesFolder(data.toFile()).toPath().resolve("probe.jar");
    }

    private static Path probeRoot() throws URISyntaxException {
        return Path.of(ClasspathProbeBootstrap.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    private static ModuleSource source(String name, Path root) {
        var descriptor = mock(PluginYmlReader.PluginYmlInfo.class);
        when(descriptor.getName()).thenReturn(name);
        when(descriptor.getBootstrapper()).thenReturn(HOOK);
        return new ModuleSource(descriptor, root);
    }
}
