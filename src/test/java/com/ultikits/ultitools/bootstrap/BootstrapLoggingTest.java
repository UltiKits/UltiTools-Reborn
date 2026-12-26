package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.StreamHandler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.ModuleClassLoader;
import com.ultikits.ultitools.manager.EarlyLogCapture;
import com.ultikits.ultitools.utils.ModuleFileTransactions;
import com.ultikits.ultitools.utils.PluginYmlReader;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import net.kyori.adventure.text.logger.slf4j.ComponentLogger;

@ExtendWith(FrameworkLoggersExtension.class)
class BootstrapLoggingTest {
    @TempDir Path server;

    @Test
    void bundledExceptionWithoutAMessageReachesPaper() {
        ComponentLogger paper = mock(ComponentLogger.class);
        var failure = new IllegalStateException("operation failed");
        var record = new LogRecord(Level.SEVERE, null);
        record.setResourceBundle(new java.util.ListResourceBundle() {
            @Override
            protected Object[][] getContents() {
                return new Object[0][0];
            }
        });
        record.setThrown(failure);
        BootstrapLogger.paper(paper).log(record);
        verify(paper).error("", failure);
    }

    @Test
    void summaryFailureAndModuleJulMessagesReachPapersBootstrapLogger() throws Exception {
        Path data = Files.createDirectories(server.resolve("plugins/UltiTools"));
        Path modules = ModuleFileTransactions.modulesFolder(data.toFile()).toPath();
        BootstrapFixtures.jar(modules.resolve("bad.jar"), BootstrapFixtures.descriptor("Bad", "fixture.Bad"),
                Collections.singletonMap("fixture.Bad", BootstrapFixtures.hook("fixture.Bad", "java/lang/NoClassDefFoundError")));
        BootstrapFixtures.jar(modules.resolve("good.jar"), BootstrapFixtures.descriptor("Good", "fixture.Good"),
                Collections.singletonMap("fixture.Good", BootstrapFixtures.hook("fixture.Good", null)));
        ComponentLogger paper = mock(ComponentLogger.class);
        BootstrapContext context = context(data, paper);
        UltiToolsBootstrap bootstrap = new UltiToolsBootstrap();
        bootstrap.bootstrap(context);
        try (ModuleClassLoader loader = bootstrap.result().classLoader()) {
            assertThat(bootstrap.result().bootstrapFailures()).hasSize(1);
            verify(paper).info(eq("[UltiTools] Bootstrap: processed pending module changes; 2 module JAR(s) on the module class path; "
                    + "2 module bootstrap(s) ran, 1 failed."), isNull(Throwable.class));
            verify(paper).error(startsWith("[ULTI-6013] What happened: Module 'bad.jar' failed in its bootstrap phase"),
                    any(NoClassDefFoundError.class));
            ModuleBootstrapContext module = (ModuleBootstrapContext) loader.loadClass("fixture.Good").getField("context").get(null);
            IllegalArgumentException failure = new IllegalArgumentException("module log cause");
            module.logger().log(Level.WARNING, "module {0}", "warning");
            module.logger().log(Level.SEVERE, "module error", failure);
            module.logger().fine("module debug");
            verify(paper).warn(eq("[UltiTools/Good] module warning"), isNull(Throwable.class));
            verify(paper).error("[UltiTools/Good] module error", failure);
            verify(paper).debug(eq("[UltiTools/Good] module debug"), isNull(Throwable.class));
        }
    }

    @Test
    void overallPreparationFailureUsesTheSamePaperLoggerAndIsRetained() throws Exception {
        ComponentLogger paper = mock(ComponentLogger.class);
        UltiToolsBootstrap bootstrap = new UltiToolsBootstrap();
        bootstrap.bootstrap(context(Path.of("/UltiTools"), paper));
        try (ModuleClassLoader loader = bootstrap.result().classLoader()) {
            assertThat(loader.getURLs()).isEmpty();
            assertThat(bootstrap.result().classPathFailure()).hasCauseInstanceOf(IllegalStateException.class);
            verify(paper).error(eq("[UltiTools] Failed to prepare module bootstrap; the framework will be disabled during enable."),
                    any(IllegalStateException.class));
        }
    }

