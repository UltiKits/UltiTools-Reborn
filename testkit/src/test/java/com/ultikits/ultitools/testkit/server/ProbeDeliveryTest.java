package com.ultikits.ultitools.testkit.server;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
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

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Install the fake network calls without starting Paper.
    private static void set(Object target, String name, Object value) throws ReflectiveOperationException {
        var field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
