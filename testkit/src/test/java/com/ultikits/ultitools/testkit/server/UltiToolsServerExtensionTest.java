package com.ultikits.ultitools.testkit.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.beans.BeanOverrides;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;
import com.ultikits.ultitools.testkit.config.ConfigOverride;
import fixture.inprocess.FixtureModule;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@Isolated
@Timeout(30)
class UltiToolsServerExtensionTest {
    @TempDir
    Path project;

    @Test void rejectsBeanCallbackBeforePreparingARealServer() {
        assertInProcessOptionRejected(StrayCallback.class, "@ConfigureTestBeans");
    }

    @Test void rejectsConfigOverridesBeforePreparingARealServer() {
        assertInProcessOptionRejected(StrayConfig.class, "config");
    }

    private static void assertInProcessOptionRejected(Class<?> type, String option) {
        var context = mock(ExtensionContext.class);
        doReturn(type).when(context).getRequiredTestClass();
        var extension = new UltiToolsServerExtension(() -> fail("Server preparation started"),
                () -> "disabled", (base, run, test, timeout, probeTimeout, cacheDirectory) -> fail("Server started"));
        assertThatThrownBy(() -> extension.beforeAll(context)).isInstanceOf(ServerDiagnostic.Failure.class)
                .hasMessageContaining("ULTI-TEST-SERVER-002").hasMessageContaining(option);
    }

    @UltiToolsServerTest
    static class StrayCallback {
        @ConfigureTestBeans static void configure(BeanOverrides beans) { fail("Unexpected callback"); }
    }

    @UltiToolsServerTest
    @UltiToolsTest(value = FixtureModule.class, config = @ConfigOverride(module = FixtureModule.class,
            file = "config/test-options.yml", key = "attempts", value = "2"))
    static class StrayConfig { }

    @Test
    void noExplicitConsentAbortsTheWholeClassBeforeTheStarterOrUserLifecycle() {
        var starts = new AtomicInteger();
        WithoutConsent.extension = new UltiToolsServerExtension(() -> project,
                () -> UltiToolsServerExtension.skipReason(null, "false", null), (base, run, test, timeout, probeTimeout, cacheDirectory) -> {
                    starts.incrementAndGet();
                    throw new AssertionError("No server work is allowed without opt-in");
                });
        var summary = execute(WithoutConsent.class);
        assertThat(summary.getContainersAbortedCount()).isEqualTo(1);
        assertThat(summary.getTestsStartedCount()).isZero();
        assertThat(summary.getFailures()).isEmpty();
        assertThat(starts.get()).isZero();
        assertThat(project.resolve("target/ultitools-server")).doesNotExist();
        assertThat(UltiToolsServerExtension.skipReason(null, "false", null)).contains("ultitools.test.acceptMojangEula=true",
                "ULTITOOLS_ACCEPT_MOJANG_EULA=true", "https://aka.ms/MinecraftEULA");
    }

    @Test
    void missingConsentFailsTheClassWhenServerTestsAreRequired() {
        String property = "ultitools.test.requireServerTests";
        String previous = System.setProperty(property, "true");
        try {
            WithoutConsent.extension = new UltiToolsServerExtension(() -> project,
                    () -> UltiToolsServerExtension.skipReason(null, "false", null),
                    (base, run, test, timeout, probeTimeout, cacheDirectory) -> fail("Paper must not start without EULA consent"));
            var summary = execute(WithoutConsent.class);
            assertThat(summary.getContainersAbortedCount()).isZero();
            assertThat(summary.getTestsStartedCount()).isZero();
            assertThat(summary.getFailures()).singleElement().satisfies(failure ->
                    assertThat(failure.getException()).hasMessageContainingAll("ULTI-TEST-SERVER-001",
                            property + "=true", "ultitools.test.acceptMojangEula=true"));
            assertThat(project.resolve("target/ultitools-server")).doesNotExist();
        } finally {
            restore(property, previous);
        }
    }

