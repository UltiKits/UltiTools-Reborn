package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;
import static org.mockito.Mockito.mockConstruction;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestInstance;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.exception.UnimplementedOperationException;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.manager.UpdateManager;
import com.ultikits.ultitools.testkit.UltiToolsTest;

import fixture.inprocess.FixtureBootstrap;
import fixture.inprocess.FixtureModule;
import fixture.inprocess.GreetingService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

class InProcessExtensionTest {
    private static final String FAIL_ON_SKIP = "ultitools.test.failOnSkip";

    @Test
    void twoClassesBootAndRunPlayerCommandsInOneJvm() {
        FixtureBootstrap.starts = FixtureBootstrap.stops = 0;
        var first = run(PlayerScenario.class, false);
        var second = run(PerClassScenario.class, false);
        requireNoFailures(first);
        requireNoFailures(second);
        assertThat(first.succeeded()).isEqualTo(2);
        assertThat(second.succeeded()).as(second.toString()).isEqualTo(1);
        assertThat(FixtureBootstrap.starts).isEqualTo(2);
        assertThat(FixtureBootstrap.stops).isEqualTo(2);
    }

    @Test
    void reportsModuleBeanResolutionFailureAsInjectionDiagnostic() {
        var outcome = run(AmbiguousBeanScenario.class, false);
        assertThat(outcome.failed()).isEqualTo(1);
        assertThat(outcome.failures()).singleElement().satisfies(failure -> assertThat(failure)
                .hasMessageContaining("ULTI-TEST-INPROC-006")
                .hasMessageContaining("AmbiguousBeanScenario.ambiguous")
                .hasMessageContaining("InProcessFixture")
                .hasCauseInstanceOf(ContainerException.class));
    }

    @Test
    void bootstrapContentAbortsTheClassBeforeAnyTestRuns() {
        FixtureBootstrap.declareContent = true;
        try {
            var result = run(PlayerScenario.class, true);
            assertThat(result.succeeded()).isZero();
            assertThat(result.classResult().getStatus()).isEqualTo(TestExecutionResult.Status.ABORTED);
            assertThat(result.classResult().getThrowable().orElseThrow()).hasMessageContaining("ULTI-TEST-INPROC-004")
                    .hasMessageContaining("InProcessFixture").hasMessageContaining("real Paper");
        } finally {
            FixtureBootstrap.declareContent = false;
        }
        assertThat(run(PerClassScenario.class, false).succeeded()).isEqualTo(1);
    }

    @Test
    void allUnsupportedOperationsPrintOneNotice() {
        var result = run(UnsupportedScenario.class, false);
        assertThat(result.aborted()).as(result.toString()).isEqualTo(3);
        assertThat(result.stderr()).contains("all 3 test(s) aborted");
        assertThat(result.stderr().lines().filter(line -> line.contains("*** [ULTI-TEST-INPROC-007]"))).hasSize(1);
        var mixed = run(MixedOutcomeScenario.class, false);
        assertThat(mixed.aborted()).isEqualTo(1);
        assertThat(mixed.succeeded()).isEqualTo(1);
        assertThat(mixed.stderr()).doesNotContain("ULTI-TEST-INPROC-007");
    }

    @Test
    void strictModeFailsUnsupportedTestBodiesAndLifecycleMethods() {
        var result = run(UnsupportedScenario.class, true);
        assertThat(result.aborted()).isZero();
        assertThat(result.failed()).isEqualTo(3);
        assertThat(result.stderr()).doesNotContain("all 3 test(s) aborted");
        assertThat(result.failures()).hasSize(3).allSatisfy(failure ->
                assertThat(failure).isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-INPROC-007")
                        .hasCauseInstanceOf(UnimplementedOperationException.class));
    }

    @Test
    void tickingPastStartupDoesNotAttemptAnUpdateLookup() {
        var result = run(OfflineStartupScenario.class, false);
        requireNoFailures(result);
        assertThat(result.succeeded()).isEqualTo(1);
    }

