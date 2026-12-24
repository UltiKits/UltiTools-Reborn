package org.apache.logging.log4j.core.async;

import org.apache.logging.log4j.core.LoggerContext;

/**
 * Test stand-in for a server started with Log4j's asynchronous context: it is recognised by its package, and the real
 * {@code AsyncLoggerContext} needs the LMAX Disruptor, which neither Paper nor the tests ship.
 */
public class StubAsyncLoggerContext extends LoggerContext {

    public StubAsyncLoggerContext(String name) {
        super(name);
    }
}