    @Test
    void invalidProbeTimeoutFailsBeforePreparingPaper() {
        String property = "ultitools.test.probeTimeoutSeconds";
        String previous = System.getProperty(property);
        try {
            WithoutConsent.extension = new UltiToolsServerExtension(() -> project, () -> null,
                    (base, run, test, timeout, probeTimeout, cacheDirectory) -> fail("Paper preparation started"));
            for (String value : List.of("0", "-1", "not-a-number")) {
                System.setProperty(property, value);
                var summary = execute(WithoutConsent.class);
                assertThat(summary.getFailures()).as("probe timeout %s", value).singleElement().satisfies(failure ->
                        assertThat(failure.getException()).isInstanceOf(ServerDiagnostic.Failure.class)
                                .hasMessageContainingAll("ULTI-TEST-SERVER-002", property, "positive integer"));
                assertThat(project.resolve("target/ultitools-server")).doesNotExist();
            }
        } finally {
            restore(property, previous);
        }
    }

    @Test
    void invalidPaperCachePathFailsBeforePreparingPaper() {
        String property = "ultitools.test.paperCacheDirectory";
        String previous = System.setProperty(property, "invalid\0path");
        try {
            WithoutConsent.extension = new UltiToolsServerExtension(() -> project, () -> null,
                    (base, run, test, timeout, probeTimeout, cacheDirectory) -> fail("Paper preparation started"));
            var summary = execute(WithoutConsent.class);
            assertThat(summary.getFailures()).singleElement().satisfies(failure ->
                    assertThat(failure.getException()).isInstanceOf(ServerDiagnostic.Failure.class)
                            .hasMessageContainingAll("ULTI-TEST-SERVER-002", property, "valid directory path")
                            .hasCauseInstanceOf(java.nio.file.InvalidPathException.class));
            assertThat(project.resolve("target/ultitools-server")).doesNotExist();
        } finally {
            restore(property, previous);
        }
    }

    @Test
    void anUnusableServerOrJavaFailsBeforeAnythingIsPrepared() {
        assertRefusedBeforePreparation("ultitools.test.paperServer");
        assertRefusedBeforePreparation("ultitools.test.paperJava");
    }

    private void assertRefusedBeforePreparation(String property) {
        String previous = System.setProperty(property, "missing");
        try {
            WithoutConsent.extension = new UltiToolsServerExtension(() -> project, () -> null,
                    (base, run, test, timeout, probeTimeout, cacheDirectory) -> fail("Paper preparation started"));
            var summary = execute(WithoutConsent.class);
            assertThat(summary.getFailures()).singleElement().satisfies(failure ->
                    assertThat(failure.getException()).hasMessageContainingAll("ULTI-TEST-SERVER-002", property, "missing"));
            assertThat(project.resolve("target/ultitools-server")).doesNotExist();
        } finally {
            restore(property, previous);
        }
    }

    @Test
    void unrelatedValuesNeverCountAsConsentAndEitherExplicitSwitchWorks() {
        assertThat(UltiToolsServerExtension.skipReason(null, "yes", "1")).isNotNull();
        assertThat(UltiToolsServerExtension.skipReason(null, "true", null)).isNull();
        assertThat(UltiToolsServerExtension.skipReason(null, "false", "true")).isNull();
        assertThat(UltiToolsServerExtension.skipReason("true", "true", "true")).contains("ultitools.test.skipServerTests");
    }

    @Test
    void publicAnnotationRegistersTheExtensionAndHonorsExplicitSkip() {
        String beforeSkip = System.setProperty("ultitools.test.skipServerTests", "true");
        String beforeRequire = System.setProperty("ultitools.test.requireServerTests", "true");
        String beforeBase = System.setProperty("basedir", project.toString());
        try {
            var summary = execute(AnnotatedFixture.class);
            assertThat(summary.getContainersAbortedCount()).isEqualTo(1);
            assertThat(summary.getTestsStartedCount()).isZero();
            assertThat(project.resolve("target/ultitools-server")).doesNotExist();
        } finally {
            restore("ultitools.test.skipServerTests", beforeSkip);
            restore("ultitools.test.requireServerTests", beforeRequire);
            restore("basedir", beforeBase);
        }
    }

