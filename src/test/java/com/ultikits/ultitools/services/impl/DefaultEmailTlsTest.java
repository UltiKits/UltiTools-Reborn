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
import javax.net.ssl.TrustManagerFactory;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ultikits.ultitools.UltiTools;

@DisplayName("Encrypted mail goes only to the server named in email.smtp.host")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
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

        SSLContext previous = SSLContext.getDefault();
        SSLContext.setDefault(client);
        try {
            // A new service each time, so that neither check can pass on the other's error text.
            check(server, implicit, trusted, matches, "Failed to send email: ",
                    service -> service.sendVerificationCodeEmail("user@example.invalid", "123456", "Test", 5));
            check(server, implicit, trusted, matches, "SMTP connection test failed: ",
                    DefaultEmailService::testConnection);
        } finally {
            SSLContext.setDefault(previous);
        }
    }

    private static void check(SSLContext context, boolean implicit, boolean trusted, boolean matches,
                              String errorPrefix, Predicate<DefaultEmailService> action) throws Exception {
        // nosemgrep: java.lang.security.audit.crypto.unencrypted-socket.unencrypted-socket -- loopback test server; TLS starts on the accepted connection.
        try (var listener = new ServerSocket(0, 5, InetAddress.getByName("localhost"));
             var executor = Executors.newVirtualThreadPerTaskExecutor();
             var framework = mockStatic(UltiTools.class)) {
            listener.setSoTimeout(10_000);
            var config = new YamlConfiguration();
            config.set("email.enable", true);
            config.set("email.smtp.host", "localhost");
            config.set("email.smtp.port", listener.getLocalPort());
            config.set("email.smtp.ssl", implicit);
            config.set("email.smtp.starttls", !implicit);
            config.set("email.smtp.username", "sender@example.invalid");
            config.set("email.smtp.password", "test-password");
            var plugin = mock(UltiTools.class);
            framework.when(UltiTools::getInstance).thenReturn(plugin);
            when(plugin.getConfig()).thenReturn(config);

            var service = new DefaultEmailService();
            var loginSeen = executor.submit(() -> serve(listener, context, implicit));
            boolean done = action.test(service);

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

    /** Serves one connection and returns whether the client began to log in or to submit a message. */
    private static boolean serve(ServerSocket listener, SSLContext context, boolean implicit) throws IOException {
        try (Socket socket = listener.accept()) {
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
