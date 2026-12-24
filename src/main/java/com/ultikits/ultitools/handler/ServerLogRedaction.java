package com.ultikits.ultitools.handler;

import java.beans.PropertyChangeListener;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;
import java.util.logging.Logger;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Marker;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.core.impl.LogEventFactory;
import org.apache.logging.log4j.message.Message;
import org.apache.logging.log4j.message.SimpleMessage;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.websocket.SensitiveCommandRegistry;

/**
 * Keeps the arguments of registered commands out of the server's own {@code issued server command} line
 * (as of 7.10.0).
 * <p>
 * <b>Which line.</b> Paper 26.3 logs {@code {} issued server command: {}} at {@code INFO}, with the player's name and
 * the command as parameters, from two classes: one for a command a player sends and one for a command on a sign the
 * player clicks. Only that line of those two loggers is looked at. The command in it is redacted with
 * {@link SensitiveCommandRegistry#redactCommandLine(String)}, so it changes only when the command that runs is
 * registered, or runs a registered one. A command that merely mentions a registered one, such as a private message, is
 * kept whole here, while the panel's log stream redacts it as free text.
 * <p>
 * <b>How.</b> Log4j creates each event through the {@link LogEventFactory} of the logger configuration that handles
 * it, on the thread that logs, before that configuration calls any appender. The factory is replaced by one that
 * passes on a redacted message and is otherwise the original. Every appender therefore receives the same event with
 * the same level, time and thread and without the typed text, whether it is asynchronous, belongs to another plugin or
 * was added later. A filter on the whole Log4j configuration runs before the event exists and still sees the original.
 * <p>
 * <b>Reconfiguration.</b> A new Log4j configuration, or a more specific logger added to the current one, brings its
 * own factory. The context reports both changes, and the factory is replaced again then. A line logged at the same
 * moment by another thread can still use the new configuration's own factory. The operator's file is never written.
 * <p>
 * <b>Asynchronous logger context.</b> When the whole Log4j context is asynchronous, the event does not come from the
 * factory. Nothing is installed then, the server logs as before, and one warning per server run says so. Asynchronous
 * loggers inside an ordinary context are covered.
 *
 * @since 7.10.0
 */
@ApiStatus.Internal
public final class ServerLogRedaction {

    /** The names of the loggers that write the line. */
    static final Set<String> COMMAND_LINE_LOGGERS = Set.of(
            "net.minecraft.server.network.ServerGamePacketListenerImpl",
            "net.minecraft.world.level.block.entity.SignBlockEntity");

    private static final String COMMAND_LINE = " issued server command: ";

    private static final Object LOCK = new Object();

    private static final PropertyChangeListener RECONFIGURED = event -> reattach();

    /** The Log4j context the redaction is installed in, or {@code null}. Guarded by {@link #LOCK}. */
    private static LoggerContext context;

    /** The registered commands while installed. Guarded by {@link #LOCK}. */
    private static SensitiveCommandRegistry commands;

    /** Whether a failed install was reported in this server run. Guarded by {@link #LOCK}. */
    private static boolean failureWarned;

    private ServerLogRedaction() {
    }

