package com.ultikits.ultitools.stub;

import java.net.InetSocketAddress;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.java_websocket.WebSocket;
import org.java_websocket.server.WebSocketServer;

/** Loopback servers can lose a write notification when Java-WebSocket 1.6.0 finishes a batch. */
public abstract class TestWebSocketServer extends WebSocketServer {
    protected TestWebSocketServer(InetSocketAddress address) {
        super(address);
    }

    protected TestWebSocketServer(InetSocketAddress address, int decoders) {
        super(address, decoders);
    }

    @Override
    public final void run() {
        try (var timer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory())) {
            timer.scheduleWithFixedDelay(this::resumeWrites, 100, 100, TimeUnit.MILLISECONDS);
            super.run();
        }
    }

    // Only restore write interest. Re-sending a frame could hide a protocol error.
    private void resumeWrites() {
        for (WebSocket connection : getConnections()) {
            if (connection.hasBufferedData()) {
                onWriteDemand(connection);
            }
        }
    }
}
