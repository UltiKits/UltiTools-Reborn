package com.ultikits.ultitools.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Keep this capture on the test instance and close it in teardown or a finally block.
 * LogManager can drop a named logger before the class under test initializes, so each
 * cleanup action holds the original logger until it removes the handler.
 */
public final class TestLogCapture implements AutoCloseable {
    private final List<Runnable> cleanup = new ArrayList<>();

    public void attach(Class<?> source, Handler handler) {
        attach(Logger.getLogger(source.getName()), handler);
    }

    private void attach(Logger logger, Handler handler) {
        logger.addHandler(handler);
        cleanup.add(() -> logger.removeHandler(handler));
    }

    public void attachAtAllLevels(Class<?> source, Handler handler) {
        Logger logger = Logger.getLogger(source.getName());
        Level previous = logger.getLevel();
        logger.setLevel(Level.ALL);
        cleanup.add(() -> logger.setLevel(previous));
        attach(logger, handler);
    }

    @Override
    public void close() {
        for (Runnable action : cleanup.reversed()) {
            action.run();
        }
        cleanup.clear();
    }
}
