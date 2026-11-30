package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mockStatic;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;

import fixture.external.ExternalFixturePlugin;

@Isolated
class ExternalPluginsTest {
    @Test
    void disablesExternalPluginAndReleasesItsAdapterBeforeFrameworkShutdown(@TempDir Path root) {
        ExternalFixturePlugin plugin;
        try (var boot = FrameworkBoot.start(root, List.of())) {
            boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
            plugin = (ExternalFixturePlugin) boot.server().getPluginManager().getPlugin("KitExternalFixture");
            assertExternalPluginConnected(plugin);
            assertThat(plugin.getDataFolder().toPath()).isEqualTo(root.resolve("plugins/KitExternalFixture"));
        }
        assertThat(plugin.wasDisabledWhileFrameworkEnabled()).isTrue();
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(MockBukkit.isMocked()).isFalse();
        assertThatThrownBy(() -> assertExternalPluginConnected(plugin))
                .isInstanceOf(AssertionError.class).hasMessageContaining("UltiTools does not report it connected");
    }

    @Test
    void refusesPluginThatDoesNotConnect(@TempDir Path root) {
        ExternalFixturePlugin.omitConnect(true);
        try (var boot = FrameworkBoot.start(root, List.of())) {
            assertThatThrownBy(() -> boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class)))
                    .isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContaining("ULTI-TEST-INPROC-009", "KitExternalFixture", "What happened:",
                            "How to fix: Call UltiToolsAPI.connect(this)", "Where to read:");
        } finally {
            ExternalFixturePlugin.omitConnect(false);
        }
        assertThat(MockBukkit.isMocked()).isFalse();
    }

    @Test
    void preservesFrameworkMessageWhenPluginConnectsTooEarly(@TempDir Path root) {
        try (var boot = FrameworkBoot.start(root, List.of());
             var framework = mockStatic(UltiTools.class, CALLS_REAL_METHODS)) {
            // Reproduce the public API's real refusal even if a prior test left its singleton assigned.
            framework.when(UltiTools::getInstance).thenReturn(null);
            assertThatThrownBy(() -> boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class)))
                    .isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContaining("ULTI-TEST-INPROC-010", ExternalFixturePlugin.class.getName(),
                            "before UltiTools was enabled", "How to fix:", "Where to read:")
                    .hasRootCauseMessage("UltiTools is not loaded! Declare UltiTools as a dependency: "
                            + "dependencies.server.UltiTools in paper-plugin.yml, or depend: [UltiTools] in plugin.yml");
        }
    }

    @Test
    void refusesToEnableAnExternalPluginWithoutAnEnabledFramework(@TempDir Path root) {
        var server = MockBukkit.mock();
        try (var plugins = new ExternalPlugins(server, root)) {
            assertThatThrownBy(() -> plugins.enable(ExternalFixturePlugin.class))
                    .isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContaining("ULTI-TEST-INPROC-010", "KitExternalFixture", "before UltiTools is enabled");
        } finally {
            MockBukkit.unmock();
        }
    }
}
