package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import java.util.ArrayList;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PluginManagerOverrideDispatchTest {

    enum EntryPoint {
        RELOAD, EXTERNAL_REGISTRATION, CONFIG_BINDINGS, ENTITY_SCAN, ERROR_ATTRIBUTION
    }

    @ParameterizedTest
    @EnumSource(EntryPoint.class)
    void managerCallReachesSubclassOverride(EntryPoint entryPoint) {
        RecordingManager manager = new RecordingManager();
        switch (entryPoint) {
            case RELOAD -> manager.reload();
            case EXTERNAL_REGISTRATION -> manager.registerExternal(mock(ExternalPluginAdapter.class));
            case CONFIG_BINDINGS -> manager.applyReloadedConfigBindings(mock(UltiToolsPlugin.class));
            case ENTITY_SCAN -> manager.scanPluginEntities("Probe", UltiToolsPlugin.class);
            case ERROR_ATTRIBUTION -> manager.errorReportOrigin(Assertions.class);
            default -> throw new AssertionError("Unhandled entry point: " + entryPoint);
        }
        assertThat(manager.calls).containsExactly(entryPoint);
    }

    private static final class RecordingManager extends PluginManager {
        private final List<EntryPoint> calls = new ArrayList<>();

        @Override
        public List<String> reloadAllAndReport() {
            calls.add(EntryPoint.RELOAD);
            return List.of();
        }

        @Override
        public void registerExternal(ExternalPluginAdapter adapter, Class<?>[] additionalEntities) {
            calls.add(EntryPoint.EXTERNAL_REGISTRATION);
        }

        @Override
        public void applyReloadedConfigBindings(UltiToolsPlugin plugin, ReloadReport report) {
            calls.add(EntryPoint.CONFIG_BINDINGS);
        }

        @Override
        public String[] getPluginScanPackages(Class<? extends UltiToolsPlugin> pluginClass) {
            calls.add(EntryPoint.ENTITY_SCAN);
            return new String[] {"unused.probe.package"};
        }

        @Override
        public List<UltiToolsPlugin> getPluginList() {
            calls.add(EntryPoint.ERROR_ATTRIBUTION);
            return List.of();
        }
    }
}
