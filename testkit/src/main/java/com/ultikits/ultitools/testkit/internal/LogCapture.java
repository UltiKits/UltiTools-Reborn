package com.ultikits.ultitools.testkit.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;
import java.util.stream.Collectors;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.testkit.log.CapturedLog;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.Messages;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/** Collects what reaches the root logger while one in-process server runs. */
final class LogCapture extends Handler implements CapturedLog, AutoCloseable {
    private final Logger root = Logger.getLogger("");
    private final SimpleFormatter formatter = new SimpleFormatter();
    private final List<Entry> entries = new ArrayList<>();
    private int startup = -1;
    private int visibleFrom;

    /** Install only once MockBukkit runs: starting it resets the root logger's handlers. */
    LogCapture() {
        root.addHandler(this);
    }

    /** Keeps the startup entries and drops those of the previous test method. */
    synchronized void beginTest() {
        if (startup < 0) {
            startup = entries.size();
        }
        entries.subList(startup, entries.size()).clear();
        visibleFrom = 0;
    }

    @Override
    public void publish(LogRecord record) {
        // Format now: a parameter may change after the call.
        var entry = new Entry(record.getLevel(), record.getLoggerName(),
                Objects.requireNonNullElse(formatter.formatMessage(record), ""), record.getThrown());
        synchronized (this) {
            entries.add(entry);
        }
    }

    @Override
    public synchronized List<Entry> entries() {
        return List.copyOf(entries.subList(visibleFrom, entries.size()));
    }

    @Override
    public synchronized void clear() {
        visibleFrom = entries.size();
    }

    @Override
    public void assertWarning(MessageKey key, Arg... args) {
        assertLogged(Level.WARNING, key, args);
    }

    @Override
    public void assertError(MessageKey key, Arg... args) {
        assertLogged(Level.SEVERE, key, args);
    }

    @Override
    public void assertNoWarnings() {
        var found = entries().stream().filter(entry -> entry.level().intValue() >= Level.WARNING.intValue()).toList();
        if (!found.isEmpty()) {
            throw new AssertionError("Expected no log entry at WARNING or above, but found:" + describe(found));
        }
    }

    private void assertLogged(Level level, MessageKey key, Arg... args) {
        // Rendering a missing key logs a warning of its own, so look at the entries first.
        var logged = entries();
        Component rendered = UltiTools.getInstance().getDependenceManagers().getContext().getBean(Messages.class)
                .render(key, Audience.empty(), args);
        if (rendered.equals(Component.text(key.translationKey()))) {
            throw new AssertionError(InProcessDiagnostic.MISSING_MESSAGE.message("Message " + key.translationKey()
                    + " rendered as the raw key in the server's language after catalogue fallback."));
        }
        String expected = PlainTextComponentSerializer.plainText().serialize(rendered);
        if (logged.stream().noneMatch(entry -> entry.level().equals(level) && isMessage(entry.message(), expected))) {
            throw new AssertionError("No " + level + " log entry for " + key + "\nRendered expected: " + expected
                    + "\nLogged:" + describe(logged));
        }
    }

    private static boolean isMessage(String logged, String expected) {
        // Only a module logger adds a prefix; a bracketed label from anyone else is part of the line.
        return logged.equals(expected) || UltiTools.getInstance().getPluginManager().getPluginList().stream()
                .anyMatch(module -> logged.equals("[" + module.getPluginName() + "] " + expected));
    }

    private static String describe(List<Entry> entries) {
        return entries.isEmpty() ? " <nothing>" : entries.stream().map(entry -> "\n  " + entry.level() + " "
                + entry.message() + (entry.thrown() == null ? "" : " (" + entry.thrown() + ")")).collect(Collectors.joining());
    }

    @Override
    public void flush() {
        // Entries are kept in memory; there is no output to flush.
    }

    @Override
    public void close() {
        root.removeHandler(this);
    }
}
