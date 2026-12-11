package com.ultikits.ultitools.handler;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.manager.ErrorReportCollector;
import com.ultikits.ultitools.manager.TriggerContext;
import com.ultikits.ultitools.manager.UltiPanelLogTransmitter;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.websocket.PanelConnectionLog;
import lombok.Getter;
import lombok.Setter;
import org.jetbrains.annotations.ApiStatus;

import java.io.Serial;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * System log handler.
 * Captures all system log records and forwards them to the UltiPanel backend.
 * <p>
 * Attached to the {@code java.util.logging} root logger, it receives every plugin's lines
 * directly. Paper's own console output (Log4j) reaches it through {@link ConsoleMirror}, converted
 * into records, so the same filters apply to both (as of 6.3.0).
 *
 * @author UltiKits
 * @version 1.0.0
 */
public class SystemLogHandler extends Handler {

    /**
     * Reentrancy guard for {@link #publish(LogRecord)} (Gate-2 finding, round 9). Loop-prevention
     * in this class was, until now, done entirely by matching the RECORD's own {@code loggerName}
     * against a small set of known class-name substrings ({@link #shouldProcessRecord} below) --
     * but every diagnostic this framework logs through the SHARED plugin logger
     * ({@code UltiTools.getInstance().getLogger()}) carries that shared logger's own name, not the
     * calling class's, so the substring check can never catch any of them. Round 6/7 found and
     * removed two individual instances of this (a transmitter diagnostic, then a WebSocket-send
     * diagnostic); round 9 found a THIRD, in an exception handler that cannot simply be deleted
     * (reporting a genuine send failure has real value). Rather than keep chasing individual call
     * sites the review keeps finding new instances of, this ThreadLocal closes the whole class at
     * its root: if {@code publish} is entered while ALREADY running on the SAME thread (which is
     * exactly what happens when delivering/draining record N synchronously produces record N+1 on
     * the same call stack -- every reachable recursion in this subsystem is same-thread, since
     * none of the delivery/drain paths hand off to a different thread before logging), the
     * re-entrant call is dropped instead of recursing. A single dropped self-referential diagnostic
     * is an acceptable cost for eliminating an entire StackOverflowError defect class.
     */
    private static final ThreadLocal<Boolean> PUBLISHING = ThreadLocal.withInitial(() -> false);

    private final UltiPanelLogTransmitter logTransmitter;

    // Log-level filter configuration
    // volatile: main-thread event handlers read the set a panel config request replaces on the WebSocket thread.
    @Getter
    private volatile Set<String> enabledLevels;

    // Excluded-logger configuration
    @Getter @Setter
    private volatile Set<String> excludedLoggers;

    // Minimum log level
    @Getter @Setter
    private Level minimumLevel = Level.INFO;

    /**
     * Constructor.
     *
     * @param logTransmitter the log transmitter
     */
    public SystemLogHandler(UltiPanelLogTransmitter logTransmitter) {
        this.logTransmitter = logTransmitter;

        // Initialize the default configuration
        initializeDefaultConfiguration();
    }

    /**
     * Initializes the default configuration.
     */
    private void initializeDefaultConfiguration() {
        // Log levels enabled by default
        enabledLevels = defaultLevels();
        // enabledLevels.add("debug"); // debug logging is disabled by default

        // No logger is excluded by default (#485). An entry matches a record whose logger name
        // starts with it. JUL records carry "Minecraft" (Bukkit's server logger, i.e. everything
        // logged through Bukkit.getLogger(), including the framework's own "[UltiTools-API] ..."
        // lines), each plugin's own logger, or a com.ultikits.ultitools.* class logger. The six
        // entries shipped before 6.3.0 -- com.mojang.authlib, net.minecraft.network,
        // org.apache.http, com.zaxxer.hikari, org.eclipse.jetty, ErrorReportCollector -- could match
        // none of those: those libraries log through Log4j or SLF4J, and ErrorReportCollector never
        // logs through JUL at all. Later in 6.3.0 the console mirror (ConsoleMirror) also feeds
        // Log4j records here, under their Log4j logger names, so the stream mirrors the whole
        // console; the default stays empty so nothing the console shows is hidden. Loop prevention
        // does not depend on this list: the PUBLISHING guard above drops any record produced while
        // one is being delivered.
        excludedLoggers = new CopyOnWriteArraySet<>();

        // Apply the minimum level
        setLevel(minimumLevel);
    }

    private static Set<String> defaultLevels() {
        return new CopyOnWriteArraySet<>(Set.of("info", "warning", "error"));
    }

