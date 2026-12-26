package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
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
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.LogStreamManager;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.TestHelper;

@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class,
        TestHelper.UltiToolsStateExtension.class})
class RealFrameworkTestBootTest {
    private static final String FIRST_BOOT_COMPLETER = "@first-boot-fixture";

    @Test
    void realFrameworkEnablesTwiceWithoutKeepingDisabledSingletons(@TempDir Path serverRoot) throws Exception {
        Field frameworkSingleton = field(UltiTools.class, "ultiTools");
        Field completionSingleton = field(TabCompletionManager.class, "instance");
        Field logSingleton = field(LogStreamManager.class, "instance");
        Object previousCompletions = completionSingleton.get(null);
        Object previousLogStream = logSingleton.get(null);
        var previousLedger = ModuleContentLedgers.current();
        // Keep the first cycle from registering into objects left by unrelated tests. Nothing
        // clears the singleton fields between cycles except the framework's own disable path.
        MockBukkitHelper.ensureCleanState();
        try {
            frameworkSingleton.set(null, null);
            completionSingleton.set(null, null);
            logSingleton.set(null, null);
            EnabledCycle first = runCycle(serverRoot.resolve("first"), completions -> {
                completions.register(FIRST_BOOT_COMPLETER, context -> List.of("first-boot"));
                assertThat(completions.getCompleter(FIRST_BOOT_COMPLETER)).isNotNull();
            });
            UltiTools betweenCycles = UltiTools.getInstance();
            EnabledCycle second = runCycle(serverRoot.resolve("second"), completions -> {
                assertThat(completions.getCompleter(TabCompletionManager.BOOLEAN)).isNotNull();
            });

            assertAll(
                    () -> assertThat(betweenCycles).as("framework singleton after the first disable").isNull(),
                    () -> assertThat(UltiTools.getInstance()).as("framework singleton after the second disable").isNull(),
                    () -> assertThat(second.framework()).isNotSameAs(first.framework()),
                    () -> assertThat(second.completions().getCompleter(FIRST_BOOT_COMPLETER))
                            .as("first boot registration must not reach the second boot").isNull(),
                    () -> assertThat(second.logStream()).as("log stream manager for the second boot")
                            .isNotSameAs(first.logStream()),
                    () -> assertDoesNotThrow(first.logStream()::shutdown));
        } finally {
            MockBukkitHelper.safeUnmock();
            completionSingleton.set(null, previousCompletions);
            logSingleton.set(null, previousLogStream);
            ModuleContentLedgers.install(previousLedger);
        }
    }

    private static EnabledCycle runCycle(Path root, Consumer<TabCompletionManager> whileEnabled) throws Exception {
        var cycle = new AtomicReference<EnabledCycle>();
        boot(root, "", server -> { }, framework -> {
            assertThat(framework.isEnabled()).isTrue();
            assertThat(UltiTools.getInstance()).isSameAs(framework);
            assertThat(framework.getDependenceManagers()).isNotNull();
            assertThat(framework.getDataStore()).isInstanceOf(SQLiteDataStore.class);
            assertThat(framework.getPluginManager()).isNotNull();
            assertThat(framework.getServerMonitorManager()).isNotNull();
            assertThat(framework.getLogStreamManager()).isNotNull();
            var completions = TabCompletionManager.getInstance();
            whileEnabled.accept(completions);
            cycle.set(new EnabledCycle(framework, completions, framework.getLogStreamManager()));
        });
        return cycle.get();
    }

    /**
     * Runs the production startup once with {@code config} at the top of {@code config.yml}, and stops the server.
     *
     * @param beforeLoad receives the server before the framework loads
     * @param check      receives the framework after its {@code onEnable} returned
     */
    static void boot(Path root, String config, Consumer<ServerMock> beforeLoad, Consumer<UltiTools> check) throws Exception {
        // Boot with local storage and no external telemetry. The production startup code still runs.
        boot(root, file -> Files.writeString(file, config + "ultipanel:\n  capabilities:\n    logs: false\n"), beforeLoad, check);
    }

    /** The same start, with {@code config.yml} left as {@code configFile} creates it. */
    static void boot(Path root, ConfigFile configFile, Consumer<ServerMock> beforeLoad, Consumer<UltiTools> check)
            throws Exception {
        boot(root, configFile, beforeLoad, UnaryOperator.identity(), check);
    }

    /** The same start, in which the framework receives what {@code bootstrap} makes of the test bootstrap's result. */
    static void boot(Path root, ConfigFile configFile, Consumer<ServerMock> beforeLoad,
                     UnaryOperator<BootstrapResult> bootstrap, Consumer<UltiTools> check) throws Exception {
        ServerMock server = assertDoesNotThrow(() -> MockBukkit.mock());
        try {
            Path plugins = Files.createDirectories(root.resolve("plugins"));
            setMockPluginParent(server.getPluginManager(), plugins.toFile());
            beforeLoad.accept(server);
            PluginDescriptionFile description = description();
            Path data = Files.createDirectory(plugins.resolve(description.getName() + "-" + description.getVersion()));
            configFile.create(data.resolve("config.yml"));
            Path metrics = Files.createDirectory(plugins.resolve("bStats"));
            Files.writeString(metrics.resolve("config.yml"), "enabled: false\nserverUuid: 00000000-0000-4000-8000-000000000001\n");

            BootstrapResult prepared = UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger());
            try (var ignored = prepared.classLoader()) {
                try {
                    assertThat(prepared.isTestBoot()).isTrue();
                    assertThat(prepared.classPathFailure()).isNull();
                    assertThat(prepared.modulesRequiringRealServer()).isEmpty();
                    // MockBukkit's unimplemented operations abort JUnit tests; here they must fail the smoke test.
                    UltiTools framework = assertDoesNotThrow(() -> MockBukkit.loadWith(UltiTools.class, description, bootstrap.apply(prepared)));
                    assertThat(framework.getDataFolder()).isEqualTo(data.toFile());
                    check.accept(framework);
                } finally {
                    assertDoesNotThrow(MockBukkit::unmock);
                }
            }
        } finally {
            MockBukkitHelper.safeUnmock();
        }
    }

    @FunctionalInterface
    interface ConfigFile {
        void create(Path file) throws IOException;
    }

    private record EnabledCycle(UltiTools framework, TabCompletionManager completions, LogStreamManager logStream) {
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

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Isolate framework singletons and MockBukkit's plugin directory.
    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
