package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.UltiToolsTestAssertions.assertExternalPluginConnected;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.api.UltiToolsAPI;

import fixture.external.ExternalEntry;
import fixture.external.ExternalFixturePlugin;

@Isolated
class ExternalPluginsTest {
    @Test
    void acceptsExplicitEntityOnConnect() throws Exception {
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
            boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
            var plugin = (ExternalFixturePlugin) boot.server().getPluginManager().getPlugin("KitExternalFixture");
            UltiToolsAPI.disconnect(plugin);
            assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
            UltiToolsAPI.connect(plugin, ExternalEntry.class);
            ExternalPluginInProcessTest.assertPersistsInOwnFolder(plugin);
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The shared helper checks both registration owners.
    void taskAndListenerBelongToExternalPlugin() {
        // This observation disables the plugin. A class-scoped @UltiToolsTest boot would leave
        // subsequent tests disconnected, so give it its own complete lifecycle.
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
            boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
            ExternalPluginAssemblyTest.assertRegistrationOwners(boot.server(), ExternalPluginAssemblyTest.plugin(boot.server()));
        }
    }

    @Test
    void disablesExternalPluginAndReleasesItsAdapterBeforeFrameworkShutdown() throws IOException {
        ExternalFixturePlugin plugin;
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
            boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
            plugin = (ExternalFixturePlugin) boot.server().getPluginManager().getPlugin("KitExternalFixture");
            assertExternalPluginConnected(plugin);
            var root = boot.server().getPluginManager().getParentTemporaryDirectory().toPath();
            assertThat(plugin.getDataFolder().toPath()).isEqualTo(root.resolve("plugins/KitExternalFixture"));
        }
        assertThat(plugin.wasDisabledWhileFrameworkEnabled()).isTrue();
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(MockBukkit.isMocked()).isFalse();
        assertThatThrownBy(() -> assertExternalPluginConnected(plugin))
                .isInstanceOf(AssertionError.class)
                .hasMessageContainingAll("ULTI-TEST-SERVER-019", "KitExternalFixture", "UltiTools does not report it connected");
    }

    @Test
    void refusesNonLiveInstanceEvenWhenItReportsConnected() {
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
            boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
            var stale = mock(ExternalFixturePlugin.class);
            when(stale.getName()).thenReturn("KitExternalFixture");
            when(stale.isEnabled()).thenReturn(true);
            try (var api = mockStatic(UltiToolsAPI.class, CALLS_REAL_METHODS)) {
                api.when(() -> UltiToolsAPI.isConnected(stale)).thenReturn(true);
                assertThatThrownBy(() -> assertExternalPluginConnected(stale))
                        .isInstanceOf(AssertionError.class).hasMessageContainingAll("ULTI-TEST-SERVER-019", "KitExternalFixture");
            }
        }
    }

    @Test
    void reportsAnOnDisableFailureFromMockBukkit() {
        ExternalFixturePlugin.failDisable(true);
        try {
            assertThatThrownBy(() -> {
                try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
                    boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class));
                }
            }).isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-INPROC-012", "KitExternalFixture")
                    .hasRootCauseMessage("fixture onDisable failed");
            assertThat(MockBukkit.isMocked()).isFalse();
        } finally {
            ExternalFixturePlugin.failDisable(false);
        }
    }

    @Test
    void refusesLegacyDescriptorWithOnlySoftDependency(@TempDir Path root) throws Exception {
        assertDependencyRefused(root, "plugin.yml", "softdepend: [UltiTools]", "needs depend: [UltiTools]");
    }

    @Test
    void refusesPaperDescriptorWithWrongLoadOrder(@TempDir Path root) throws Exception {
        assertDependencyRefused(root, "paper-plugin.yml", "dependencies: {server: {UltiTools: {load: AFTER}}}",
                "needs load: BEFORE");
    }

    private static void assertDependencyRefused(Path root, String file, String dependency, String problem) throws Exception {
        Path source = Files.createDirectory(root.resolve("compiled"));
        Files.writeString(source.resolve(file), """
                name: KitExternalFixture
                version: 1.0.0
                main: fixture.external.ExternalFixturePlugin
                api-version: '26.3'
                """ + dependency + "\n");
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of());
             var frameworkBoot = mockStatic(FrameworkBoot.class, CALLS_REAL_METHODS)) {
            frameworkBoot.when(() -> FrameworkBoot.codeSource(ExternalFixturePlugin.class)).thenReturn(source);
            assertThatThrownBy(() -> boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class)))
                    .isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-SERVER-018", file, problem);
            assertThat(boot.server().getPluginManager().getPlugin("KitExternalFixture")).isNull();
        }
    }

    @Test
    void refusesPluginThatDoesNotConnect() {
        ExternalFixturePlugin.omitConnect(true);
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of())) {
            assertThatThrownBy(() -> boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class)))
                    .isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-INPROC-009", "KitExternalFixture", "What happened:",
                            "How to fix: Call UltiToolsAPI.connect(this)", "Where to read:");
        } finally {
            ExternalFixturePlugin.omitConnect(false);
        }
        assertThat(MockBukkit.isMocked()).isFalse();
    }

    @Test
    void preservesFrameworkMessageWhenPluginConnectsTooEarly() {
        try (var boot = FrameworkBoot.start(List.of(), List.of(), Map.of());
             var framework = mockStatic(UltiTools.class, CALLS_REAL_METHODS)) {
            // Reproduce the public API's real refusal even if a prior test left its singleton assigned.
            framework.when(UltiTools::getInstance).thenReturn(null);
            assertThatThrownBy(() -> boot.enableExternalPlugins(List.of(ExternalFixturePlugin.class)))
                    .isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-INPROC-010", ExternalFixturePlugin.class.getName(),
                            "before UltiTools was enabled", "How to fix:", "Where to read:")
                    .hasRootCauseMessage("UltiTools is not loaded! If it is installed, it was disabled or did not start; "
                            + "the server log above says why. Otherwise declare UltiTools as a dependency: "
                            + "dependencies.server.UltiTools in paper-plugin.yml, or depend: [UltiTools] in plugin.yml");
        }
    }

    @Test
    void refusesToEnableAnExternalPluginWithoutAnEnabledFramework(@TempDir Path root) {
        var server = MockBukkit.mock();
        try (var plugins = new ExternalPlugins(server, root)) {
            assertThatThrownBy(() -> plugins.enable(ExternalFixturePlugin.class))
                    .isInstanceOf(InProcessDiagnostic.Failure.class)
                    .hasMessageContainingAll("ULTI-TEST-INPROC-010", "KitExternalFixture", "before UltiTools is enabled");
        } finally {
            MockBukkit.unmock();
        }
    }
}
