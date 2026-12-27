package com.ultikits.ultitools.services.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.utils.TestHelper;

/** The threads and the number of asynchronous emails, with a local server that keeps connections open. */
@DisplayName("Asynchronous mail runs on the framework's own threads")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class DefaultEmailPoolTest {
    private static final String RECIPIENT = "user@example.invalid";

    private final DefaultEmailService service = new DefaultEmailService();
    private final List<Thread> senders = new CopyOnWriteArrayList<>();
    private final Handler recorder = new Handler() {
        @Override
        public void publish(LogRecord line) {
            senders.add(Thread.currentThread());
        }

        @Override
        public void flush() {
            // Nothing is buffered.
        }

        @Override
        public void close() {
            // Nothing to release.
        }
    };
    private UltiTools plugin;

    @BeforeEach
    void start() {
        plugin = TestHelper.mockUltiToolsInstance();
        Logger.getLogger(DefaultEmailService.class.getName()).addHandler(recorder);
    }

    @AfterEach
    void stop() {
        Logger.getLogger(DefaultEmailService.class.getName()).removeHandler(recorder);
    }

    /** The three asynchronous methods. */
    enum AsyncSend {
        TEXT(service -> service.sendEmailAsync(RECIPIENT, "Subject", "Text")),
        HTML(service -> service.sendHtmlEmailAsync(RECIPIENT, "Subject", "<p>Text</p>")),
        CODE(service -> service.sendVerificationCodeEmailAsync(RECIPIENT, "123456", "Test", 5));

        final Function<DefaultEmailService, CompletableFuture<Boolean>> call;

        AsyncSend(Function<DefaultEmailService, CompletableFuture<Boolean>> call) {
            this.call = call;
        }
    }

    @ParameterizedTest
    @EnumSource
    void eachMethodSendsOnAMailThread(AsyncSend method) throws Exception {
        CompletableFuture<Boolean> mail;
        try (var server = new HoldingServer()) {
            configure(server, 60_000);
            mail = method.call.apply(service);
            server.awaitConnections(1);
        }
        assertAllFail(List.of(mail));
        assertSentOnMailThreads(1);
    }

    @Test
    void atMostFourMailsAreSentAtOnce() throws Exception {
        List<CompletableFuture<Boolean>> mails = new ArrayList<>();
        try (var server = new HoldingServer()) {
            configure(server, 60_000);
            for (int i = 0; i < 4; i++) {
                for (AsyncSend method : AsyncSend.values()) {
                    mails.add(method.call.apply(service));
                }
            }
            server.awaitConnections(4);
            Thread.sleep(500); // Time for a fifth connection to appear.

            assertThat(server.connections).hasSize(4);
        }
        assertAllFail(mails);
        assertSentOnMailThreads(mails.size());
    }

    /** Each failed email logs one line on the thread that sent it. */
    private void assertSentOnMailThreads(int mails) {
        assertThat(senders).hasSize(mails).allSatisfy(thread -> {
            assertThat(thread.getName()).startsWith("UltiTools-Mail-");
            assertThat(thread.isDaemon()).isTrue();
            assertThat(thread.getContextClassLoader()).isSameAs(ClassLoader.getSystemClassLoader());
        });
    }

    @Test
    void aCallbackCanSendAnotherMailAndWaitForIt() throws Exception {
        List<CompletableFuture<Boolean>> chains = new ArrayList<>();
        var callbacks = new CountDownLatch(4);
        try (var server = new HoldingServer()) {
            configure(server, 60_000);
            for (int i = 0; i < 4; i++) {
                chains.add(service.sendEmailAsync(RECIPIENT, "First", "Text").thenApply(sent -> {
                    callbacks.countDown();
                    awaitAll(callbacks);
                    return service.sendEmailAsync(RECIPIENT, "Second", "Text").join();
                }));
            }
            server.awaitConnections(4);
        }
        // The server is gone, so the first four emails end together and each callback sends the next one.
        assertAllFail(chains);
        assertThat(callbacks.getCount()).as("callbacks still missing").isZero();
        assertThat(service.sendEmailAsync(RECIPIENT, "Last", "Text")).succeedsWithin(20, TimeUnit.SECONDS);
    }

    private static void awaitAll(CountDownLatch latch) {
        try {
            assertThat(latch.await(20, TimeUnit.SECONDS)).as("four callbacks at the same time").isTrue();
        } catch (InterruptedException interrupted) {
            throw new IllegalStateException(interrupted);
        }
    }

    @Test
    void anEndedConnectionLeavesNoThreadBehind() throws Exception {
        Set<Thread> before = Thread.getAllStackTraces().keySet();
        try (var server = new HoldingServer()) {
            configure(server, 300);
            plugin.getConfig().set("email.smtp.ssl", true);
            for (int i = 0; i < 3; i++) {
                assertThat(service.sendEmail(RECIPIENT, "Subject", "Text")).isFalse();
                assertAllFail(List.of(service.sendEmailAsync(RECIPIENT, "Subject", "Text")));
                assertThat(service.testConnection()).isFalse();
            }
            assertThat(server.connections).as("connections that ended").hasSizeGreaterThanOrEqualTo(9);
        }
        assertThat(Thread.getAllStackTraces().keySet())
                .filteredOn(thread -> !before.contains(thread) && !thread.isDaemon())
                .extracting(Thread::getName).noneMatch(name -> name.startsWith("pool-"));
    }

    private static void assertAllFail(List<CompletableFuture<Boolean>> mails) {
        assertThat(mails).allSatisfy(mail -> assertThat(mail).succeedsWithin(30, TimeUnit.SECONDS).isEqualTo(false));
    }

    private void configure(HoldingServer server, int readTimeout) {
        var config = new YamlConfiguration();
        config.set("email.enable", true);
        config.set("email.smtp.host", "localhost");
        config.set("email.smtp.port", server.listener.getLocalPort());
        config.set("email.smtp.starttls", false);
        config.set("email.smtp.username", "sender@example.invalid");
        config.set("email.smtp.password", "test-password");
        config.set("email.smtp.readTimeout", readTimeout);
        when(plugin.getConfig()).thenReturn(config);
    }

    /** Accepts connections and keeps them open until it is closed. */
    private static final class HoldingServer implements AutoCloseable {
        final List<Socket> connections = new CopyOnWriteArrayList<>();
        // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- loopback test server.
        final ServerSocket listener = new ServerSocket(0, 500, InetAddress.getByName("localhost"));
        private final Thread acceptor;

        HoldingServer() throws IOException {
            acceptor = Thread.ofVirtual().start(() -> {
                while (!listener.isClosed()) {
                    try {
                        connections.add(listener.accept());
                    } catch (SocketException closed) {
                        // The test ended; the loop condition sees it.
                    } catch (IOException failure) {
                        throw new IllegalStateException(failure);
                    }
                }
            });
        }

        void awaitConnections(int count) throws InterruptedException {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (connections.size() < count) {
                assertThat(System.nanoTime() - end).as("waiting for %s connections", count).isNegative();
                Thread.sleep(10);
            }
        }

        @Override
        public void close() throws IOException, InterruptedException {
            listener.close();
            acceptor.join(); // It can still accept one more connection after the listener is closed.
            for (Socket connection : connections) {
                connection.close();
            }
        }
    }
}
