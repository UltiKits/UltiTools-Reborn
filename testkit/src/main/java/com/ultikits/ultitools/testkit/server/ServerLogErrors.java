package com.ultikits.ultitools.testkit.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Scans the flushed transcript up to the probe's barrier, or to EOF if no barrier is available. */
final class ServerLogErrors {
    private static final Pattern PREFIX = Pattern.compile("^(?:\\[[^\\]]*] )?\\[(?:[^\\]]*[ /])?"
            + "(TRACE|DEBUG|INFO|WARN|WARNING|ERROR|SEVERE)]\\s*:[ \\t]?|^(ERROR|SEVERE)\\s*:[ \\t]?");
    private static final Pattern LOG_TAG = Pattern.compile("^(?:\\[[^\\]]+]:?[ \\t]+)+");
    private static final Pattern THROWABLE = Pattern.compile(
            "(?:Exception in thread \"[^\"]+\" |(?:[\\w$]+\\.)+[\\w$]+(?=:|$)|[\\w$]*(?:Exception|Error|Throwable)(?=:|$))");
    private static final Pattern BARE_THROWABLE_LABEL = Pattern.compile("(?:Exception|Error|Throwable)(?=:|$)");
    private static final Pattern FRAME = Pattern.compile("(?:at [^\\s(]+\\([^)]*\\)|\\.\\.\\. \\d+ (?:more|common frames omitted)"
            + "|Caused by: |Suppressed: |\\[CIRCULAR REFERENCE:)");
    private static final String POI = "Thread failed main thread check: Accessing poi chunk off-main, "
            + "context=thread=Paper Common Worker #";
    private static final String TICK_THREAD = "ca.spottedleaf.moonrise.common.util.TickThread";
    private static final Pattern STOP = Pattern.compile("\\[\\d\\d:\\d\\d:\\d\\d INFO]: Stopping server");
    private static final Pattern PAPER_FRAME = Pattern.compile(
            "at (?:(?:net\\.minecraft|ca\\.spottedleaf\\.(?:moonrise|concurrentutil)|io\\.papermc\\.paper)\\."
            + "[^\\s(]+|org\\.bukkit\\.craftbukkit\\.util\\.TransformerLevelAccessor\\.setBlock)"
            + "\\([^)]*\\) ~?\\[paper-[\\d.]+\\.jar:[^]]+]");
    private static final Pattern WORKER_FRAME = Pattern.compile(
            "at ca\\.spottedleaf\\.concurrentutil\\.[^\\s(]+\\([^)]*\\) ~?\\[concurrentutil-[\\d.]+\\.jar:[^]]+]");
    private static final Pattern PAPER_GUAVA_FRAME = Pattern.compile(
            "at com\\.google\\.common\\.collect\\.ImmutableList\\.forEach\\(ImmutableList\\.java:\\d+\\)"
            + " ~?\\[guava-33\\.6\\.0-jre\\.jar:\\?]");
    private static final Pattern JDK_FRAME = Pattern.compile(
            "at (?:java\\.base/)?(?:java|jdk\\.internal)\\.[^\\s(]+\\([^)]*\\)(?: ~?\\[\\?:\\?])?");
    /** What Paper before 26.1 logs because the kit passes on that the user accepted the EULA. */
    private static final List<String> EULA_NOTICE = List.of(
            "ERROR]: You have used the Spigot command line EULA agreement flag.",
            "ERROR]: By using this setting you are indicating your agreement to Mojang's EULA (https://aka.ms/MinecraftEULA).",
            "ERROR]: If you do not agree to the above EULA please stop your server and remove this flag immediately.");
    private static final int MAX_REPORTED_EVENTS = 10;
    private static final int MAX_LINES_PER_EVENT = 12;
    private static final long END_OF_LOG = 0;

    private ServerLogErrors() {
    }

    static List<String> findToEnd(Path log, List<String> allowed) throws IOException {
        return find(log, END_OF_LOG, allowed);
    }

    static List<String> find(Path log, long beforeLine, List<String> allowed) throws IOException {
        var scan = new Scan(allowed);
        try (var lines = Files.newBufferedReader(log)) {
            for (long number = 1; (beforeLine == END_OF_LOG || number < beforeLine) && !scan.isFull(); number++) {
                String line = lines.readLine();
                if (line == null) {
                    if (beforeLine == END_OF_LOG) {
                        break;
                    }
                    throw new IOException("Paper's probe barrier is missing from the console transcript");
                }
                scan.accept(LogLine.parse(line));
            }
        }
        scan.recordEvent();
        return scan.findings;
    }

