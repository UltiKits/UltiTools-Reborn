package com.ultikits.ultitools.services.impl;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.utils.TestHelper;

/** The service against local mail servers while the settings change, as {@code /ul reload} changes them. */
@DisplayName("Sending and the connection test both use the current mail settings (#2026)")
@Timeout(value = 60, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class DefaultEmailReloadTest {
    private static final String RECIPIENT = "user@example.invalid";

    private final DefaultEmailService service = new DefaultEmailService();
    private final List<String> log = new CopyOnWriteArrayList<>();
    private final Handler recorder = new Handler() {
        @Override
        public void publish(LogRecord line) {
            log.add(new SimpleFormatter().format(line));
        }

        @Override
        public void flush() {
            // Every line is kept at once.
        }

        @Override
        public void close() {
            // Nothing to release.
        }
    };
    private UltiTools plugin;

    @BeforeEach
    void start() {
        // The published instance, not a static mock, which an async send on another thread would not see.
        plugin = TestHelper.mockUltiToolsInstance();
        Logger.getLogger(DefaultEmailService.class.getName()).addHandler(recorder);
    }

    @AfterEach
    void stop() {
        Logger.getLogger(DefaultEmailService.class.getName()).removeHandler(recorder);
        assertThat(log).as("no line shows a password").noneMatch(line -> line.contains("secret"));
        assertThat(String.valueOf(service.getLastError())).doesNotContain("secret");
    }

    @Test
    void anotherServerIsUsedForSendingAndForTheTest() throws Exception {
        try (var first = new MailServer(); var second = new MailServer()) {
            configure(first, "old@example.invalid", "old-secret");
            assertThat(service.sendEmail(RECIPIENT, "One", "Text")).as(service.getLastError()).isTrue();

            configure(second, "new@example.invalid", "new-secret");
            assertThat(service.testConnection()).as(service.getLastError()).isTrue();
            assertThat(service.sendEmail(RECIPIENT, "Two", "Text")).as(service.getLastError()).isTrue();

            assertThat(first.logins).containsExactly("old@example.invalid old-secret");
            assertThat(first.senders).containsExactly("old@example.invalid");
            assertThat(second.logins).containsExactly("new@example.invalid new-secret", "new@example.invalid new-secret");
            assertThat(second.senders).containsExactly("new@example.invalid");
        }
    }

    @Test
    void anotherPasswordOnTheSameServerIsUsedForSending() throws Exception {
        try (var server = new MailServer()) {
            server.password = "new-secret";
            configure(server, "sender@example.invalid", "old-secret");
            assertThat(service.testConnection()).isFalse();
            assertThat(service.sendEmail(RECIPIENT, "One", "Text")).isFalse();
            assertThat(service.getLastError()).startsWith("Failed to send email: ").doesNotContain("secret");

            configure(server, "sender@example.invalid", "new-secret");
            assertThat(service.testConnection()).as(service.getLastError()).isTrue();
            assertThat(service.sendEmail(RECIPIENT, "Two", "Text")).as(service.getLastError()).isTrue();
            assertThat(server.senders).containsExactly("sender@example.invalid");
        }
    }

    @Test
    void anEmailBeingSentKeepsTheSettingsItStartedWith() throws Exception {
        try (var first = new MailServer(); var second = new MailServer()) {
            first.release = new CountDownLatch(1);
            configure(first, "old@example.invalid", "old-secret");
            var sending = service.sendEmailAsync(RECIPIENT, "One", "Text");
            assertThat(first.connected.await(20, TimeUnit.SECONDS)).isTrue();

            configure(second, "new@example.invalid", "new-secret");
            assertThat(service.sendEmail(RECIPIENT, "Two", "Text")).as(service.getLastError()).isTrue();
            first.release.countDown();

            assertThat(sending.get(20, TimeUnit.SECONDS)).as(service.getLastError()).isTrue();
            assertThat(first.logins).containsExactly("old@example.invalid old-secret");
            assertThat(first.senders).containsExactly("old@example.invalid");
            assertThat(second.senders).containsExactly("new@example.invalid");
        }
    }

    /** Bukkit's reload replaces the configuration object, so this does too. */
    private void configure(MailServer server, String username, String password) {
        var config = new YamlConfiguration();
        config.set("email.enable", true);
        config.set("email.smtp.host", "localhost");
        config.set("email.smtp.port", server.listener.getLocalPort());
        config.set("email.smtp.ssl", false);
        config.set("email.smtp.starttls", false);
        config.set("email.smtp.username", username);
        config.set("email.smtp.password", password);
        when(plugin.getConfig()).thenReturn(config);
    }

    /** Accepts mail on the loopback address and records who logged in and who sent. */
    private static final class MailServer implements AutoCloseable {
        final List<String> logins = new CopyOnWriteArrayList<>();
        final List<String> senders = new CopyOnWriteArrayList<>();
        final CountDownLatch connected = new CountDownLatch(1);
        // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- loopback test server.
        final ServerSocket listener = new ServerSocket(0, 5, InetAddress.getByName("localhost"));
        /** The only accepted password, or {@code null} for any. */
        volatile String password;
        /** Holds the greeting back until it opens, or {@code null}. */
        volatile CountDownLatch release;
        private final Thread acceptor;

        MailServer() throws IOException {
            acceptor = Thread.ofVirtual().start(() -> {
                while (!listener.isClosed()) {
                    try (Socket client = listener.accept()) {
                        client.setSoTimeout(20_000);
                        serve(client);
                    } catch (SocketException closed) {
                        // The test ended, or the client hung up; the next accept tells which.
                    } catch (IOException | InterruptedException failure) {
                        throw new IllegalStateException(failure);
                    }
                }
            });
        }

        private void serve(Socket client) throws IOException, InterruptedException {
            connected.countDown();
            if (release != null) {
                release.await(20, TimeUnit.SECONDS);
            }
            var in = new BufferedReader(new InputStreamReader(client.getInputStream(), US_ASCII));
            reply(client, "220 localhost");
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                switch (line.split(" ")[0]) {
                    case "EHLO" -> reply(client, "250-localhost\r\n250 AUTH PLAIN");
                    case "AUTH" -> {
                        String[] login = new String(Base64.getDecoder().decode(line.split(" ")[2]), US_ASCII).split("\0");
                        logins.add(login[1] + " " + login[2]);
                        reply(client, password == null || password.equals(login[2]) ? "235 OK" : "535 Login refused");
                    }
                    case "MAIL" -> {
                        senders.add(line.replaceAll(".*<(.*)>.*", "$1"));
                        reply(client, "250 OK");
                    }
                    case "DATA" -> {
                        reply(client, "354 Continue");
                        for (String text = in.readLine(); text != null && !text.equals("."); text = in.readLine()) {
                            // The content does not matter here.
                        }
                        reply(client, "250 OK");
                    }
                    case "QUIT" -> {
                        reply(client, "221 Bye");
                        return;
                    }
                    default -> reply(client, "250 OK");
                }
            }
        }

        private static void reply(Socket client, String line) throws IOException {
            client.getOutputStream().write((line + "\r\n").getBytes(US_ASCII));
        }

        @Override
        public void close() throws IOException, InterruptedException {
            listener.close();
            acceptor.join(); // Until it ends, the listener can still take connections.
        }
    }
}
