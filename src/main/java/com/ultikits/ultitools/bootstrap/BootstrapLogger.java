package com.ultikits.ultitools.bootstrap;

import java.util.List;
import java.util.logging.Formatter;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import net.kyori.adventure.text.logger.slf4j.ComponentLogger;

/** Keeps the module JUL contract while routing early output through Paper's bootstrap logger. */
final class BootstrapLogger extends Logger {
    /** The names the framework's static loggers use: its package, for every logger below it, and ModuleClassPath's. */
    private static final List<String> FRAMEWORK_LOGGERS = List.of("com.ultikits.ultitools", "UltiTools");
    /** The redirected loggers. Held here because java.util.logging would let them go, with their handlers. */
    private static List<Redirect> redirects = List.of();

    private BootstrapLogger(String name) {
        super(name, null);
        setLevel(Level.ALL);
    }

    static Logger paper(ComponentLogger target) {
        BootstrapLogger logger = new BootstrapLogger("UltiTools");
        logger.setUseParentHandlers(false);
        logger.addHandler(new PaperHandler(target));
        return logger;
    }

    static Logger module(Logger parent, String name) {
        BootstrapLogger logger = new BootstrapLogger("UltiTools/" + name);
        logger.setParent(parent);
        return logger;
    }

    /**
     * Sends the framework's static loggers to Paper's bootstrap logger. Paper connects java.util.logging to its log file
     * only when the server starts; until then a line written there is on the console only (#2043). An earlier redirect
     * is undone first.
     */
    static synchronized void redirectFrameworkLoggers(ComponentLogger target) {
        restoreFrameworkLoggers();
        redirects = FRAMEWORK_LOGGERS.stream().map(name -> Redirect.to(Logger.getLogger(name), target)).toList();
    }

    /** Puts the framework's static loggers back as they were; does nothing when they are not redirected. */
    static synchronized void restoreFrameworkLoggers() {
        redirects.forEach(Redirect::undo);
        redirects = List.of();
    }

    private record Redirect(Logger logger, Handler handler, boolean usedParentHandlers) {
        static Redirect to(Logger logger, ComponentLogger target) {
            var redirect = new Redirect(logger, new PaperHandler(target), logger.getUseParentHandlers());
            logger.addHandler(redirect.handler());
            logger.setUseParentHandlers(false);
            return redirect;
        }

        void undo() {
            logger.removeHandler(handler);
            logger.setUseParentHandlers(usedParentHandlers);
        }
    }

    private static final class PaperHandler extends Handler {
        private final ComponentLogger target;
        private final Formatter messages = new Formatter() {
            @Override public String format(LogRecord record) { return formatMessage(record); }
        };

        PaperHandler(ComponentLogger target) {
            this.target = target;
        }

        @Override
        public void publish(LogRecord record) {
            if (!isLoggable(record)) {
                return;
            }
            String message = record.getMessage() == null ? "" : messages.format(record);
            String name = record.getLoggerName();
            if (name != null && name.startsWith("UltiTools/")) {
                message = "[" + name + "] " + message;
            }
            Throwable failure = record.getThrown();
            int level = record.getLevel().intValue();
            if (level >= Level.SEVERE.intValue()) {
                target.error(message, failure);
            } else if (level >= Level.WARNING.intValue()) {
                target.warn(message, failure);
            } else if (level >= Level.INFO.intValue()) {
                target.info(message, failure);
            } else if (level >= Level.FINE.intValue()) {
                target.debug(message, failure);
            } else {
                target.trace(message, failure);
            }
        }

        @Override public void flush() { /* Paper owns the destination and its buffers. */ }
        @Override public void close() { /* Paper owns the destination's lifetime. */ }
    }
}