    /**
     * Sets the panel-facing set of enabled log levels, and re-synchronises this handler's own
     * {@code java.util.logging} level floor to match ({@link #syncHandlerLevelWithEnabledLevels()}).
     *
     * @param enabledLevels the new enabled-level set
     */
    public void setEnabledLevels(Set<String> enabledLevels) {
        this.enabledLevels = enabledLevels;
        syncHandlerLevelWithEnabledLevels();
    }

    /**
     * Gate-2 finding: {@link #shouldProcessRecord(LogRecord)} calls {@link #isLoggable(LogRecord)}
     * -- the base {@code Handler}'s own check against {@link #getLevel()} -- BEFORE this class's
     * own {@link #enabledLevels} filter ever runs. {@link #getLevel()} defaults to
     * {@link Level#INFO} ({@link #minimumLevel}), which rejects JUL {@code FINE}/{@code FINER}/
     * {@code FINEST} records outright -- the levels {@link #mapLogLevel(Level)} maps to
     * {@code "debug"}. So a panel request enabling {@code "debug"} in {@link #enabledLevels} used
     * to have no effect: no debug-shaped record could ever reach the mapping step that would have
     * recognised it. Called after every mutation of {@link #enabledLevels} (the setter above,
     * {@link #addEnabledLevel(String)}, {@link #removeEnabledLevel(String)}, and
     * {@link #loadConfiguration()}'s own direct mutation) so the handler's own floor tracks
     * whether {@code "debug"} is currently enabled.
     */
    private void syncHandlerLevelWithEnabledLevels() {
        if (enabledLevels != null && enabledLevels.contains("debug")) {
            setLevel(Level.FINEST);
        } else {
            setLevel(minimumLevel);
        }
    }

