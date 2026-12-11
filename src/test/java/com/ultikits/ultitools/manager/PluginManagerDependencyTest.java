package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

import com.ultikits.ultitools.abstracts.ReloadReport;

class PluginManagerDependencyTest {
    @Test
    void reloadResolvesEachLoggerAndExternalCallbackAtTheOriginalCallSite() {
        List<String> calls = new ArrayList<>();
        JavaPlugin external = mock(JavaPlugin.class);
        when(external.getName()).thenReturn("External");
        PluginManager manager = new PluginManager() {
            @Override
            List<JavaPlugin> getConnectedExternalPlugins() {
                calls.add("connected plugins");
                return List.of(external);
            }
        };
        ModuleReload reload = new ModuleReload(() -> {
            calls.add("logger lookup");
            return new Logger("test", null) {
                @Override
                public void log(Level level, String message) {
                    calls.add("log: " + level + " " + message);
                }
            };
        }, plugin -> {
            assertThat(plugin).isSameAs(external);
            calls.add("reload external");
            return new ReloadReport();
        }, (key, args) -> {
            calls.add("render summary");
            return key.toString();
        });

        assertThat(calls).isEmpty();

        List<String> summary = reload.reloadAllAndReport(manager);

        assertThat(summary).containsExactly(ManagerKeys.RELOAD_SUMMARY_ALL.toString(),
                ManagerKeys.RELOAD_EXTERNAL_SUMMARY_ALL.toString());
        assertThat(calls).containsExactly(
                "logger lookup", "log: INFO [UltiTools-API] Reloading all plugins...",
                "connected plugins", "reload external", "render summary", "render summary",
                "logger lookup", "log: INFO [UltiTools-API] " + summary.get(0),
                "logger lookup", "log: INFO [UltiTools-API] " + summary.get(1),
                "logger lookup", "log: WARNING [UltiTools-API] Reload only refreshes configuration and messages. "
                        + "Restart the server to install or uninstall plugins.");
    }
}
