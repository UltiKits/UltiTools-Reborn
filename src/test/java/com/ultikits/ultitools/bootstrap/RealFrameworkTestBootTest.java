package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.plugin.PluginManagerMock;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;

@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class RealFrameworkTestBootTest {
    @Test
    void realFrameworkEnablesOnMockBukkit(@TempDir Path serverRoot) throws Exception {
        Field singleton = field(UltiTools.class, "ultiTools");
        Object previousFramework = singleton.get(null);
        var previousLedger = ModuleContentLedgers.current();
        MockBukkitHelper.ensureCleanState();
        try {
            ServerMock server = assertDoesNotThrow(() -> MockBukkit.mock());
            Path plugins = Files.createDirectory(serverRoot.resolve("plugins"));
            setMockPluginParent(server.getPluginManager(), plugins.toFile());
            PluginDescriptionFile description = description();
            Path data = Files.createDirectory(plugins.resolve(description.getName() + "-" + description.getVersion()));
            // Boot with local storage and no external telemetry. The production startup code still runs.
            Files.writeString(data.resolve("config.yml"), "ultipanel:\n  capabilities:\n    logs: false\n");
            Path metrics = Files.createDirectory(plugins.resolve("bStats"));
            Files.writeString(metrics.resolve("config.yml"), "enabled: false\nserverUuid: 00000000-0000-4000-8000-000000000001\n");

            BootstrapResult prepared = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger());
            try (var ignored = prepared.classLoader()) {
                try {
                    assertThat(prepared.isTestBoot()).isTrue();
                    assertThat(prepared.classPathFailure()).isNull();
                    assertThat(prepared.modulesRequiringRealServer()).isEmpty();
                    // MockBukkit's unimplemented operations abort JUnit tests; here they must fail the smoke test.
                    UltiTools framework = assertDoesNotThrow(() -> MockBukkit.loadWith(UltiTools.class, description, prepared));
                    assertThat(framework.getDataFolder()).isEqualTo(data.toFile());
                    assertThat(framework.isEnabled()).isTrue();
                    assertThat(UltiTools.getInstance()).isSameAs(framework);
                    assertThat(framework.getDependenceManagers()).isNotNull();
                    assertThat(framework.getDataStore()).isInstanceOf(SQLiteDataStore.class);
                    assertThat(framework.getPluginManager()).isNotNull();
                    assertThat(framework.getServerMonitorManager()).isNotNull();
                } finally {
                    assertDoesNotThrow(MockBukkit::unmock);
                }
            }
        } finally {
            MockBukkitHelper.safeUnmock();
            singleton.set(null, previousFramework);
            ModuleContentLedgers.install(previousLedger);
        }
    }

    private static PluginDescriptionFile description() throws IOException, InvalidDescriptionException {
        try (var input = Objects.requireNonNull(UltiTools.class.getResourceAsStream("/paper-plugin.yml"))) {
            return new PluginDescriptionFile(input);
        }
    }

    private static void setMockPluginParent(PluginManagerMock manager, File plugins) throws ReflectiveOperationException {
        // Until the test boot can own a server-root scope, give the mock data folder the same
        // grandparent as on Paper. Never let the real lifecycle resolve the system temp directory.
        @SuppressWarnings("unchecked")
        AtomicReference<File> parent = (AtomicReference<File>) field(PluginManagerMock.class, "parentTemporaryDirectory").get(manager);
        parent.set(plugins);
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Keep the framework singleton and MockBukkit files test-local.
    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
