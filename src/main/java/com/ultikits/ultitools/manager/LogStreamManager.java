package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.handler.ConsoleMirror;
import com.ultikits.ultitools.handler.SystemLogHandler;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.text.Arg;
import org.bukkit.Bukkit;
import org.bukkit.event.Listener;

import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Logger;
import org.jetbrains.annotations.ApiStatus;

/**
 * Log stream manager.
 * Responsible for monitoring server logs in real time and transmitting them to UltiPanel via WebSocket.
 *
 * @author UltiKits
 * @version 2.0.0
 */
@ApiStatus.Internal
public class LogStreamManager implements Listener {

    private static LogStreamManager instance;
    private static Handler errorCapture;

    private final Logger logger;

    private LogStreamManager(UltiTools framework) {
        this.logger = framework.getLogger();
        // Register the event listener
        try {
            Bukkit.getPluginManager().registerEvents(this, framework);
        } catch (Exception e) {
            logger.warning(FrameworkMessages.plain(ManagerKeys.PANEL_LOG_STREAM_LISTENER_FAILED,
                    Arg.string("error", String.valueOf(e.getMessage()))));
        }
    }

    /**
     * Attaches error capture before plugin enable and ensures console mirroring for either enabled feed.
     * Local capture does not depend on the capabilities accepted by the panel.
     *
     * @param framework the loading framework instance
     * @since 7.7.0
     */
    public static synchronized void startErrorCapture(UltiTools framework) {
        var config = framework.getConfig();
        var excluded = config == null ? List.<String>of() : config.getStringList("ultipanel.logging.excluded-loggers");
        if (errorCapture == null) {
            errorCapture = SystemLogHandler.errorReportHandler(framework::getErrorReportCollector, excluded);
            Logger.getLogger("").addHandler(errorCapture);
        } else {
            SystemLogHandler.reloadErrorReportExclusions(errorCapture, excluded);
        }
        ErrorReportCollector collector = framework.getErrorReportCollector();
        boolean logsEnabled = Capability.LOGS.isEnabled();
        EarlyLogCapture.reloadExclusions(excluded);
        ensureConsoleMirror(logsEnabled, collector != null && collector.isEnabled());
    }

    /** Retries the mirror while capture is active; a late welcome cannot reinstall it after reset. */
    static synchronized void ensureConsoleMirror(boolean logsEnabled, boolean reportingEnabled) {
        if (errorCapture != null && (logsEnabled || reportingEnabled)) {
            ConsoleMirror.install();
        }
    }

    /** Returns the manager, creating it during framework enable. */
    public static synchronized LogStreamManager getInstance() {
        if (instance == null) {
            UltiTools framework = UltiTools.getInstance();
            if (framework == null) {
                throw new IllegalStateException("UltiTools is not loaded");
            }
            startErrorCapture(framework);
            instance = new LogStreamManager(framework);
        }
        return instance;
    }

    /** Discards the manager and detaches its error capture at the end of the framework's lifetime. */
    @ApiStatus.Internal
    public static synchronized void reset() {
        if (errorCapture != null) {
            Logger.getLogger("").removeHandler(errorCapture);
            errorCapture = null;
        }
        instance = null;
        ConsoleMirror.uninstall();
    }

    /**
     * Stops the live log stream. JUL error capture stays attached until the final {@link #reset()},
     * including after the collector's deduplication scheduler stops. While still linked, a late
     * error can enter the bounded queue but is not delivered after the cloud connection shuts down.
     */
    public void shutdown() {
        detachAllSystemLogHandlers();

        logger.info("[UltiPanel] LogStreamManager shutdown");
    }

    /**
     * Detaches every one of this framework's {@link SystemLogHandler} instances from the JVM
     * root logger.
     * <p>
     * Deliberately scans by type and removes every instance, rather than only removing {@code
     * this.systemLogHandler}: before this method existed, every successful reconnect attached
     * one more to the root logger, the field could only ever hold onto the last one, and the
     * previously-leaked ones had no reference pointing at them any more and so could never be
     * detached. Only a type-based scan can clean up the whole historical backlog at once, and
     * that is also the only formulation under which the acceptance criterion "handler count is
     * always 1" can hold. See issue #181.
     */
    private void detachAllSystemLogHandlers() {
        try {
            Logger rootLogger = Logger.getLogger("");
            for (java.util.logging.Handler handler : rootLogger.getHandlers()) {
                if (handler instanceof SystemLogHandler) {
                    rootLogger.removeHandler(handler);
                }
            }
        } catch (Exception e) {
            logger.warning("Error removing log handler: " + e.getMessage());
        }
    }
}
