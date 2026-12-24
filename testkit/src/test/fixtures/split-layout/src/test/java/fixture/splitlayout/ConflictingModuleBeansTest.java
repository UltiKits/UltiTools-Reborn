package fixture.splitlayout;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.text.Messages;
import fixture.inprocess.FixtureModule;
import org.junit.jupiter.api.Test;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Every module has its own Messages, so a field of that type names no single bean. */
class ConflictingModuleBeansTest {
    @Test
    void twoModulesWithTheirOwnBeansAreStillRefused() {
        var listener = new SummaryGeneratingListener();
        LauncherFactory.create().execute(LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(TwoMessagesScenario.class)).build(), listener);
        assertThat(listener.getSummary().getFailures()).singleElement().satisfies(failure ->
                assertThat(failure.getException()).hasMessageContaining("ULTI-TEST-INPROC-006")
                        .hasMessageContaining("Multiple modules supplied a bean"));
    }

    @UltiToolsTest({SplitLayoutModule.class, FixtureModule.class})
    static class TwoMessagesScenario {
        @Autowired private Messages messages;

        @Test
        void neverRuns() {
            assertThat(messages).isNull();
        }
    }
}
