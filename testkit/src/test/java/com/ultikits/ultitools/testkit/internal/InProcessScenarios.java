package com.ultikits.ultitools.testkit.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;
import org.mockbukkit.mockbukkit.MockBukkit;

final class InProcessScenarios {
    private InProcessScenarios() { }

    static void assertScenarioSucceeds(Class<?> scenario) {
        var result = run(scenario);
        if (!result.getFailures().isEmpty()) {
            throw new AssertionError("Scenario failed: " + scenario.getSimpleName(), result.getFailures().getFirst().getException());
        }
        assertThat(result.getTestsSucceededCount()).isEqualTo(1);
    }

    static void assertClassFailure(Class<?> scenario, String code, String... details) {
        var result = run(scenario);
        assertThat(result.getTestsFoundCount()).isPositive();
        assertThat(result.getTestsStartedCount()).isZero();
        String page = "META-INF/ultitools-docs/errors/" + code + ".md";
        assertThat(result.getFailures()).singleElement().satisfies(failure ->
                assertThat(failure.getException()).isInstanceOf(InProcessDiagnostic.Failure.class)
                        .hasMessageContainingAll("[" + code + "] What happened:", "How to fix:", "Where to read: " + page)
                        .hasMessageContainingAll(details));
        assertThat(InProcessScenarios.class.getResource("/" + page)).isNotNull();
    }

    private static TestExecutionSummary run(Class<?> scenario) {
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request().selectors(selectClass(scenario)).build(), listener);
        assertThat(MockBukkit.isMocked()).isFalse();
        return listener.getSummary();
    }
}
