package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.io.File;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import org.bukkit.Server;
import org.junit.jupiter.api.Test;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.testkit.UltiToolsTest;

class MissingPaperApiTest {
    @Test
    void annotatedClassFailsWithADiagnosticWhenPaperIsNotOnTheClasspath() throws Exception {
        assertThat(runWithoutPaper(Scenario.class)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("[ULTI-TEST-INPROC-018] What happened: Paper API is missing")
                .hasMessageContaining("How to fix: Declare io.papermc.paper:paper-api")
                .hasMessageContaining("Where to read: META-INF/ultitools-docs/errors/ULTI-TEST-INPROC-018.md")
                .hasCauseInstanceOf(ClassNotFoundException.class);
    }

    @Test
    void serverMockParameterRequiresPaperDuringDiscovery() throws Exception {
        assertThat(runWithoutPaper(ParameterScenario.class))
                .hasMessageContaining("test discovery")
                .hasMessageContaining("NoClassDefFoundError: org/bukkit/Server")
                .hasMessageNotContaining("ULTI-TEST-INPROC-018");
    }

    private static Throwable runWithoutPaper(Class<?> scenario) throws Exception {
        Path paperJar = Path.of(Server.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var urls = new ArrayList<URL>();
        for (String entry : System.getProperty("java.class.path").split(Pattern.quote(File.pathSeparator))) {
            Path path = Path.of(entry).toAbsolutePath().normalize();
            if (!path.equals(paperJar)) {
                urls.add(path.toUri().toURL());
            }
        }
        // The platform parent cannot supply Paper from the test runner's class path.
        try (var loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            assertThatExceptionOfType(ClassNotFoundException.class).isThrownBy(() -> loader.loadClass("org.bukkit.Server"));
            var thread = Thread.currentThread();
            var previous = thread.getContextClassLoader();
            thread.setContextClassLoader(loader);
            try {
                Class<?> probe = loader.loadClass(Probe.class.getName());
                return (Throwable) probe.getMethod("run", String.class).invoke(null, scenario.getName());
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    public static final class Probe {
        private Probe() { }

        public static Throwable run(String scenario) {
            var listener = new SummaryGeneratingListener();
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(scenario)).build(), listener);
            var summary = listener.getSummary();
            assertThat(summary.getTestsStartedCount()).isZero();
            assertThat(summary.getFailures()).hasSize(1);
            return summary.getFailures().getFirst().getException();
        }
    }

    @UltiToolsTest(MinimalModule.class)
    static class Scenario {
        @Test
        void mustNotReachTestBody() {
            fail("Paper is absent; startup should have failed before the test body");
        }
    }

    @UltiToolsTest(MinimalModule.class)
    static class ParameterScenario {
        @Test
        void needsPaper(ServerMock server) {
            fail("Discovery should fail before the test starts");
        }
    }

    static final class MinimalModule extends UltiToolsPlugin {
        @Override
        public boolean registerSelf() {
            return true;
        }
    }
}