    private record LogLine(String raw, String message, boolean prefixed, boolean severe, boolean tagged) {
        private static LogLine parse(String raw) {
            var prefix = PREFIX.matcher(raw);
            boolean prefixed = prefix.find();
            String level = prefixed ? (prefix.group(1) != null ? prefix.group(1) : prefix.group(2)) : "";
            String message = (prefixed ? raw.substring(prefix.end()) : raw).strip();
            var tag = LOG_TAG.matcher(message);
            boolean tagged = tag.lookingAt();
            return new LogLine(raw, tagged ? message.substring(tag.end()) : message, prefixed,
                    level.equals("ERROR") || level.equals("SEVERE"), tagged);
        }

        private boolean startsThrowable() {
            return THROWABLE.matcher(message).lookingAt()
                    && !(tagged && BARE_THROWABLE_LABEL.matcher(message).lookingAt());
        }
    }

    private static final class Scan {
        private final List<String> allowed;
        private final List<String> findings = new ArrayList<>();
        private Event event;
        private Event pendingTrace;
        private String previousPrefixedLine;
        private boolean stopping;

        private Scan(List<String> allowed) {
            this.allowed = allowed;
        }

        private void accept(LogLine line) {
            boolean frame = FRAME.matcher(line.message()).lookingAt();
            boolean throwable = line.startsThrowable();
            if (frame) {
                appendFrame(line.raw());
            } else if (event != null && !line.prefixed() && throwable) {
                event.append(line.raw());
            } else {
                recordEvent();
                if (line.raw().startsWith("----- UltiTools test kit: server ")) {
                    stopping = false;
                } else if (STOP.matcher(line.raw()).matches()) {
                    stopping = true;
                }
                openEvent(line, throwable);
            }
            // Only an immediately preceding message can open an unprefixed throwable's entry.
            previousPrefixedLine = line.prefixed() && !frame && event == null ? line.raw() : null;
        }

        private void appendFrame(String line) {
            if (event == null) {
                event = pendingTrace;
            }
            if (event == null) {
                event = new Event(line);
            } else {
                event.append(line);
            }
            pendingTrace = null;
        }

        private void openEvent(LogLine line, boolean throwable) {
            event = null;
            pendingTrace = null;
            if (line.severe()) {
                event = new Event(line.raw());
                if (stopping) {
                    event.checkShutdownHeader(line);
                }
            } else if (throwable) {
                Event trace = openTrace(line);
                if (line.message().startsWith("Exception in thread ")) {
                    event = trace;
                } else {
                    pendingTrace = trace;
                }
            }
        }

        private Event openTrace(LogLine line) {
            if (line.prefixed() || previousPrefixedLine == null) {
                return new Event(line.raw());
            }
            var trace = new Event(previousPrefixedLine);
            trace.append(line.raw());
            return trace;
        }

        private boolean isFull() {
            return findings.size() >= MAX_REPORTED_EVENTS;
        }

        private void recordEvent() {
            if (event != null && !isFull() && !event.paperPoiTrace() && !event.eulaNotice()
                    && allowed.stream().noneMatch(event.opening::contains)) {
                findings.add(String.join("\n", event.lines));
            }
        }
    }

    private static final class Event {
        private final String opening;
        private final List<String> lines = new ArrayList<>();

        private boolean tickCheck;
        private boolean taskFailure;
        private boolean paperFrames = true;

        private void checkShutdownHeader(LogLine line) {
            tickCheck = line.raw().endsWith("]: [" + TICK_THREAD + "] " + line.message())
                    && line.message().startsWith(POI);
            taskFailure = !line.tagged() && line.message().equals("Error executing task on Server");
        }

        private boolean eulaNotice() {
            return lines.size() == 1 && EULA_NOTICE.stream().anyMatch(opening::endsWith);
        }

        private boolean paperPoiTrace() {
            if (!paperFrames || lines.size() < 3) {
                return false;
            }
            String cause = lines.get(1);
            return (tickCheck && cause.equals("java.lang.Throwable"))
                    || (taskFailure && cause.startsWith("java.lang.IllegalStateException: " + POI));
        }

        private Event(String opening) {
            this.opening = opening;
            lines.add(opening);
        }

        private void append(String line) {
            // Check every frame even after the diagnostic display limit.
            if ((tickCheck || taskFailure) && lines.size() >= 2 && paperFrames) {
                String frame = line.strip();
                paperFrames = (lines.size() > 2 || frame.startsWith("at " + TICK_THREAD + ".ensureTickThread("))
                        && (PAPER_FRAME.matcher(frame).matches() || WORKER_FRAME.matcher(frame).matches()
                        || PAPER_GUAVA_FRAME.matcher(frame).matches() || JDK_FRAME.matcher(frame).matches());
            }
            if (lines.size() < MAX_LINES_PER_EVENT) {
                lines.add(line);
            } else if (lines.size() == MAX_LINES_PER_EVENT) {
                lines.add("... additional stack lines omitted");
            }
        }
    }
}