    @Test
    void defaultStarterUsesTheAnnotatedExternalProjectKind() throws IOException {
        Path plugin = ServerFixtures.jar(project.resolve("missing-dependency.jar"),
                Map.of("paper-plugin.yml", "name: MissingDependency\n"));
        String beforeSkip = System.setProperty("ultitools.test.skipServerTests", "false");
        String beforeEula = System.setProperty("ultitools.test.acceptMojangEula", "true");
        String beforeBase = System.setProperty("basedir", project.toString());
        String beforeJar = System.setProperty(ServerArtifacts.MODULE_JAR_PROPERTY, plugin.toString());
        try {
            var summary = execute(ExternalProject.class);
            assertThat(summary.getTestsStartedCount()).isZero();
            assertThat(summary.getFailures()).singleElement().satisfies(failure ->
                    assertThat(failure.getException()).hasMessageContainingAll(
                            "ULTI-TEST-SERVER-018", "needs dependencies.server.UltiTools"));
        } finally {
            restore(ServerArtifacts.MODULE_JAR_PROPERTY, beforeJar);
            restore("basedir", beforeBase);
            restore("ultitools.test.acceptMojangEula", beforeEula);
            restore("ultitools.test.skipServerTests", beforeSkip);
        }
    }

    @UltiToolsServerTest(projectKind = UltiToolsServerTest.ProjectKind.EXTERNAL_PLUGIN)
    static class ExternalProject {
        @Test void mustNotRun() { fail("An invalid external plugin must fail before Paper startup"); }
    }

    @Test
    void oneProcessIsInjectedIntoMethodsAndStoppedAfterPassFailAndSkip() throws Exception {
        Path paper = ServerFixtures.paperJar(project.resolve("fake-paper.jar"));
        var artifacts = ServerFixtures.artifacts(project);
        var starts = new AtomicInteger();
        ExerciseTests.extension = new UltiToolsServerExtension(() -> project,
                () -> UltiToolsServerExtension.skipReason(null, null, "true"), (base, run, type, timeout, probeTimeout, cacheDirectory) -> {
                    starts.incrementAndGet();
                    return RealServer.start(run, artifacts, paper, timeout, List.of(), probeTimeout, ServerSeed.NONE);
                });
        var summary = execute(ExerciseTests.class);
        assertThat(starts.get()).isEqualTo(1);
        assertThat(summary.getTestsSucceededCount()).isEqualTo(3);
        assertThat(summary.getTestsFailedCount()).isEqualTo(2);
        assertThat(summary.getTestsAbortedCount()).isEqualTo(1);
        assertThat(summary.getTestsSkippedCount()).isEqualTo(1);
        assertThat(summary.getContainersFailedCount()).isZero();
        Path run = onlyRun(ExerciseTests.class);
        assertThat(run.resolve("stop-received.txt")).hasContent("stop");
        ServerFixtures.assertStopped(ExerciseTests.server.pid());
        var events = results(run);
        assertThat(events.stream().filter(event -> "test".equals(event.get("type").getAsString()))
                .map(event -> event.get("status").getAsString()).toList())
                .containsExactlyInAnyOrder("passed", "passed", "passed", "failed", "failed", "skipped", "skipped");
        assertThat(events.stream().map(event -> event.get("id").getAsString()).toList()).doesNotHaveDuplicates();
        assertThat(events.getLast().get("status").getAsString()).isEqualTo("stopped");
        assertThat(events.getLast().get("startupMillis").getAsLong()).isPositive();
        assertThat(events.getLast().get("shutdownMillis").getAsLong()).isNotNegative();
    }

