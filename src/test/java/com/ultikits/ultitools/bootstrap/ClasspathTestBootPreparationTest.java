package com.ultikits.ultitools.bootstrap;

import static com.ultikits.ultitools.exceptions.ModuleDiagnosticAssertions.assertDiagnostic;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.manager.ModuleApiLevels;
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
            assertThat(refusal).isInstanceOf(IllegalStateException.class);
            assertDiagnostic(refusal.getMessage(), ErrorCode.MODULE_BOOTSTRAPPER_CLASS_FOREIGN,
                    installed.getFileName().toString(), HOOK);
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
            assertThat(hookMessages).isEmpty();
            assertTestBootBlocked(result, PROBE, "bootstrap hook failed");
        }
    }

    @Test
    void classDirectoryHookThrows_blocksTestBoot() throws Exception {
        String module = "ThrowingHook";
        Path root = probeRoot();
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder().toFile(), logger,
                List.of(source(module, root)));
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapFailures().get(root)).hasMessage("Fixture hook failed");
            assertTestBootBlocked(result, module, "bootstrap hook failed");
            assertThat(result.classPathFailure()).hasCause(result.bootstrapFailures().get(root));
        }
    }

    @Test
    void classDirectoryHookMissingFromClassPath_blocksTestBoot() throws Exception {
        Path root = probeRoot();
        var descriptor = descriptor(PROBE, "fixture.classpathboot.AbsentBootstrap", minimumApiVersion());
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder().toFile(), logger,
                List.of(new ModuleSource(descriptor, root)));
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapFailures().get(root)).isInstanceOf(ClassNotFoundException.class);
            assertTestBootBlocked(result, PROBE, "bootstrap hook failed");
        }
    }

    @Test
    void classDirectoryHookDeclaresWorldgen_blocksTestBoot() throws Exception {
        String module = "ClasspathWorldgen";
        Path root = probeRoot();
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder().toFile(), logger,
                List.of(source(module, root)));
        try (var ignored = result.classLoader()) {
            assertThat(result.bootstrapFailures().get(root)).isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("contains world-generation data (data/example/worldgen/)");
            assertTestBootBlocked(result, module, "bootstrap hook failed");
            assertThat(result.classPathFailure()).hasCause(result.bootstrapFailures().get(root));
        }
    }

    @Test
    void classDirectoryRefusalsTakePrecedenceOverRealServerContent() throws Exception {
        Path root = probeRoot();
        var stale = new ModuleSource(descriptor("StaleApi", null, "699"), root);
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder().toFile(), logger,
                List.of(source(PROBE, root), source("ThrowingHook", root), stale));
        try (var ignored = result.classLoader()) {
            assertTestBootBlocked(result, "ThrowingHook", "bootstrap hook failed");
            assertThat(result.classPathFailure()).hasMessageContainingAll("StaleApi", "api-version")
                    .hasMessageNotContaining(PROBE);
            assertThat(result.classPathFailure().getSuppressed()).hasSize(2);
            assertThat(result.bootstrapsRun()).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"699", "26.3"})
    void classDirectoryWithUnsupportedApi_refusesBeforeRunningHook(String apiVersion) throws Exception {
        var result = UltiToolsBootstrap.prepareWithoutPaperContext(dataFolder().toFile(), logger,
                List.of(new ModuleSource(descriptor(PROBE, HOOK, apiVersion), probeRoot())));
        try (var ignored = result.classLoader()) {
            assertTestBootBlocked(result, PROBE, "api-version");
            assertThat(result.classPathFailure()).hasMessageContaining(minimumApiVersion());
            assertThat(result.bootstrapsRun()).isZero();
            assertThat(result.admission().entries()).isEmpty();
            assertThat(hookMessages).isEmpty();
        }
    }

    @Test
    void nullCodeRoot_reportsTheModuleName() {
        var descriptor = descriptor(PROBE, HOOK, minimumApiVersion());
        assertThatThrownBy(() -> new ModuleSource(descriptor, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContainingAll(PROBE, "code root");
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

    private static void assertTestBootBlocked(BootstrapResult result, String module, String reason) {
        assertThat(result.isTestBoot()).isTrue();
        assertThat(result.classPathFailure()).hasMessageContainingAll(module, reason);
        assertThat(result.modulesRequiringRealServer()).isEmpty();
        assertThatThrownBy(result::transactions).isInstanceOf(IllegalStateException.class)
                .hasCause(result.classPathFailure());
    }

    private static String minimumApiVersion() {
        return Integer.toString(ModuleApiLevels.MIN_INSTALLABLE_API_LEVEL);
    }

    private static ModuleSource source(String name, Path root) {
        return new ModuleSource(descriptor(name, HOOK, minimumApiVersion()), root);
    }

    private static PluginYmlReader.PluginYmlInfo descriptor(String name, String hook, String apiVersion) {
        var descriptor = mock(PluginYmlReader.PluginYmlInfo.class);
        when(descriptor.getName()).thenReturn(name);
        when(descriptor.getBootstrapper()).thenReturn(hook);
        when(descriptor.getApiVersion()).thenReturn(apiVersion);
        return descriptor;
    }
}
