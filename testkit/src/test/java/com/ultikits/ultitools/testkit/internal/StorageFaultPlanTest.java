package com.ultikits.ultitools.testkit.internal;

import static com.ultikits.ultitools.testkit.data.StorageFaults.connectionLost;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.testkit.data.StorageFaults;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.FixtureNote;
import fixture.inprocess.NoteVault;

class StorageFaultPlanTest {
    @Test
    void failsATestWhosePlannedWriteNeverRan() {
        var summary = run(LeftoverPlans.class);
        assertThat(summary.getTestsAbortedCount()).isOne();
        assertThat(summary.getTestsSucceededCount()).isOne();
        var messages = summary.getFailures().stream().collect(Collectors.toMap(
                failure -> failure.getTestIdentifier().getDisplayName().replaceAll("\\(.*", ""),
                failure -> failure.getException()));
        assertThat(messages).containsOnlyKeys("neverWrites", "appliesInsideATransaction", "failsFirst",
                "failing child");
        assertThat(messages.get("neverWrites")).hasMessageContaining("[ULTI-TEST-INPROC-024] What happened: "
                + "The test ended without the write it planned to fail: on(FixtureNote).insert().failWith(...).");
        assertThat(messages.get("appliesInsideATransaction"))
                .hasMessageContaining("on(FixtureNote).insert().applyThenFailWith(...)");
        assertThat(messages.get("failsFirst")).hasMessage("own failure").hasNoSuppressedExceptions();
        assertThat(messages.get("failing child")).hasMessage("own dynamic failure").hasNoSuppressedExceptions();
    }

    @Test
    void failsAClassWhoseAfterAllMethodLeavesAPlan() {
        var summary = run(PlansAfterAll.class);

        assertThat(summary.getTestsSucceededCount()).isEqualTo(2);
        assertThat(summary.getFailures()).extracting(failure -> failure.getTestIdentifier().getDisplayName())
                .containsExactlyInAnyOrder("Inner", "StorageFaultPlanTest$PlansAfterAll");
        assertThat(summary.getFailures()).allSatisfy(failure -> assertThat(failure.getException())
                .hasMessageContaining("[ULTI-TEST-INPROC-024]"));
    }

    private static TestExecutionSummary run(Class<?> fixture) {
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(fixture)).build(), listener);
        return listener.getSummary();
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // the outer test asserts how these fixture tests end
    @UltiToolsTest(FixtureModule.class)
    @TestMethodOrder(MethodOrderer.OrderAnnotation.class)
    static class LeftoverPlans {
        @Autowired private NoteVault vault;

        @Test @Order(1)
        void neverWrites(StorageFaults faults) {
            faults.on(FixtureNote.class).insert().failWith(connectionLost());
        }

        @Test @Order(2)
        void appliesInsideATransaction(StorageFaults faults) {
            faults.on(FixtureNote.class).insert().applyThenFailWith(connectionLost());
            vault.notes().insertAll(List.of(new FixtureNote("batch")));
        }

        @Test @Order(3)
        void failsFirst(StorageFaults faults) {
            faults.on(FixtureNote.class).insert().failWith(connectionLost());
            fail("own failure");
        }

        @Test @Order(4)
        void aborts(StorageFaults faults) {
            faults.on(FixtureNote.class).insert().failWith(connectionLost());
            abort("own abort");
        }

        @TestFactory @Order(5)
        DynamicTest failsInADynamicTest(StorageFaults faults) {
            return DynamicTest.dynamicTest("failing child", () -> {
                faults.on(FixtureNote.class).insert().failWith(connectionLost());
                fail("own dynamic failure");
            });
        }

        @Test @Order(6)
        void startsWithoutThePlansOfOtherTests() {
            assertThat(vault.deposit("stored")).isTrue();
        }
    }

    @UltiToolsTest(FixtureModule.class)
    static class PlansAfterAll {
        @Autowired private NoteVault vault;

        @Test
        void passes() {
            assertThat(vault.deposit("stored")).isTrue();
        }

        @AfterAll
        static void plan(StorageFaults faults) {
            faults.on(FixtureNote.class).insert().failWith(connectionLost());
        }

        @Nested
        class Inner {
            @Test
            void passes() {
                assertThat(vault.deposit("stored")).isTrue();
            }

            @AfterAll
            static void plan(StorageFaults faults) {
                faults.on(FixtureNote.class).insert().failWith(connectionLost());
            }
        }
    }
}