    @Test
    void aClassWhoseTestKilledTheServerEndsQuietly() throws Exception {
        Path paper = ServerFixtures.paperJar(project.resolve("fake-paper.jar"));
        var artifacts = ServerFixtures.artifacts(project);
        LeavesItKilled.extension = new UltiToolsServerExtension(() -> project, () -> null,
                (base, run, type, timeout, probeTimeout, cacheDirectory) ->
                        RealServer.start(run, artifacts, paper, timeout, List.of(), probeTimeout, ServerSeed.NONE));
        var summary = execute(LeavesItKilled.class);
        assertThat(summary.getFailures()).isEmpty();
        assertThat(summary.getTestsSucceededCount()).isEqualTo(1);
        Path run = onlyRun(LeavesItKilled.class);
        assertThat(run.resolve("stop-received.txt")).doesNotExist();
        var stopped = results(run).getLast();
        assertThat(stopped.get("status").getAsString()).isEqualTo("stopped");
    }

    private TestExecutionSummary execute(Class<?> fixture) {
        var listener = new SummaryGeneratingListener();
        try (var session = LauncherFactory.openSession()) {
            session.getLauncher().execute(LauncherDiscoveryRequestBuilder.request().selectors(DiscoverySelectors.selectClass(fixture)).build(), listener);
        }
        return listener.getSummary();
    }

    private Path onlyRun(Class<?> fixture) throws IOException {
        try (var runs = Files.list(project.resolve("target/ultitools-server").resolve(fixture.getName()))) {
            var paths = runs.toList();
            assertThat(paths).hasSize(1);
            return paths.getFirst();
        }
    }

    private static List<JsonObject> results(Path run) throws IOException {
        return Files.readAllLines(run.resolve("results.jsonl")).stream().map(JsonParser::parseString)
                .map(element -> element.getAsJsonObject()).toList();
    }

    private static void restore(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }

    static class WithoutConsent {
        @RegisterExtension
        static UltiToolsServerExtension extension;

        @BeforeAll
        static void cannotRun() {
            fail("User lifecycle must not run when EULA is not accepted");
        }

        @Test
        void cannotStart() {
            fail("Test must not run when EULA is not accepted");
        }
    }

    static class LeavesItKilled {
        @RegisterExtension
        static UltiToolsServerExtension extension;

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The server handle asserts.
        void kills(RealServer server) {
            server.kill();
            server.assertNoErrors();
        }
    }

    @UltiToolsServerTest
    static class AnnotatedFixture {
        @Test
        void mustBeSkipped() {
            fail("Test must not run with an explicit opt-out");
        }
    }

    static class ExerciseTests {
        @RegisterExtension
        static UltiToolsServerExtension extension;

        private static RealServer server;

        @BeforeAll
        static void remember(RealServer running) {
            server = running;
        }

        @Test
        void passes(RealServer running) {
            assertThat(running).isSameAs(server);
        }

        @Test
        void fails() {
            fail("Deliberate fixture failure\nwith a \"quote\"");
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The outer test asserts this deliberate abort.
        void aborts() {
            assumeTrue(false, "Deliberate fixture assumption");
        }

        @Test
        @Disabled("Deliberately disabled fixture method")
        void disabled() {
            fail("Disabled method ran");
        }

        @TestFactory
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run inside the returned dynamic tests.
        List<DynamicTest> dynamicTests(RealServer running) {
            return List.of(DynamicTest.dynamicTest("dynamic pass", () -> assertThat(running).isSameAs(server)),
                    DynamicTest.dynamicTest("dynamic fail", () -> fail("Deliberate dynamic fixture failure")));
        }

        @Nested
        class NestedFixture {
            @Test
            void sameServer(RealServer running) {
                assertThat(running).isSameAs(server);
            }
        }
    }
}
