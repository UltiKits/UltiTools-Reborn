package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.handler.ConsoleMirror;
import com.ultikits.ultitools.handler.ServerLogRedaction;
import com.ultikits.ultitools.utils.Metrics;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.ModuleContentLedgers;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.ServerRoot;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;
import org.bukkit.craftbukkit.util.ForwardLogHandler;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.plugin.PluginManagerMock;

@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class})
@ExtendWith(FrameworkLoggersExtension.class)
class ServerOnlyLifecycleStepsTest {
    @Test
    void testBootSkipsMetricsAndConsoleMirror(@TempDir Path root) throws Exception {
        try (var metrics = mockConstruction(Metrics.class)) {
            boolean mirrorInstalledDuringLoad = withFramework(root, true, framework -> assertAll(
                    () -> assertThat(metrics.constructed()).isEmpty(),
                    () -> assertThat(ConsoleMirror.isInstalled()).as("mirror installed after enable").isFalse(),
                    () -> assertThat(ConsoleMirror.install()).as("later install attempt, as on panel reconnect").isFalse()));
            assertThat(mirrorInstalledDuringLoad).isFalse();
        }
    }

    @Test
    void paperBootInstallsTheConsoleMirrorDuringLoad(@TempDir Path root) throws Exception {
        boolean mirrorInstalledDuringLoad = withFramework(root, false,
                framework -> assertThat(framework.isTestBoot()).isFalse());
        assertThat(mirrorInstalledDuringLoad).isTrue();
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // the assertions run in the callback
    void paperBootRedactsTheServerLogUntilDisable(@TempDir Path root) throws Exception {
        withFramework(root, false, framework -> {
            assertThat(ServerLogRedaction.isInstalled()).as("on by default").isTrue();
            framework.onDisable();
            assertThat(ServerLogRedaction.isInstalled()).as("after disable").isFalse();
        });
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // the assertions run in the callback
    void testBootLeavesTheServerLogAlone(@TempDir Path root) throws Exception {
        withFramework(root, true, framework -> assertThat(ServerLogRedaction.isInstalled()).isFalse());
    }

    @Test
    void staleDisableDoesNotClearTheCurrentFramework(@TempDir Path root) throws Exception {
        var stopped = new AtomicReference<UltiTools>();
        withFramework(Files.createDirectory(root.resolve("old")), true, stopped::set);
        assertThat(UltiTools.getInstance()).isNull();
        withFramework(Files.createDirectory(root.resolve("current")), true, current -> {
            assertThat(current).isNotSameAs(stopped.get());
            stopped.get().onDisable();
            assertThat(UltiTools.getInstance()).isSameAs(current);
        });
        assertThat(UltiTools.getInstance()).isNull();
    }

    @Test
    void paperModeStartsMetricsAndStopsItsThreadOnEveryDisable(@TempDir Path root) throws Exception {
        // Two enable/disable cycles in one JVM: each cycle's bStats thread must be gone after its disable,
        // so repeated enables (tests, reloads) never accumulate scheduler threads.
        for (int cycle = 1; cycle <= 2; cycle++) {
            List<Thread> before = metricsThreads();
            var started = new AtomicReference<Thread>();
            withFramework(Files.createDirectory(root.resolve("cycle-" + cycle)), false, framework -> {
                List<Thread> created = metricsThreads().stream().filter(thread -> !before.contains(thread)).toList();
                assertThat(created).as("bStats must really start before disable").hasSize(1);
                started.set(created.getFirst());
            });
            Thread thread = started.get();
            assertThat(thread.join(Duration.ofSeconds(3)))
                    .as("the bStats-Metrics thread created by enable %d must exit after its disable", cycle).isTrue();
            assertThat(metricsThreads()).as("no bStats-Metrics thread survives disable %d", cycle).doesNotContain(thread);
        }
        assertThat(metricsThreads().stream().filter(Thread::isAlive).count())
                .as("no bStats-Metrics thread from either cycle is still alive").isZero();
    }

    private static List<Thread> metricsThreads() {
        return threads("bStats-Metrics");
    }

    private static List<Thread> threads(String name) {
        return Thread.getAllStackTraces().keySet().stream().filter(thread -> thread.getName().equals(name)).toList();
    }

    /** The scheduled tasks need no panel connection, and leave no thread behind. */
    @Test
    void scheduledTasksRunFromEnableToDisable(@TempDir Path root) throws Exception {
        var running = new AtomicReference<Thread>();
        withFramework(root, false, framework -> {
            assertThat(framework.getScheduledTasks().snapshot().tasks()).isEmpty();
            assertThat(framework.getScheduledTasks().disableAll().join()).as("the task thread answers").isZero();
            assertThat(threads("UltiTools-Schedule")).hasSize(1);
            running.set(threads("UltiTools-Schedule").getFirst());
            framework.onDisable();
            assertThat(framework.getScheduledTasks().disableAll()).as("a late call is refused").isCompletedExceptionally();
        });
        // The executor reports its end a moment before its thread is gone.
        assertThat(running.get().join(Duration.ofSeconds(3))).as("the task thread ends").isTrue();
        assertThat(threads("UltiTools-Schedule")).isEmpty();
    }

    private static boolean withFramework(Path root, boolean testBoot, java.util.function.Consumer<UltiTools> whileEnabled)
            throws Exception {
        return withFramework(root, testBoot, "ultipanel:\n  capabilities:\n    logs: true\n", whileEnabled);
    }

    static boolean withFramework(Path root, boolean testBoot, String config, java.util.function.Consumer<UltiTools> whileEnabled)
            throws Exception {
        var previousLedger = ModuleContentLedgers.current();
        Logger julRoot = Logger.getLogger("");
        // Emulate Paper's forwarder so a stray mirror install cannot be masked by MockBukkit lacking it.
        var forwarder = new ForwardLogHandler();
        MockBukkitHelper.ensureCleanState();
        try (var ignored = ServerRoot.overrideForTestBoot(root.toFile())) {
            var server = assertDoesNotThrow(() -> MockBukkit.mock());
            julRoot.addHandler(forwarder);
            try {
                Path plugins = Files.createDirectory(root.resolve("plugins"));
                setMockPluginParent(server.getPluginManager(), plugins.toFile());
                PluginDescriptionFile description;
                try (var input = Objects.requireNonNull(UltiTools.class.getResourceAsStream("/paper-plugin.yml"))) {
                    description = new PluginDescriptionFile(input);
                }
                Path data = Files.createDirectory(plugins.resolve(description.getName() + "-" + description.getVersion()));
                Files.writeString(data.resolve("config.yml"), config);
                Path metrics = Files.createDirectory(plugins.resolve("bStats"));
                // The scheduler starts immediately, but its first network submission is minutes away.
                Files.writeString(metrics.resolve("config.yml"), "enabled: true\nserverUuid: 00000000-0000-4000-8000-000000000001\n");
                BootstrapResult prepared = prepare(data, testBoot);
                assertThat(prepared.classPathFailure()).isNull();
                assertThat(prepared.isTestBoot()).isEqualTo(testBoot);
                PluginManagerMock pluginManager = server.getPluginManager();
                UltiTools framework = assertDoesNotThrow(() -> UltiTools.class.cast(
                        pluginManager.loadPlugin(UltiTools.class, description, new Object[] {prepared})));
                boolean mirrorInstalledDuringLoad = ConsoleMirror.isInstalled();
                pluginManager.enablePlugin(framework);
                assertThat(framework.isEnabled()).isTrue();
                whileEnabled.accept(framework);
                return mirrorInstalledDuringLoad;
            } finally {
                assertDoesNotThrow(MockBukkit::unmock);
            }
        } finally {
            MockBukkitHelper.safeUnmock();
            ConsoleMirror.uninstall();
            ServerLogRedaction.uninstall();
            julRoot.removeHandler(forwarder);
            forwarder.close();
            ModuleContentLedgers.install(previousLedger);
        }
    }

    private static BootstrapResult prepare(Path data, boolean testBoot) {
        if (testBoot) {
            return UltiToolsBootstrap.prepareWithoutPaperContext(data.toFile(), Logger.getAnonymousLogger());
        }
        BootstrapContext context = mock(BootstrapContext.class);
        when(context.getDataDirectory()).thenReturn(data);
        when(context.getLogger()).thenReturn(mock(ComponentLogger.class));
        UltiToolsBootstrap bootstrapper = new UltiToolsBootstrap();
        bootstrapper.bootstrap(context);
        return bootstrapper.result();
    }

    @SuppressWarnings({"unchecked", "PMD.AvoidAccessibilityAlteration"}) // Keep MockBukkit files test-local.
    private static void setMockPluginParent(PluginManagerMock manager, File plugins) throws ReflectiveOperationException {
        var parent = PluginManagerMock.class.getDeclaredField("parentTemporaryDirectory");
        parent.setAccessible(true);
        ((AtomicReference<File>) parent.get(manager)).set(plugins);
    }
}
