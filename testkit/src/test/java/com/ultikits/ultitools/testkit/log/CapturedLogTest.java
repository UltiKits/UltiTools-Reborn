package com.ultikits.ultitools.testkit.log;

import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.testkit.UltiToolsTest;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Messages;

import fixture.inprocess.FixtureModule;
import fixture.inprocess.GreetingService;
import fixture.timing.ExternalSchedulePlugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@UltiToolsTest(FixtureModule.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CapturedLogTest {
    private static final String STARTUP = "[InProcessFixture] Fixture module registered";

    @Autowired private GreetingService greetings;
    @Autowired private Messages messages;

    @BeforeEach
    void logsDuringSetup() {
        Logger.getLogger("fixture.setup").info("setup line");
    }

    @Test
    @Order(1)
    void findsAModuleWarningAndErrorByKey(CapturedLog log) {
        var cause = new IllegalStateException("disk full");
        greetings.warnAbout("Mia");
        greetings.failFor("Kai", cause);

        log.assertWarning(messages.key("greet.hello"), Arg.string("player", "Mia"));
        log.assertError(messages.key("greet.hello"), Arg.string("player", "Kai"));
        assertThat(log.entries()).filteredOn(entry -> entry.thrown() == cause).singleElement().satisfies(entry -> {
            assertThat(entry.level()).isEqualTo(Level.SEVERE);
            assertThat(entry.message()).isEqualTo("[InProcessFixture] Hello, Kai!");
        });
    }

    @Test
    @Order(2)
    void dropsTheEarlierTestButKeepsStartupAndSetup(CapturedLog log) {
        assertThat(log.entries()).extracting(CapturedLog.Entry::message)
                .contains(STARTUP, "setup line")
                .noneMatch(message -> message.contains("Hello, "));
    }

    @Test
    void reportsAWrongArgumentLevelOrExtraText(CapturedLog log) {
        var key = messages.key("greet.hello");
        greetings.warnAbout("Robin");
        Logger.getLogger("fixture.other").warning("Failed: Hello, Sam!");
        Logger.getLogger("fixture.other").warning("[Saving failed] Hello, Sam!");

        assertThatThrownBy(() -> log.assertWarning(key, Arg.string("player", "Sam")))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("No WARNING log entry for " + key)
                .hasMessageContaining("Rendered expected: Hello, Sam!")
                .hasMessageContaining("WARNING [InProcessFixture] Hello, Robin!");
        assertThatThrownBy(() -> log.assertError(key, Arg.string("player", "Robin")))
                .isInstanceOf(AssertionError.class).hasMessageContaining("No SEVERE log entry");
    }

    @Test
    void rejectsAKeyWithoutATranslationEvenWhenItWasLogged(CapturedLog log) {
        var key = messages.key("greet.missing");
        Logger.getLogger("fixture.other").warning(key.translationKey());

        assertThatThrownBy(() -> log.assertWarning(key)).isInstanceOf(AssertionError.class)
                .hasMessageContaining("[ULTI-TEST-INPROC-014]").hasMessageContaining(key.translationKey());
    }

    @Test
    void assertsNoWarningsAfterClear(CapturedLog log) {
        greetings.warnAbout("Alex");
        assertThatThrownBy(log::assertNoWarnings).isInstanceOf(AssertionError.class)
                .hasMessageContaining("WARNING [InProcessFixture] Hello, Alex!");
        log.clear();
        assertThat(log.entries()).isEmpty();
        log.assertNoWarnings();
        greetings.failFor("Alex", new IllegalStateException("late failure"));
        assertThatThrownBy(log::assertNoWarnings).isInstanceOf(AssertionError.class).hasMessageContaining("late failure");
    }

    @Test
    void capturesParametersFineLevelsAndOtherThreads(CapturedLog log) {
        var logger = Logger.getLogger("fixture.background");
        logger.setLevel(Level.ALL);
        CompletableFuture.runAsync(() -> logger.log(Level.FINE, "Saved {0} rows", 3)).join();

        assertThat(log.entries()).contains(new CapturedLog.Entry(Level.FINE, "fixture.background", "Saved 3 rows", null));
    }

    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // CapturedLog throws the AssertionError itself.
    @Test
    void capturesAConnectedExternalPlugin(CapturedLog log) {
        var description = new PluginDescriptionFile("ExternalSchedule", "1.0", ExternalSchedulePlugin.class.getName());
        var plugin = MockBukkit.loadWith(ExternalSchedulePlugin.class, description);
        try {
            plugin.getLogger().warning("Hello from the external plugin!");
            log.assertWarning(plugin.messages().key("greet.external"));
        } finally {
            plugin.getServer().getPluginManager().disablePlugin(plugin);
        }
    }

    @Nested
    class NestedClass {
        @Test
        void sharesTheServerLog(CapturedLog log) {
            greetings.warnAbout("Drew");
            log.assertWarning(messages.key("greet.hello"), Arg.string("player", "Drew"));
            assertThat(log.entries()).extracting(CapturedLog.Entry::message).contains(STARTUP);
        }
    }
}
