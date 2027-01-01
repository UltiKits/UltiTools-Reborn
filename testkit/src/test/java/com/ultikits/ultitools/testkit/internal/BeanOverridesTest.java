package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.internal.InProcessScenarios.assertClassFailure;
import static com.ultikits.ultitools.testkit.internal.InProcessScenarios.assertScenarioSucceeds;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.util.List;

import org.junit.jupiter.api.Nested;

import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.beans.BeanOverrides;
import com.ultikits.ultitools.testkit.beans.ConfigureTestBeans;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.GreetingService;
import fixture.inprocess.LabelSettings;

class BeanOverridesTest {
    @Test void nestedClassCannotDeclareReplacementsForTheSharedServer() {
        assertClassFailure(NestedOwner.class, "ULTI-TEST-INPROC-001", "@ConfigureTestBeans", "@Nested");
    }

    @UltiToolsTest(FixtureModule.class)
    static class NestedOwner {
        @Nested class WithReplacement {
            @ConfigureTestBeans static void configure(BeanOverrides beans) {
                fail("Nested callbacks must not run");
            }
            @Test void mustNotRun() { fail("Nested test ran"); }
        }
    }

    @Test void retainedOverridesCannotBeUsedAfterTheirCallback() {
        BeanOverrideCollector.collect(RetainsOverrides.class, List.of(FixtureModule.class));
        assertThatThrownBy(() -> RetainsOverrides.saved.replace(FixtureModule.class, Clock.class, Clock.systemUTC()))
                .isInstanceOf(InProcessDiagnostic.Failure.class).hasMessageContaining("ULTI-TEST-INPROC-001")
                .hasMessageContaining("@ConfigureTestBeans");
    }

    static class RetainsOverrides {
        static BeanOverrides saved;
        @ConfigureTestBeans static void configure(BeanOverrides beans) { saved = beans; }
    }

    @Test void dispatchedCommandCallsTheStandIn() {
        assertScenarioSucceeds(ReplacedGreeting.class);
    }

    @Test void factoriesOfAConfigurationStandInRunWithoutInjectedFields() {
        assertScenarioSucceeds(ReplacedConfiguration.class);
        assertScenarioSucceeds(OriginalConfiguration.class);
    }

    @Test void missingTargetReportsNoMatchingDefinition() {
        assertClassFailure(MissingTarget.class, "ULTI-TEST-INPROC-019", Clock.class.getName(), FixtureModule.class.getName(),
                "no scanned component or @Bean definition");
    }

    @Test void ambiguousTargetNamesTheCandidates() {
        assertClassFailure(AmbiguousTarget.class, "ULTI-TEST-INPROC-019", Object.class.getName(),
                "greetCommand", "greetingService");
    }

    @Test void refusesDuplicateModuleAndType() {
        assertClassFailure(DuplicateTarget.class, "ULTI-TEST-INPROC-020", FixtureModule.class.getName(), Clock.class.getName());
    }

    @Test void refusesIncompatibleInstance() {
        assertClassFailure(WrongInstance.class, "ULTI-TEST-INPROC-021", Clock.class.getName(), String.class.getName());
    }

    @Test void refusesModuleOutsideTheTest() {
        assertClassFailure(UnlistedModule.class, "ULTI-TEST-INPROC-022", UltiToolsPlugin.class.getName(), FixtureModule.class.getName());
    }

    @Test void refusesInstanceConfigurationMethod() {
        assertClassFailure(InstanceMethod.class, "ULTI-TEST-INPROC-001", "static void", "BeanOverrides");
    }

    @UltiToolsTest(FixtureModule.class)
    static class ReplacedGreeting {
        private static final GreetingService STAND_IN = mock(GreetingService.class);

        @ConfigureTestBeans static void configure(BeanOverrides beans) {
            beans.replace(FixtureModule.class, GreetingService.class, STAND_IN);
        }

        @Test void dispatches(ServerMock server) {
            var player = server.addPlayer("Alex");
            assertThat(player.performCommand("kitfixture greet")).isTrue();
            verify(STAND_IN).greet(player);
        }
    }

    @UltiToolsTest(FixtureModule.class)
    static class ReplacedConfiguration {
        @Autowired private LabelSettings.Label label;

        @ConfigureTestBeans static void configure(BeanOverrides beans) {
            beans.replace(FixtureModule.class, LabelSettings.class, new LabelSettings("test"));
        }

        @Test void producesTheBeanWithANullField() {
            assertThat(label).isEqualTo(new LabelSettings.Label("test", null));
        }
    }

    @UltiToolsTest(FixtureModule.class)
    static class OriginalConfiguration {
        @Autowired private LabelSettings.Label label;

        @Test void injectsTheField() {
            assertThat(label.source()).isEqualTo("module");
            assertThat(label.clock()).isNotNull();
        }
    }

    @UltiToolsTest(FixtureModule.class)
    abstract static class InvalidSetup {
        @Test void mustNotRun() { fail("Invalid bean replacements passed class setup"); }
    }

    static class MissingTarget extends InvalidSetup {
        @ConfigureTestBeans static void configure(BeanOverrides beans) {
            beans.replace(FixtureModule.class, Clock.class, Clock.systemUTC());
        }
    }

    static class AmbiguousTarget extends InvalidSetup {
        @ConfigureTestBeans static void configure(BeanOverrides beans) {
            beans.replace(FixtureModule.class, Object.class, new Object());
        }
    }

    static class DuplicateTarget extends InvalidSetup {
        @ConfigureTestBeans static void configure(BeanOverrides beans) {
            beans.replace(FixtureModule.class, Clock.class, Clock.systemUTC());
            beans.replace(FixtureModule.class, Clock.class, Clock.systemUTC());
        }
    }

    static class WrongInstance extends InvalidSetup {
        // The public generic signature normally prevents this; verify the runtime guard for a raw Class.
        @SuppressWarnings({"rawtypes", "unchecked"})
        @ConfigureTestBeans static void configure(BeanOverrides beans) {
            Class raw = Clock.class;
            beans.replace(FixtureModule.class, raw, "not a clock");
        }
    }

    static class UnlistedModule extends InvalidSetup {
        @ConfigureTestBeans static void configure(BeanOverrides beans) {
            beans.replace(UltiToolsPlugin.class, Clock.class, Clock.systemUTC());
        }
    }

    static class InstanceMethod extends InvalidSetup {
        @ConfigureTestBeans void configure(BeanOverrides beans) { fail("Instance method must not be called"); }
    }
}