    @Test
    void commandBodyUnsupportedOperationsAreCountedAndFailInStrictMode() {
        Logger logger = Logger.getLogger(BaseCommandExecutor.class.getName());
        var originalHandlers = logger.getHandlers();
        var normal = run(UnsupportedCommandScenario.class, false);
        requireNoFailures(normal);
        assertThat(normal.succeeded()).isEqualTo(2);
        assertThat(normal.stderr()).contains("1 unsupported MockBukkit operation(s) logged by command bodies");
        assertThat(logger.getHandlers()).containsExactly(originalHandlers);

        var strict = run(UnsupportedCommandScenario.class, true);
        assertThat(strict.succeeded()).isEqualTo(1);
        assertThat(strict.failed()).isEqualTo(1);
        assertThat(strict.aborted()).isZero();
        assertThat(strict.failures()).singleElement().satisfies(failure ->
                assertThat(failure).isInstanceOf(AssertionError.class).hasMessageContaining("ULTI-TEST-INPROC-007")
                        .hasCauseInstanceOf(UnimplementedOperationException.class));
        assertThat(logger.getHandlers()).containsExactly(originalHandlers);
    }

    @Test
    void noModuleIsAConfigurationError() {
        var result = run(EmptyScenario.class, false);
        assertThat(result.classResult().getStatus()).isEqualTo(TestExecutionResult.Status.FAILED);
        assertThat(result.classResult().getThrowable().orElseThrow()).hasMessageContaining("ULTI-TEST-INPROC-001")
                .hasMessageContaining("needs at least one module or external plugin class");
    }

    private static void requireNoFailures(Outcome outcome) {
        if (!outcome.failures().isEmpty()) {
            throw new AssertionError("Fixture execution failed", outcome.failures().getFirst());
        }
    }

    private record Outcome(long succeeded, long aborted, long failed, String stderr,
                           TestExecutionResult classResult, java.util.List<Throwable> failures) {}

