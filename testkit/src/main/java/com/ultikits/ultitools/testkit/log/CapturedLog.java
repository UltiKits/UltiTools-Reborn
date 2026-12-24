package com.ultikits.ultitools.testkit.log;

import java.util.List;
import java.util.logging.Level;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;

/**
 * The log of the running in-process server, for asserting what a module, an external plugin or the
 * framework wrote. Request it as a test or lifecycle method parameter in an
 * {@link com.ultikits.ultitools.testkit.UltiToolsTest} class.
 *
 * <p>Each test method sees what was logged from the start of the listed modules and plugins until the
 * first test method, and what was logged since its own {@code @BeforeEach} methods began. Entries of
 * the other test methods, and anything logged between them, are dropped. Call {@link #clear()} right before the action under
 * test to leave the startup entries out.
 *
 * <p>Only {@code java.util.logging} is captured. That covers {@code UltiToolsPlugin.getLogger()},
 * {@code JavaPlugin.getLogger()} and loggers obtained by name, at every level those loggers accept.
 * Output written through SLF4J ({@code getSLF4JLogger()}, {@code getComponentLogger()}) and text sent
 * to the console sender is not captured. Lines logged on another thread are captured when they are
 * written, so wait for that work first, for example with
 * {@link com.ultikits.ultitools.testkit.time.TestTime#advanceUntil}.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface CapturedLog {
    /**
     * Asserts that a {@link Level#WARNING} line consists of this message, as rendered without styles in
     * the server's language. That is what {@code messages.render(key, Audience.empty(), args)} gives
     * once serialized as plain text. The {@code [name] } prefix that a loaded module's logger adds is
     * ignored; any other extra text is a mismatch.
     *
     * @param key the namespaced key, typically from {@link Messages#key(String)}; a key without a
     *            translation fails the assertion
     * @param args the expected named arguments
     */
    void assertWarning(MessageKey key, Arg... args);

    /**
     * Asserts a {@link Level#SEVERE} line, which is what {@code getLogger().error(...)} writes in a
     * module. See {@link #assertWarning(MessageKey, Arg...)} for how lines are compared.
     *
     * @param key the namespaced key, typically from {@link Messages#key(String)}
     * @param args the expected named arguments
     */
    void assertError(MessageKey key, Arg... args);

    /**
     * Asserts that nothing was logged at {@link Level#WARNING} or above by anyone, the framework
     * included.
     */
    void assertNoWarnings();

    /** @return an unmodifiable copy of the visible entries, oldest first, for any other assertion */
    List<Entry> entries();

    /** Drops the entries logged so far for the rest of this test method. */
    void clear();

    /**
     * One log line.
     *
     * @param level the level it was logged at
     * @param logger the name of the logger, or {@code null} for an anonymous one
     * @param message the text with its parameters filled in, including a prefix the logger added
     * @param thrown the attached exception, or {@code null}
     */
    record Entry(Level level, @Nullable String logger, String message, @Nullable Throwable thrown) { }
}
