package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Scans the flushed transcript up to the probe's barrier, not future log output. */
final class ServerLogErrors {
    private static final Pattern PREFIX = Pattern.compile("^(?:\\[[^\\]]*] )?\\[(?:[^\\]]*[ /])?"
            + "(TRACE|DEBUG|INFO|WARN|WARNING|ERROR|SEVERE)]\\s*:[ \\t]?|^(ERROR|SEVERE)\\s*:[ \\t]?");
    private static final Pattern THROWABLE = Pattern.compile(
            "(?:Exception in thread \"[^\"]+\" |(?:[\\w$]+\\.)+[\\w$]+(?=:|$)|[\\w$]*(?:Exception|Error|Throwable)(?=:|$))");
    private static final Pattern FRAME = Pattern.compile("(?:at [^\\s(]+\\([^)]*\\)|\\.\\.\\. \\d+ (?:more|common frames omitted)"
            + "|Caused by: |Suppressed: |\\[CIRCULAR REFERENCE:)");
    private static final int MAX_REPORTED_EVENTS = 10;
    private static final int MAX_LINES_PER_EVENT = 12;

    private ServerLogErrors() {
    }

    static List<String> find(Path log, long beforeLine, List<String> allowed) throws IOException {
        var findings = new ArrayList<String>();
        Event event = null;
        Event pendingTrace = null;
        String previousPrefixedLine = null;
        try (var lines = Files.newBufferedReader(log)) {
            for (long number = 1; number < beforeLine && findings.size() < MAX_REPORTED_EVENTS; number++) {
                String line = lines.readLine();
                if (line == null) {
                    throw new IOException("Paper's probe barrier is missing from the console transcript");
                }
                var prefix = PREFIX.matcher(line);
                boolean prefixed = prefix.find();
                String level = prefixed ? (prefix.group(1) != null ? prefix.group(1) : prefix.group(2)) : "";
                String message = (prefixed ? line.substring(prefix.end()) : line).strip();
                boolean severe = level.equals("ERROR") || level.equals("SEVERE");
                boolean frame = FRAME.matcher(message).lookingAt();
                boolean throwable = THROWABLE.matcher(message).lookingAt();
                if (frame) {
                    if (event == null) {
                        event = pendingTrace;
                    }
                    if (event == null) {
                        event = new Event(line);
                    } else {
                        event.append(line);
                    }
                    pendingTrace = null;
                } else if (event != null && !prefixed && throwable) {
                    event.append(line);
                } else {
                    record(findings, event, allowed);
                    event = severe ? new Event(line) : null;
                    pendingTrace = null;
                    if (event == null && throwable) {
                        boolean attached = !prefixed && previousPrefixedLine != null;
                        var trace = new Event(attached ? previousPrefixedLine : line);
                        if (attached) {
                            trace.append(line);
                        }
                        if (message.startsWith("Exception in thread ")) {
                            event = trace;
                        } else {
                            pendingTrace = trace;
                        }
                    }
                }
                // Only an immediately preceding message can open an unprefixed throwable's entry.
                previousPrefixedLine = prefixed && !frame && event == null ? line : null;
            }
        }
        record(findings, event, allowed);
        return findings;
    }

    private static void record(List<String> findings, Event event, List<String> allowed) {
        if (event != null && findings.size() < MAX_REPORTED_EVENTS
                && allowed.stream().noneMatch(event.opening::contains)) {
            findings.add(String.join("\n", event.lines));
        }
    }

    private static final class Event {
        private final String opening;
        private final List<String> lines = new ArrayList<>();

        private Event(String opening) {
            this.opening = opening;
            lines.add(opening);
        }

        private void append(String line) {
            if (lines.size() < MAX_LINES_PER_EVENT) {
                lines.add(line);
            } else if (lines.size() == MAX_LINES_PER_EVENT) {
                lines.add("... additional stack lines omitted");
            }
        }
    }
}