    /**
     * Loads configuration from the config file.
     */
    public void loadConfiguration() {
        UltiTools instance = UltiTools.getInstance();
        if (instance == null) {
            return;
        }
        try {
            // Load the log-level configuration
            var config = instance.getConfig();
            Set<String> levels = defaultLevels();
            if (config.contains("ultipanel.logging.levels")) {
                levels = new CopyOnWriteArraySet<>();
                for (String level : config.getStringList("ultipanel.logging.levels")) {
                    levels.add(level.toLowerCase(Locale.ROOT));
                }
            }
            setEnabledLevels(levels);

            // Load the excluded-logger configuration
            excludedLoggers = new CopyOnWriteArraySet<>(config.getStringList("ultipanel.logging.excluded-loggers"));
            
            instance.getLogger().info(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_CONFIG_LOADED));
            
        } catch (Exception e) {
            instance.getLogger().warning(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_CONFIG_LOAD_FAILED, Arg.string("error", String.valueOf(e.getMessage()))));
        }
    }
    
    @Override
    public void publish(LogRecord record) {
        publish(record, false);
    }

    /**
     * Logs a failure whose producer reports it directly with its own attribution and trigger
     * context. The console and panel log stream still receive the record, but it does not create
     * another error report.
     */
    @ApiStatus.Internal
    public static void logWithDirectErrorReport(Logger logger, String message, Throwable failure) {
        LogRecord record = new DirectErrorReportRecord(message);
        record.setLoggerName(logger.getName());
        record.setThrown(failure);
        logger.log(record);
    }

    private static final class DirectErrorReportRecord extends LogRecord {
        @Serial
        private static final long serialVersionUID = 1L;

        private DirectErrorReportRecord(String message) {
            super(Level.SEVERE, message);
        }
    }

    /**
     * Creates the error-reporting handler, independent of connection and log-stream state.
     *
     * @param collector the current error collector, or null before it is ready
     * @param excludedLoggers logger-name prefixes that should not be captured
     * @return a handler to attach for the framework's enabled lifetime
     * @since 7.7.0
     */
    @ApiStatus.Internal
    public static Handler errorReportHandler(Supplier<ErrorReportCollector> collector,
                                             Collection<String> excludedLoggers) {
        return new ErrorReportHandler(collector, excludedLoggers);
    }

    @ApiStatus.Internal
    public static void reloadErrorReportExclusions(Handler handler, Collection<String> excludedLoggers) {
        if (handler instanceof ErrorReportHandler capture) {
            capture.excludedLoggers = Set.copyOf(excludedLoggers);
        }
    }

    static final class ErrorReportHandler extends Handler {
        private final Supplier<ErrorReportCollector> collector;
        private volatile Set<String> excludedLoggers;
        private final ThreadLocal<Boolean> publishing = ThreadLocal.withInitial(() -> false);

        private ErrorReportHandler(Supplier<ErrorReportCollector> collector, Collection<String> excludedLoggers) {
            this.collector = collector;
            this.excludedLoggers = Set.copyOf(excludedLoggers);
            setLevel(Level.SEVERE);
        }

        @Override
        public void publish(LogRecord record) {
            if (record == null || record.getThrown() == null || record instanceof DirectErrorReportRecord
                    || !isLoggable(record) || publishing.get() || excluded(record.getLoggerName(), excludedLoggers)) {
                return;
            }
            publishing.set(true);
            try {
                ErrorReportCollector target = collector.get();
                if (target != null) {
                    Throwable failure = record.getThrown();
                    target.reportError(failure, extractModuleFromSource(determineLogSource(record)),
                            inferTriggerFromStackTrace(failure));
                }
            } catch (RuntimeException ignored) {
                // A reporting failure must not break the original logging call or report itself.
            } finally {
                publishing.remove();
            }
        }

        @Override
        public void flush() {
            // The collector owns any buffering.
        }

        @Override
        public void close() {
            // This handler owns no resources.
        }
    }

    /**
     * The handler the early capture replays its start-up records into when the stream starts
     * ({@code EarlyLogCapture#drainInto}, #487). It applies exactly the filters and mapping of
     * {@link #publish(LogRecord)}, but hands each record to
     * {@link UltiPanelLogTransmitter#replayLog} instead of {@link UltiPanelLogTransmitter#sendLog},
     * so the replay is delivered in chunked messages even when live batching is off (as of 6.3.0). It is
     * never attached to a logger.
     *
     * @return a handler that replays into this handler's transmitter
     */
    public Handler replayHandler() {
        return new Handler() {
            @Override
            public void publish(LogRecord record) {
                SystemLogHandler.this.publish(record, true);
            }

            @Override
            public void flush() {
                // Nothing buffered here; the transmitter holds the replayed records.
            }

            @Override
            public void close() {
                // Nothing to release.
            }
        };
    }

    private void publish(LogRecord record, boolean replayed) {
        // Gate-2 finding (round 9): reentrancy guard -- see PUBLISHING's own javadoc. Checked
        // before shouldProcessRecord() so a re-entrant call is dropped as cheaply as possible.
        if (Boolean.TRUE.equals(PUBLISHING.get())) {
            return;
        }

        // Check whether this log record should be processed
        if (!shouldProcessRecord(record)) {
            return;
        }

        PUBLISHING.set(true);
        try {
            // Map the log level
            String level = mapLogLevel(record.getLevel());

            // Check whether the level is enabled for panel delivery. A line about the panel
            // connection itself is never sent back to the panel (as of 6.3.0): the panel's error
            // reply to a rejected message, logged and streamed, is rejected again and replied to
            // again -- a feedback loop measured at 42,066 lines in one run. See PanelConnectionLog
            // for why a mark on the record, not the logger-name filter, catches it.
            if (enabledLevels.contains(level) && !PanelConnectionLog.isPanelConnectionRecord(record)) {
                // Format the message and send the log
                String source = determineLogSource(record);
                String message = formatLogMessage(record);
                if (replayed) {
                    logTransmitter.replayLog(level, message, source, record.getThrown(), record.getMillis());
                } else {
                    logTransmitter.sendLog(level, message, source, record.getThrown());
                }
            }

        } catch (Exception e) {
            reportPublishFailure(e);
        } finally {
            PUBLISHING.set(false);
        }
    }

    /**
     * Reports a failure to handle a record (#584). It used to be printed to {@code System.err} to
     * avoid a logging loop, but on Paper standard error is not a way around the logger:
     * {@code SysoutCatcher} re-logs the line through the plugin logger, unmarked, back into this
     * handler. It is logged as a panel-connection line instead, which the stream never carries;
     * it is called while {@link #PUBLISHING} is still set, so the copy that reaches this handler is
     * dropped by the re-entry guard as well, and the console shows the line. A failure of the
     * logger itself is ignored: a log line must never break the logging call that produced it.
     */
    // PMD.AvoidCatchingGenericException: any handler of the plugin logger may throw, and JUL does
    // not catch what a handler throws.
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static void reportPublishFailure(Exception failure) {
        try {
            PanelConnectionLog.log(Level.WARNING,
                    FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_RECORD_FAILED, Arg.string("error", String.valueOf(failure.getMessage()))));
        } catch (RuntimeException ignored) {
            // Nowhere left to report it.
        }
    }

    /**
     * Checks whether this log record should be processed.
     */
    private boolean shouldProcessRecord(LogRecord record) {
        return isLoggable(record) && !excluded(record.getLoggerName(), excludedLoggers);
    }

    private static boolean excluded(String loggerName, Collection<String> excludedLoggers) {
        if (loggerName != null) {
            for (String excluded : excludedLoggers) {
                if (loggerName.startsWith(excluded)) {
                    return true;
                }
            }
        }

        // Avoid processing UltiPanel's own log-transmission logs, to prevent a loop. The WebSocket
        // library the panel connection runs on logs through SLF4J, which reaches this handler only
        // through the console mirror (ConsoleMirror, as of 6.3.0); its lines are about the panel
        // connection itself and are never sent back over it.
        return loggerName != null && (
            loggerName.contains("UltiPanelLogTransmitter") ||
            loggerName.contains("SystemLogHandler") ||
            loggerName.contains("WebSocketClient") ||
            loggerName.startsWith("org.java_websocket")
        );
    }
    
    /**
     * Maps a Java log level to the UltiPanel level vocabulary.
     */
    private String mapLogLevel(Level level) {
        if (level.intValue() >= Level.SEVERE.intValue()) {
            return "error";
        } else if (level.intValue() >= Level.WARNING.intValue()) {
            return "warning";
        } else if (level.intValue() >= Level.INFO.intValue()) {
            return "info";
        } else {
            return "debug";
        }
    }
    
    /**
     * Formats a log message.
     */
    private String formatLogMessage(LogRecord record) {
        String message = record.getMessage();

        if (message == null) {
            message = "";
        }

        // If parameters are present, format the message with them
        if (record.getParameters() != null && record.getParameters().length > 0) {
            try {
                message = String.format(message, record.getParameters());
            } catch (Exception e) {
                // Formatting failed - fall back to the raw message plus the parameter values
                StringBuilder sb = new StringBuilder(message);
                sb.append(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_PARAMETERS));
                for (Object param : record.getParameters()) {
                    sb.append(param).append(", ");
                }
                if (sb.length() > 2) {
                    sb.setLength(sb.length() - 2); // Remove the trailing ", "
                }
                sb.append("]");
                message = sb.toString();
            }
        }
        
        return message;
    }
    
    /**
     * Determines the log-source identifier.
     */
    private static String determineLogSource(LogRecord record) {
        String loggerName = record.getLoggerName();

        // The root logger -- in Log4j, the one Paper's console sender writes every message it is
        // sent to (ConsoleMirror) -- is the server console itself.
        if (loggerName == null || loggerName.isEmpty()) {
            return "server";
        }

        // UltiTools-related log
        if (loggerName.startsWith("com.ultikits.ultitools")) {
            return "plugin:UltiTools";
        }

        // Plugin log
        if (loggerName.contains("plugin") || loggerName.startsWith("org.bukkit.plugin")) {
            String pluginName = extractPluginName(loggerName);
            return "plugin:" + pluginName;
        }

        // Server-core log
        if (isServerLogger(loggerName)) {
            return "server";
        }

        // Database-related log
        if (isDatabaseLogger(loggerName)) {
            return "database";
        }

        // Network-related log
        if (isNetworkLogger(loggerName)) {
            return "network";
        }

        // Everything else
        return "system";
    }

    private static boolean isServerLogger(String loggerName) {
        return loggerName.startsWith("net.minecraft") || loggerName.startsWith("org.bukkit")
                || loggerName.startsWith("org.spigotmc") || loggerName.startsWith("org.apache.logging")
                || loggerName.equals("Minecraft");
    }

    private static boolean isDatabaseLogger(String loggerName) {
        return loggerName.startsWith("com.zaxxer.hikari") || loggerName.startsWith("org.hibernate")
                || loggerName.contains("database") || loggerName.contains("mysql") || loggerName.contains("sqlite");
    }

    private static boolean isNetworkLogger(String loggerName) {
        return loggerName.contains("network") || loggerName.contains("netty") || loggerName.contains("http");
    }

    /**
     * Extracts a plugin name from a logger name.
     */
    private static String extractPluginName(String loggerName) {
        if (loggerName == null) {
            return "unknown";
        }

        // Try to extract the plugin name from the logger name
        String[] parts = loggerName.split("\\.");

        for (String part : parts) {
            // Skip common package-name prefixes
            if (!part.equals("org") && !part.equals("bukkit") && !part.equals("plugin") 
                && !part.equals("com") && !part.equals("github") && !part.equals("net")
                && !part.equals("java") && !part.equals("javax")) {

                // A non-standard package name found here is likely the plugin name
                return capitalizeFirst(part);
            }
        }

        return "unknown";
    }

    /**
     * Capitalizes the first letter.
     */
    private static String capitalizeFirst(String str) {
        if (str == null || str.isEmpty()) {
            return str;
        }
        return Character.toUpperCase(str.charAt(0)) + str.substring(1);
    }
    
    /**
     * Extract module name from the log source string (e.g., "plugin:UltiChat" -> "UltiChat").
     */
    private static String extractModuleFromSource(String source) {
        if (source != null && source.startsWith("plugin:")) {
            return source.substring("plugin:".length());
        }
        return source != null ? source : "unknown";
    }

    /**
     * Infer trigger context from exception stack trace.
     */
    private static TriggerContext inferTriggerFromStackTrace(Throwable throwable) {
        StackTraceElement[] frames = throwable.getStackTrace();
        for (StackTraceElement frame : frames) {
            String className = frame.getClassName();
            String methodName = frame.getMethodName();

            // Command execution
            if (className.contains("BaseCommandExecutor") && "executeCommand".equals(methodName)) {
                return TriggerContext.uncaught("command execution");
            }

            // Bukkit event handler
            if (className.contains("EventExecutor")) {
                return eventTrigger(frames);
            }

            // Scheduled task
            TriggerContext scheduled = scheduledTrigger(className, methodName);
            if (scheduled != null) {
                return scheduled;
            }
        }

        return TriggerContext.uncaught("unknown");
    }

    private static TriggerContext eventTrigger(StackTraceElement[] frames) {
        for (StackTraceElement frame : frames) {
            String eventName = frame.getClassName();
            if (eventName.endsWith("Event") || eventName.contains(".event.")) {
                return TriggerContext.event(eventName.substring(eventName.lastIndexOf('.') + 1));
            }
        }
        return TriggerContext.event("unknown");
    }

    private static TriggerContext scheduledTrigger(String className, String methodName) {
        if ("com.ultikits.ultitools.scheduling.internal.TaskRecord".equals(className)
                && "executeClaimed".equals(methodName)) {
            return TriggerContext.scheduled("Scheduler");
        }
        if (className.contains("BukkitRunnable") && "run".equals(methodName)) {
            return TriggerContext.scheduled("BukkitRunnable");
        }
        if (className.contains("CraftScheduler") || className.contains("ScheduledTask")) {
            return TriggerContext.scheduled("ScheduledTask");
        }
        return null;
    }

    /**
     * Adds an enabled log level.
     */
    public void addEnabledLevel(String level) {
        if (level != null) {
            enabledLevels.add(level.toLowerCase());
            syncHandlerLevelWithEnabledLevels();
        }
    }

    /**
     * Removes an enabled log level.
     */
    public void removeEnabledLevel(String level) {
        if (level != null) {
            enabledLevels.remove(level.toLowerCase());
            syncHandlerLevelWithEnabledLevels();
        }
    }

    /**
     * Adds an excluded logger.
     */
    public void addExcludedLogger(String loggerName) {
        if (loggerName != null) {
            excludedLoggers.add(loggerName);
        }
    }

    /**
     * Removes an excluded logger.
     */
    public void removeExcludedLogger(String loggerName) {
        if (loggerName != null) {
            excludedLoggers.remove(loggerName);
        }
    }

    @Override
    public void flush() {
        // Flush the log transmitter
        if (logTransmitter != null) {
            logTransmitter.flushLogs();
        }
    }

    @Override
    public void close() throws SecurityException {
        // Flush any remaining logs on close
        flush();
    }

    /**
     * Gets a configuration-info string.
     */
    public String getConfigurationInfo() {
        StringBuilder sb = new StringBuilder();
        sb.append(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_SUMMARY_TITLE)).append("\n");
        sb.append(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_SUMMARY_MINIMUM_LEVEL)).append(minimumLevel).append("\n");
        sb.append(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_SUMMARY_ENABLED_LEVELS)).append(enabledLevels).append("\n");
        sb.append(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_SUMMARY_EXCLUDED_LOGGERS)).append(excludedLoggers.size()).append("\n");
        sb.append(FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_SUMMARY_TRANSMITTER)).append(logTransmitter != null ? FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_SUMMARY_CONNECTED) : FrameworkMessages.plain(HandlerKeys.PANEL_SYSLOG_SUMMARY_NOT_CONNECTED));
        return sb.toString();
    }
}
