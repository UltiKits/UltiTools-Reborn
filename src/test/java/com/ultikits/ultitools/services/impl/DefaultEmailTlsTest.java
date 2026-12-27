package com.ultikits.ultitools.services.impl;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.utils.FrameworkTls;
import com.ultikits.ultitools.utils.TestHelper;

@DisplayName("Encrypted mail goes only to the server named in email.smtp.host")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class DefaultEmailTlsTest {
    private static final String STORE_PASSWORD = "changeit";
    private static final String HOST_REASON = "the server's certificate is not valid for the name in email.smtp.host.";

    @ParameterizedTest
    @CsvSource({
            "STARTTLS, localhost, true",
            "STARTTLS, other.invalid, true",
            "STARTTLS, localhost, false",
            "SSL, localhost, true",
            "SSL, other.invalid, true",
            "SSL, localhost, false"
    })
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The check helper asserts the result, the login and the error text.
    void needsATrustedCertificateForTheConfiguredHost(String mode, String certificateName, boolean trusted,
                                                      @TempDir Path dir) throws Exception {
        boolean implicit = mode.equals("SSL");
        KeyStore keys = certificate(dir, certificateName);
        var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, STORE_PASSWORD.toCharArray());
        var server = SSLContext.getInstance("TLSv1.3");
        server.init(keyManagers.getKeyManagers(), null, null);
        var trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trusted ? keys : null);
        var client = SSLContext.getInstance("TLSv1.3");
        client.init(null, trustManagers.getTrustManagers(), null);
        boolean matches = certificateName.equals("localhost");

        try (var tls = mockStatic(FrameworkTls.class)) {
            tls.when(FrameworkTls::socketFactory).thenReturn(client.getSocketFactory());
            // A new service each time, so that neither check can pass on the other's error text.
            check(server, implicit, trusted, matches, "Failed to send email: ",
                    service -> service.sendVerificationCodeEmail("user@example.invalid", "123456", "Test", 5));
            check(server, implicit, trusted, matches, "SMTP connection test failed: ",
                    DefaultEmailService::testConnection);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"STARTTLS", "SSL"})
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // The check helper asserts the result, the login and the error text.
    void theProcessWideDefaultContextDoesNotChangeTheResult(String mode, @TempDir Path dir) throws Exception {
        boolean implicit = mode.equals("SSL");
        KeyStore keys = certificate(dir, "localhost");
        var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, STORE_PASSWORD.toCharArray());
        var trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(keys);
        var accepting = SSLContext.getInstance("TLSv1.3");
        accepting.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);

        SSLContext previous = SSLContext.getDefault();
        SSLContext.setDefault(accepting);
        try {
            check(accepting, implicit, false, true, "Failed to send email: ",
                    service -> service.sendEmail("user@example.invalid", "Subject", "Text"));
            check(accepting, implicit, false, true, "SMTP connection test failed: ",
                    DefaultEmailService::testConnection);
        } finally {
            SSLContext.setDefault(previous);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"STARTTLS", "SSL"})
    void settingsThatCannotBeLoadedAreReportedAsAFailure(String mode) throws Exception {
        try (var framework = mockStatic(UltiTools.class);
             var tls = mockStatic(FrameworkTls.class)) {
            tls.when(FrameworkTls::socketFactory).thenThrow(new IOException("unreadable key store"));
            configure(framework, 1, mode.equals("SSL"));
            var service = new DefaultEmailService();

            assertThat(service.testConnection()).isFalse();
            assertThat(service.getLastError()).isEqualTo("SMTP connection test failed: unreadable key store");
            assertThat(service.sendEmail("user@example.invalid", "Subject", "Text")).isFalse();
            assertThat(service.getLastError()).isEqualTo("Failed to send email: unreadable key store");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"STARTTLS", "SSL"})
    void asynchronousMailIsDeliveredOverAnEncryptedConnection(String mode, @TempDir Path dir) throws Exception {
        boolean implicit = mode.equals("SSL");
        KeyStore keys = certificate(dir, "localhost");
        var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, STORE_PASSWORD.toCharArray());
        var trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(keys);
        var context = SSLContext.getInstance("TLSv1.3");
        context.init(keyManagers.getKeyManagers(), trustManagers.getTrustManagers(), null);

        // Static mocks apply to one thread only, and these emails are sent on others.
        SSLSocketFactory previous = replaceFrameworkFactory(context.getSocketFactory());
        // The listener closes first, so a failed assertion does not wait for the server task.
        try (var executor = Executors.newVirtualThreadPerTaskExecutor();
             // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- loopback test server; TLS starts on the accepted connection.
             var listener = new ServerSocket(0, 5, InetAddress.getByName("localhost"))) {
            when(TestHelper.mockUltiToolsInstance().getConfig()).thenReturn(config(listener.getLocalPort(), implicit));
            var service = new DefaultEmailService();
            var messageSeen = executor.submit(() -> serveAll(listener, context, implicit));

            boolean text = service.sendEmailAsync("user@example.invalid", "Subject", "Text").get(20, TimeUnit.SECONDS);
            assertThat(text).as("text, last error: %s", service.getLastError()).isTrue();
            boolean html = service.sendHtmlEmailAsync("user@example.invalid", "Subject", "<p>Text</p>").get(20, TimeUnit.SECONDS);
            assertThat(html).as("HTML, last error: %s", service.getLastError()).isTrue();

            listener.close();
            assertThat(messageSeen.get(15, TimeUnit.SECONDS)).as("message received").isTrue();
        } finally {
            replaceFrameworkFactory(previous);
        }
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // The framework offers no way to replace its settings.
    private static SSLSocketFactory replaceFrameworkFactory(SSLSocketFactory factory) throws ReflectiveOperationException {
        var field = FrameworkTls.class.getDeclaredField("socketFactory");
        field.setAccessible(true);
        var previous = (SSLSocketFactory) field.get(null);
        field.set(null, factory);
        return previous;
    }

    private static void configure(MockedStatic<UltiTools> framework, int port, boolean implicit) {
        var plugin = mock(UltiTools.class);
        framework.when(UltiTools::getInstance).thenReturn(plugin);
        when(plugin.getConfig()).thenReturn(config(port, implicit));
    }

    private static YamlConfiguration config(int port, boolean implicit) {
        var config = new YamlConfiguration();
        config.set("email.enable", true);
        config.set("email.smtp.host", "localhost");
        config.set("email.smtp.port", port);
        config.set("email.smtp.ssl", implicit);
        config.set("email.smtp.starttls", !implicit);
        config.set("email.smtp.username", "sender@example.invalid");
        config.set("email.smtp.password", "test-password");
        return config;
    }

    private static void check(SSLContext context, boolean implicit, boolean trusted, boolean matches,
                              String errorPrefix, Predicate<DefaultEmailService> action) throws Exception {
        // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- loopback test server; TLS starts on the accepted connection.
        try (var listener = new ServerSocket(0, 5, InetAddress.getByName("localhost"));
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var framework = mockStatic(UltiTools.class)) {
            listener.setSoTimeout(10_000);
            configure(framework, listener.getLocalPort(), implicit);

            var service = new DefaultEmailService();
            var loginSeen = executor.submit(() -> serveAll(listener, context, implicit));
            boolean done = action.test(service);
            listener.close();

            boolean valid = trusted && matches;
            assertThat(done).as("result, last error: %s", service.getLastError()).isEqualTo(valid);
            assertThat(loginSeen.get(15, TimeUnit.SECONDS)).as("login or message received").isEqualTo(valid);
            if (valid) {
                assertThat(service.getLastError()).isNull();
            } else if (trusted) {
                assertThat(service.getLastError()).startsWith(errorPrefix + HOST_REASON)
                        .doesNotContain("test-password", "sender@example.invalid");
            } else {
                assertThat(service.getLastError()).startsWith(errorPrefix).doesNotContain(HOST_REASON);
            }
        }
    }

    private static KeyStore certificate(Path dir, String name) throws Exception {
        Path file = dir.resolve("server.p12");
        // The arguments are constants of this test and its temporary folder; no shell interprets them.
        // nosemgrep: java_inject_rule-CommandInjection, java.lang.security.audit.command-injection-process-builder.command-injection-process-builder
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-keyalg", "EC", "-dname", "CN=" + name, "-ext", "SAN=dns:" + name,
                "-keystore", file.toString(), "-storepass", STORE_PASSWORD)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        assertThat(process.waitFor()).isZero();
        return KeyStore.getInstance(file.toFile(), STORE_PASSWORD.toCharArray());
    }

    private static void reply(Socket socket, String line) throws IOException {
        socket.getOutputStream().write((line + "\r\n").getBytes(US_ASCII));
    }

    private static BufferedReader reader(Socket socket) throws IOException {
        return new BufferedReader(new InputStreamReader(socket.getInputStream(), US_ASCII));
    }

    /** Serves connections until the listener is closed, so that a second attempt of the client is seen as well. */
    private static boolean serveAll(ServerSocket listener, SSLContext context, boolean implicit) throws IOException {
        boolean started = false;
        while (true) {
            Socket socket;
            try {
                socket = listener.accept();
            } catch (SocketException closed) {
                return started;
            }
            started |= serve(socket, context, implicit);
        }
    }

    /** Serves one connection and returns whether the client began to log in or to submit a message. */
    private static boolean serve(Socket accepted, SSLContext context, boolean implicit) throws IOException {
        try (Socket socket = accepted) {
            socket.setSoTimeout(10_000);
            if (!implicit) {
                var in = reader(socket);
                reply(socket, "220 localhost");
                assertThat(in.readLine()).startsWith("EHLO ");
                reply(socket, "250-localhost\r\n250 STARTTLS");
                assertThat(in.readLine()).isEqualTo("STARTTLS");
                reply(socket, "220 Ready");
            }
            boolean started = false;
            try (var tls = (SSLSocket) context.getSocketFactory().createSocket(socket, "localhost", 0, true)) {
                tls.setUseClientMode(false);
                tls.startHandshake();
                if (implicit) {
                    reply(tls, "220 localhost");
                }
                var in = reader(tls);
                String line;
                while ((line = in.readLine()) != null) {
                    String command = line.split(" ")[0];
                    started |= !command.equals("EHLO") && !command.equals("QUIT");
                    switch (command) {
                        case "EHLO" -> reply(tls, "250-localhost\r\n250 AUTH PLAIN");
                        case "AUTH" -> reply(tls, "235 OK");
                        case "MAIL", "RCPT", "NOOP" -> reply(tls, "250 OK");
                        case "DATA" -> {
                            reply(tls, "354 Continue");
                            do {
                                line = in.readLine();
                                if (line == null) {
                                    throw new EOFException("The message did not end");
                                }
                            } while (!line.equals("."));
                            reply(tls, "250 OK");
                        }
                        case "QUIT" -> {
                            reply(tls, "221 Bye");
                            return started;
                        }
                        default -> throw new AssertionError("Unexpected SMTP command: " + command);
                    }
                }
                return started;
            } catch (SSLHandshakeException | SocketException rejected) {
                return started;
            }
        }
    }
}