    /**
     * Installs the redaction for the framework's registry; does nothing when it is already installed or in an
     * in-process test boot, which has no Paper log.
     *
     * @return whether the redaction is installed afterwards
     */
    public static boolean install() {
        UltiTools instance = UltiTools.getInstance();
        SensitiveCommandRegistry registry = instance == null ? null : instance.getSensitiveCommandRegistry();
        if (registry == null || instance.isTestBoot()) {
            return false;
        }
        return install(() -> LogManager.getContext(LogManager.class.getClassLoader(), false), registry);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // a failure must not stop the framework from loading
    static boolean install(Supplier<org.apache.logging.log4j.spi.LoggerContext> server,
                           SensitiveCommandRegistry registry) {
        synchronized (LOCK) {
            if (context != null) {
                return true;
            }
            try {
                org.apache.logging.log4j.spi.LoggerContext found = server.get();
                // Compared by name, so that this check loads neither the async classes nor the LMAX Disruptor.
                if (!(found instanceof LoggerContext)
                        || found.getClass().getName().startsWith("org.apache.logging.log4j.core.async.")) {
                    warnOnce("unsupported Log4j context " + found.getClass().getName());
                    return false;
                }
                context = (LoggerContext) found;
                commands = registry;
                // Listening first: a configuration that arrives while attaching is then not missed.
                context.addPropertyChangeListener(RECONFIGURED);
                reattach();
            } catch (RuntimeException | LinkageError e) {
                warnOnce(e.toString());
                uninstall();
            }
            return context != null;
        }
    }

    /** Puts every original event factory back; does nothing when the redaction is not installed. */
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // also runs after a failed attach, for the same cause
    public static void uninstall() {
        synchronized (LOCK) {
            if (context == null) {
                return;
            }
            LoggerContext installed = context;
            context = null;
            commands = null;
            try {
                installed.removePropertyChangeListener(RECONFIGURED);
                Configuration configuration = installed.getConfiguration();
                detach(configuration.getRootLogger());
                configuration.getLoggers().values().forEach(ServerLogRedaction::detach);
                installed.updateLoggers();
            } catch (RuntimeException | LinkageError e) {
                warnOnce(e.toString());
            }
        }
    }

    /**
     * Whether the redaction is installed.
     *
     * @return whether the redaction is installed
     */
    public static boolean isInstalled() {
        synchronized (LOCK) {
            return context != null;
        }
    }

    /** Attaches to the current configuration. A failure must not reach the code that changed the configuration. */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private static void reattach() {
        synchronized (LOCK) {
            // A stopping context switches to an empty configuration, which has nothing to redact.
            if (context == null || context.isStopping()) {
                return;
            }
            try {
                attach();
            } catch (RuntimeException | LinkageError e) {
                warnOnce(e.toString());
                uninstall();
            }
        }
    }

    private static void attach() {
        boolean changed = false;
        for (String name : COMMAND_LINE_LOGGERS) {
            LoggerConfig handling = context.getConfiguration().getLoggerConfig(name);
            LogEventFactory current = handling.getLogEventFactory();
            if (!(current instanceof RedactingEventFactory)) {
                handling.setLogEventFactory(new RedactingEventFactory(current, commands));
                changed = true;
            }
        }
        if (changed) {
            // Makes the new factory visible to every logging thread. It also notifies the listener, which finds nothing
            // left to attach.
            context.updateLoggers();
        }
    }

    private static void detach(LoggerConfig configured) {
        if (configured.getLogEventFactory() instanceof RedactingEventFactory installed) {
            configured.setLogEventFactory(installed.original);
        }
    }

    private static void warnOnce(String reason) {
        UltiTools instance = UltiTools.getInstance();
        Logger logger = instance == null ? null : instance.getLogger();
        if (!failureWarned && logger != null) {
            failureWarned = true;
            logger.warning("Could not redact registered commands in the server log: " + reason + ". The server's own "
                    + "'issued server command' lines keep the arguments of commands such as /login.");
        }
    }

    /** Replaces the message of a command line that needs it, and leaves the rest to the original factory. */
    private static final class RedactingEventFactory implements LogEventFactory {

        private final LogEventFactory original;
        private final SensitiveCommandRegistry commands;

        RedactingEventFactory(LogEventFactory original, SensitiveCommandRegistry commands) {
            this.original = original;
            this.commands = commands;
        }

        @Override
        public LogEvent createEvent(String loggerName, Marker marker, String fqcn, Level level, Message data,
                                    List<Property> properties, Throwable t) {
            return original.createEvent(loggerName, marker, fqcn, level, redact(loggerName, data), properties, t);
        }

        @Override
        public LogEvent createEvent(String loggerName, Marker marker, String fqcn, StackTraceElement location,
                                    Level level, Message data, List<Property> properties, Throwable t) {
            return original.createEvent(loggerName, marker, fqcn, location, level, redact(loggerName, data),
                    properties, t);
        }

        /** The replacement holds finished text only, so an appender cannot read the command from its parameters. */
        private Message redact(String loggerName, Message data) {
            if (data == null || !COMMAND_LINE_LOGGERS.contains(loggerName)) {
                return data;
            }
            String text = data.getFormattedMessage();
            int marker = text == null ? -1 : text.indexOf(COMMAND_LINE);
            if (marker < 0) {
                return data;
            }
            int start = marker + COMMAND_LINE.length();
            String command = text.substring(start);
            String redacted = commands.redactCommandLine(command);
            return redacted.equals(command) ? data : new SimpleMessage(text.substring(0, start) + redacted);
        }
    }
}
