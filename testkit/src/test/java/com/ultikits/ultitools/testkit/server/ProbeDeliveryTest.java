package com.ultikits.ultitools.testkit.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class ProbeDeliveryTest {
    @Test
    void leaveDrainsNetworkBeforeClosing() throws ReflectiveOperationException {
        var client = mock(ProbeClient.class, CALLS_REAL_METHODS);
        var paper = mock(PaperInternals.class);
        set(client, "paper", paper);
        set(client, "connection", "client");
        set(client, "serverSide", "server");
        List<Object> calls = new ArrayList<>();
        try (var loop = Executors.newSingleThreadExecutor()) {
            set(paper, "channel", (PaperReflection.Call) (side, args) -> side);
            set(paper, "eventLoop", (PaperReflection.Call) (side, args) -> {
                loop.submit(() -> calls.add(side));
                return loop;
            });
            set(paper, "close", (PaperReflection.Call) (side, args) -> calls.add("close"));
            set(paper, "isConnected", (PaperReflection.Call) (side, args) -> false);
            client.leave();
            assertThat(calls).containsExactly("client", "server", "client", "close");
        }
    }

    /** Netty's in-memory channel drops the packet with the reason if the client is writing when the server closes. */
    @Test
    void aKickWhosePacketWasLostIsReadFromTheServersConnection() throws Exception {
        Map<Object, Object> storedLast = new ConcurrentHashMap<>();
        try (var loop = Executors.newSingleThreadExecutor()) {
            var client = closedClient(loop, storedLast);
            assertThat(client.status(false)).as("no side gave a reason")
                    .startsWith("disconnected: the connection was closed\n");

            storedLast.put("server", "Removed by the test");
            assertThat(client.status(false)).startsWith("disconnected: Removed by the test\n");
            assertThatThrownBy(() -> client.offers("stop")).hasMessage("Kicked is disconnected: Removed by the test");
        }
    }

    /** The server only sees a closed channel then, and has no reason to store. */
    @Test
    void aClientThatCannotDecodeAPacketNamesThat() throws Exception {
        try (var loop = Executors.newSingleThreadExecutor()) {
            var client = closedClient(loop, Map.of("client", "Internal Exception: DecoderException"));
            assertThat(client.status(false)).startsWith("disconnected: Internal Exception: DecoderException\n");
            assertThatThrownBy(() -> client.offers("stop"))
                    .hasMessage("Kicked is disconnected: Internal Exception: DecoderException");
        }
    }

    /** A client that read no reason; each side's network thread closed the channel and stores its reason after that. */
    private static ProbeClient closedClient(ExecutorService loop, Map<Object, Object> storedLast)
            throws ReflectiveOperationException {
        var client = mock(ProbeClient.class, CALLS_REAL_METHODS);
        var paper = mock(PaperInternals.class);
        set(client, "name", "Kicked");
        set(client, "paper", paper);
        set(client, "connection", "client");
        set(client, "serverSide", "server");
        Map<Object, Object> details = new ConcurrentHashMap<>();
        set(paper, "channel", (PaperReflection.Call) (side, args) -> side);
        set(paper, "eventLoop", (PaperReflection.Call) (side, args) -> {
            loop.submit(() -> details.putAll(storedLast));
            return loop;
        });
        set(paper, "isConnected", (PaperReflection.Call) (side, args) -> false);
        set(paper, "disconnectionDetails", (PaperReflection.Call) (side, args) -> details.get(side));
        set(paper, "detailsReason", (PaperReflection.Call) (from, args) -> from);
        set(paper, "plainText", (PaperReflection.Call) (reason, args) -> reason);
        return client;
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Install the fake network calls without starting Paper.
    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