    /** Until the server starts, java.util.logging reaches the console only, not logs/latest.log (#2043). */
    @Test
    void frameworkWarningsReachPaperOnceUntilThePluginIsCreated() throws Exception {
        Path data = Files.createDirectories(server.resolve("plugins/UltiTools"));
        Path modules = ModuleFileTransactions.modulesFolder(data.toFile()).toPath();
        for (String name : List.of("first.jar", "second.jar")) {
            BootstrapFixtures.jar(modules.resolve(name), "name: [", Map.of());
        }
        Files.writeString(modules.resolve("no-archive.jar"), "text");
        ComponentLogger paper = mock(ComponentLogger.class);
        BootstrapContext context = context(data, paper);
        Logger root = Logger.getLogger("");
        // The two names the framework's static loggers use: its package, and ModuleClassPath's own.
        List<Logger> framework = List.of(Logger.getLogger("com.ultikits.ultitools"), Logger.getLogger("UltiTools"));
        List<List<Handler>> before = framework.stream().map(logger -> List.of(logger.getHandlers())).toList();
        var onRoot = new ArrayList<String>();
        var recorder = recorder(onRoot);
        root.addHandler(recorder);
        try {
            var bootstrap = new UltiToolsBootstrap();
            bootstrap.bootstrap(context);
            for (String name : List.of("first.jar", "second.jar")) {
                verify(paper).warn(contains("Malformed plugin.yml in module JAR '" + name + "': "), isNull(Throwable.class));
            }
            verify(paper).warn(contains("Failed to validate jar file - no-archive.jar"), isNull(Throwable.class));
            verify(paper).warn(contains("Module JAR 'no-archive.jar' failed validation"), isNull(Throwable.class));
            assertThat(onRoot).isEmpty();

            // Paper runs the tag, enchantment and data pack handlers after bootstrap() has returned.
            var failure = new IllegalStateException("cause");
            Logger reader = Logger.getLogger(PluginYmlReader.class.getName());
            reader.log(Level.SEVERE, "late {0}", "line");
            reader.log(Level.WARNING, "late failure", failure);
            verify(paper).error(eq("late line"), isNull(Throwable.class));
            verify(paper).warn("late failure", failure);
            Logger other = Logger.getLogger("fixture.other.Module");
            other.warning("another plugin");
            assertThat(onRoot).containsExactly("another plugin");
            verify(paper, never()).warn(eq("another plugin"), isNull(Throwable.class));

            ComponentLogger second = mock(ComponentLogger.class);
            var repeated = new UltiToolsBootstrap();
            repeated.bootstrap(context(data, second));
            assertThat(framework).allSatisfy(logger -> assertThat(logger.getHandlers()).hasSize(1));
            reader.warning("after the second bootstrap");
            verify(second).warn(eq("after the second bootstrap"), isNull(Throwable.class));
            verify(paper, never()).warn(eq("after the second bootstrap"), isNull(Throwable.class));

            onRoot.clear();
            // Outside Paper the plugin constructor refuses to run; the loggers are restored before it.
            assertThatThrownBy(() -> repeated.createPlugin(null)).isNotNull();
            assertThat(framework.stream().map(logger -> List.of(logger.getHandlers())).toList()).isEqualTo(before);
            assertThat(framework).allMatch(Logger::getUseParentHandlers);
            var captured = new ArrayList<String>();
            EarlyLogCapture.start(List.of());
            reader.warning("while enabling");
            framework.get(1).warning("from the class path");
            EarlyLogCapture.drainInto(recorder(captured), () -> { });
            assertThat(captured).containsExactly("while enabling", "from the class path");
            assertThat(onRoot).containsExactly("while enabling", "from the class path");
            verify(second, never()).warn(eq("while enabling"), isNull(Throwable.class));
            bootstrap.result().classLoader().close();
            repeated.result().classLoader().close();
        } finally {
            EarlyLogCapture.release();
            root.removeHandler(recorder);
        }
    }

    private static Handler recorder(List<String> lines) {
        return new StreamHandler() {
            @Override
            public synchronized void publish(LogRecord line) {
                lines.add(line.getMessage());
            }
        };
    }

    private static BootstrapContext context(Path data, ComponentLogger logger) {
        BootstrapContext context = mock(BootstrapContext.class);
        when(context.getDataDirectory()).thenReturn(data);
        when(context.getLogger()).thenReturn(logger);
        return context;
    }
}
