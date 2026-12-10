package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.CALLS_REAL_METHODS;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.logging.Logger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.utils.ModuleContentLedger;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.ModuleFileTransactions;

class TestBootPreparationTest {
    @TempDir Path server;

    private final ModuleContentLedger previousLedger = ModuleContentLedgers.current();

    @AfterEach
    void restoreLedger() {
        ModuleContentLedgers.install(previousLedger);
    }

    @Test
    void testBootRunsAdmittedHooksWithoutNeedingContentChannels() throws Exception {
        Path data = Files.createDirectories(server.resolve("plugins/UltiTools"));
        Path modules = ModuleFileTransactions.modulesFolder(data.toFile()).toPath();
        String hook = "fixture.OrdinaryHook";
        Path admitted = BootstrapFixtures.jar(modules.resolve("ordinary.jar"),
                BootstrapFixtures.descriptor("Ordinary", hook), Map.of(hook, BootstrapFixtures.hook(hook, null)));
        String legacyHook = "fixture.LegacyHook";
        Path rejected = BootstrapFixtures.jar(modules.resolve("legacy.jar"),
                BootstrapFixtures.descriptor("Legacy", legacyHook).replace("api-version: 700", "api-version: 630"),
                Map.of(legacyHook, BootstrapFixtures.contentHook(legacyHook, null)));

        BootstrapResult result = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger());

        try (var loader = result.classLoader()) {
            assertThat(result.isTestBoot()).isTrue();
            assertThat(result.classPathFailure()).isNull();
            assertThat(result.modulesRequiringRealServer()).isEmpty();
            assertThat(result.bootstrapsRun()).isEqualTo(1);
            assertThat(result.bootstrapFailures()).isEmpty();
            assertThat(result.transactions()).isNotNull();
            assertThat(loader.getURLs()).contains(admitted.toUri().toURL()).doesNotContain(rejected.toUri().toURL());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"enchantment", "tag", "datapack"})
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    void anyContentChannelRequiresRealPaper(String channel) throws Exception {
        Path data = Files.createDirectories(server.resolve("plugins/UltiTools"));
        Path modules = ModuleFileTransactions.modulesFolder(data.toFile()).toPath();
        String hook = "fixture.ContentHook";
        byte[] bytes = switch (channel) {
            case "enchantment" -> BootstrapFixtures.contentHook(hook, null);
            case "tag" -> BootstrapFixtures.tagHook(hook);
            case "datapack" -> BootstrapFixtures.datapackHook(hook);
            default -> throw new AssertionError(channel);
        };
        BootstrapFixtures.jar(modules.resolve("content.jar"), BootstrapFixtures.descriptor("ContentModule", hook),
                Map.of(hook, bytes), Map.of("datapacks/probe/pack.mcmeta", """
                        {"pack":{"description":"Fixture","pack_format":94}}
                        """));
        ModuleContentLedger sentinel = mock(ModuleContentLedger.class);
        ModuleContentLedgers.install(sentinel);

        BootstrapResult result = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger());

        try (var loader = result.classLoader()) {
            assertThat(result.isTestBoot()).isTrue();
            assertThat(result.classPathFailure()).isNull();
            assertThat(result.bootstrapFailures()).isEmpty();
            assertThat(result.bootstrapsRun()).isEqualTo(1);
            assertThat(result.modulesRequiringRealServer()).containsExactly("ContentModule");
            assertThat(loader.findResource("datapacks/probe/pack.mcmeta")).as("aborted loader is closed").isNull();
            var handoff = UltiTools.class.getDeclaredMethod("consumeBootstrap", BootstrapResult.class);
            handoff.setAccessible(true);
            var framework = mock(UltiTools.class, CALLS_REAL_METHODS);
            assertThatThrownBy(() -> handoff.invoke(framework, result)).isInstanceOf(InvocationTargetException.class)
                    .cause().isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("real Paper server").hasMessageContaining("ContentModule");
            assertThat(data.resolve("bootstrap")).doesNotExist();
            assertThat(ModuleContentLedgers.current()).isSameAs(sentinel);
        }
    }
}
