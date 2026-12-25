package com.ultikits.ultitools.manager;

import java.io.File;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Lets the wiring tests in {@code utils} build and read a real {@link ServerMonitorManager} without widening its
 * package-private sampling hooks.
 */
public final class OutboundTestAccess {

    private static volatile ServerMonitorManager last;

    private OutboundTestAccess() {
    }

    /** @return a fresh monitor, remembered for {@link #currentTps()} */
    public static ServerMonitorManager newMonitor() {
        ServerMonitorManager monitor = new ServerMonitorManager(System::currentTimeMillis, () -> false);
        last = monitor;
        return monitor;
    }

    /**
     * @param error an exception
     * @return the group key the error-report collector files it under
     */
    public static String fingerprintOf(Throwable error) {
        return ErrorReportCollector.fingerprintOf(error);
    }

    /** @return the transfers of one connection as {@link RemoteRequestHandlers#transfers} builds them, on this clock */
    public static RemoteFileTransfers transfers(File serverRoot, Consumer<RemoteActionLog.Entry> actionLog,
                                                LongSupplier clock) {
        return new RemoteFileTransfers(
                new RemoteFileOperations(new FileOperationManager(), serverRoot, actionLog).changes(), clock);
    }

    /** @return how many transfers hold a place and their content */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // reads the one table of open transfers
    public static int openTransfers(RemoteFileTransfers transfers) {
        try {
            Field open = RemoteFileTransfers.class.getDeclaredField("open");
            open.setAccessible(true);
            return ((Map<?, ?>) open.get(transfers)).size();
        } catch (ReflectiveOperationException changed) {
            throw new AssertionError(changed);
        }
    }

    /** @return the one-minute TPS the last created monitor reports */
    public static double currentTps() {
        return last.getCurrentTPS();
    }
}