    private static Outcome run(Class<?> testClass, boolean strict) {
        var summary = new SummaryGeneratingListener();
        var classResult = new java.util.concurrent.atomic.AtomicReference<TestExecutionResult>();
        var probe = new TestExecutionListener() {
            @Override
            public void executionFinished(TestIdentifier identifier, TestExecutionResult result) {
                if (identifier.isContainer() && identifier.getParentId().isPresent()) {
                    classResult.set(result);
                }
            }
        };
        var stderr = new ByteArrayOutputStream();
        var oldStderr = System.err;
        var oldStrict = System.getProperty(FAIL_ON_SKIP);
        try (var capture = new PrintStream(stderr, true, StandardCharsets.UTF_8)) {
            System.setErr(capture);
            System.setProperty(FAIL_ON_SKIP, Boolean.toString(strict));
            LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectClass(testClass)).build(), summary, probe);
        } finally {
            System.setErr(oldStderr);
            if (oldStrict == null) {
                System.clearProperty(FAIL_ON_SKIP);
            } else {
                System.setProperty(FAIL_ON_SKIP, oldStrict);
            }
        }
        assertThat(MockBukkit.isMocked()).isFalse();
        assertThat(Logger.getLogger("").getHandlers()).noneMatch(LogCapture.class::isInstance);
        assertThat(Bukkit.getServer()).isNull();
        assertThat(UltiTools.getInstance()).isNull();
        var observed = summary.getSummary();
        return new Outcome(observed.getTestsSucceededCount(), observed.getTestsAbortedCount(), observed.getTestsFailedCount(),
                stderr.toString(StandardCharsets.UTF_8), classResult.get(),
                observed.getFailures().stream().map(org.junit.platform.launcher.listeners.TestExecutionSummary.Failure::getException).toList());
    }

    @UltiToolsTest(FixtureModule.class)
    static class AmbiguousBeanScenario {
        @Autowired(required = false) private AmbiguousBean ambiguous;

        @BeforeAll
        static void registerCandidates() {
            var container = UltiTools.getInstance().getPluginManager().getPluginList().getFirst().getContext();
            container.registerSingleton("firstCandidate", new FirstCandidate());
            container.registerSingleton("secondCandidate", new SecondCandidate());
        }

        @Test
        void injectionMustFailBeforeTheTest() {
            assertThat(ambiguous).as("an ambiguous, optional field must not be silently skipped").isNotNull();
        }

        interface AmbiguousBean { }
        static final class FirstCandidate implements AmbiguousBean { }
        static final class SecondCandidate implements AmbiguousBean { }
    }

    @UltiToolsTest(FixtureModule.class)
    static class PlayerScenario {
        @Autowired private GreetingService greetings;
        @Autowired private FixtureModule module;

        @Test
        void playerDispatchUsesRealRegistrationAndText(ServerMock server) {
            assertThat(UltiTools.getInstance().isEnabled()).isTrue();
            assertThat(greetings).isSameAs(module.getContext().getBean(GreetingService.class));
            var player = server.addPlayer("Alex");
            while (player.nextComponentMessage() != null) {
                // Drop join messages so the command response is the only message under test.
            }
            assertThat(player.performCommand("kitfixture greet")).isTrue();
            Component message = player.nextComponentMessage();
            assertThat(message).isNotNull();
            assertThat(PlainTextComponentSerializer.plainText().serialize(message)).isEqualTo("Hello, Alex!");
        }

        @Test
        void secondMethodUsesTheSameBoot(ServerMock server) {
            assertThat(server).isSameAs(Bukkit.getServer());
            assertThat(greetings).isNotNull();
        }
    }

    @UltiToolsTest(FixtureModule.class)
    @TestInstance(TestInstance.Lifecycle.PER_CLASS)
    static class PerClassScenario {
        @Autowired private GreetingService greetings;
        private ServerMock first;

        @BeforeAll
        void fieldsAreAvailableBeforeUserSetup(ServerMock server) {
            assertThat(greetings).isNotNull();
            first = server;
        }

        @Test
        void bootProvidesOneServer(ServerMock server) {
            assertThat(server).isSameAs(first);
        }
    }

    @UltiToolsTest(FixtureModule.class)
    static class UnsupportedScenario {
        @BeforeEach
        void unsupportedSetup(org.junit.jupiter.api.TestInfo test) {
            if (test.getTestMethod().orElseThrow().getName().equals("neverReached")) {
                throw new UnimplementedOperationException("fixture setup");
            }
        }

        @Test void neverReached() { fail("Should not reach test body"); }
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Deliberately aborts; the outer test asserts the outcome.
        @Test void unsupportedBody() { throw new UnimplementedOperationException("fixture body"); }

        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The dynamic body deliberately aborts.
        @TestFactory
        DynamicTest unsupportedDynamicBody() {
            return DynamicTest.dynamicTest("unsupported dynamic body", () -> {
                throw new UnimplementedOperationException("fixture dynamic body");
            });
        }

    }

    @UltiToolsTest(FixtureModule.class)
    static class MixedOutcomeScenario {
        @Test void supported(ServerMock server) { assertThat(server).isNotNull(); }
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Deliberately aborts; the outer test asserts the outcome.
        @Test void unsupported() { throw new UnimplementedOperationException("fixture body"); }
    }

    @UltiToolsTest(FixtureModule.class)
    static class OfflineStartupScenario {
        @Test
        void ticksStartupWithoutAnUpdateLookup(ServerMock server) {
            // The startup tick constructs the manager synchronously. Trap it before it can
            // schedule a real lookup, even when this regression test runs against an older API.
            try (var updates = mockConstruction(UpdateManager.class)) {
                server.getScheduler().performTicks(40);
                assertThat(updates.constructed()).as("startup update lookup managers").isEmpty();
            }
        }
    }

    @UltiToolsTest(FixtureModule.class)
    static class UnsupportedCommandScenario {
        @Test
        void dispatchesUnsupportedCommand(ServerMock server) {
            assertThat(server.addPlayer("Alex").performCommand("kitfixture unsupported")).isTrue();
        }

        @Test
        void supportedTestIsNotAffected(ServerMock server) {
            assertThat(server).isSameAs(Bukkit.getServer());
        }
    }

    @UltiToolsTest
    static class EmptyScenario {
        @Test void neverReached() { fail("Should not reach test body"); }
    }
}
