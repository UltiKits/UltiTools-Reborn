package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManagerFactory;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

/** The framework's clients against a loopback HTTPS server whose certificate the JVM does not know. */
@DisplayName("The framework's own connections use the default TLS settings of Java")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class FrameworkTlsTest {
    private static final String PASSWORD = "changeit";

    @TempDir
    Path dir;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private SSLSocketFactory previousFactory;
    private HostnameVerifier previousVerifier;
    private SSLContext previousContext;
    private SSLContext accepting;
    private HttpsServer server;

    /** Every way the framework reaches a server; {@code run} returns whether the exchange completed. */
    enum Client {
        REST {
            @Override
            boolean run(int port, Path dir) {
                return CloudHttp.postJson("/v1/device/token", new JsonObject(), null).outcome() == CloudHttp.Outcome.OK;
            }
        },
        CATALOGUE_JSON {
            @Override
            boolean run(int port, Path dir) {
                return CatalogueHttp.getJson("/file").kind() == CatalogueHttp.Kind.OK;
            }
        },
        CATALOGUE_DOWNLOAD {
            @Override
            boolean run(int port, Path dir) {
                return downloaded(url(port), dir.resolve("catalogue.jar"));
            }
        },
        DOWNLOAD_UTILS {
            @Override
            boolean run(int port, Path dir) {
                return completes(() -> HttpDownloadUtils.download(url(port), "a.jar", dir.toString()));
            }
        },
        DOWNLOAD_UTILS_PROGRESS {
            @Override
            boolean run(int port, Path dir) {
                return completes(() -> HttpDownloadUtils.download(url(port), "b.jar", dir.toString(), (done, total) -> { }));
            }
        },
        DOWNLOAD_UTILS_BYTES {
            @Override
            boolean run(int port, Path dir) {
                return completes(() -> HttpDownloadUtils.downloadToByteArray(url(port)));
            }
        },
        AGENT_SOCKET {
            @Override
            boolean run(int port, Path dir) throws Exception {
                return agentSocketReachesHttp(port);
            }
        };

        abstract boolean run(int port, Path dir) throws Exception;
    }

    private interface Action {
        void run() throws IOException;
    }

    @BeforeEach
    void setUp() throws Exception {
        MockBukkitHelper.ensureCleanState();
        previousFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
        previousVerifier = HttpsURLConnection.getDefaultHostnameVerifier();
        previousContext = SSLContext.getDefault();
    }

    @AfterEach
    void tearDown() {
        HttpsURLConnection.setDefaultSSLSocketFactory(previousFactory);
        HttpsURLConnection.setDefaultHostnameVerifier(previousVerifier);
        SSLContext.setDefault(previousContext);
        HttpRequestUtils.resetBaseUrl();
        PluginInstallUtils.resetBaseUrl();
        if (server != null) {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @EnumSource(Client.class)
    void processWideDefaultsDoNotChangeTheFrameworksConnections(Client client) throws Exception {
        startServer("localhost");
        replaceProcessWideDefaults();

        assertThat(client.run(port(), dir)).isFalse();
        assertThat(requests).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Client.class)
    void control_aServerTheFrameworksSettingsAcceptIsReached(Client client) throws Exception {
        startServer("localhost");
        try (var tls = mockStatic(FrameworkTls.class, CALLS_REAL_METHODS)) {
            tls.when(FrameworkTls::socketFactory).thenReturn(accepting.getSocketFactory());

            assertThat(client.run(port(), dir)).isTrue();
        }
        assertThat(requests).hasSize(1);
    }

    @ParameterizedTest
    @EnumSource(Client.class)
    void aCertificateForAnotherNameIsRefusedWhateverTheDefaultVerifierSays(Client client) throws Exception {
        startServer("other.invalid");
        replaceProcessWideDefaults();
        try (var tls = mockStatic(FrameworkTls.class, CALLS_REAL_METHODS)) {
            tls.when(FrameworkTls::socketFactory).thenReturn(accepting.getSocketFactory());

            assertThat(client.run(port(), dir)).isFalse();
        }
        assertThat(requests).isEmpty();
    }

    @Test
    void aTrustStoreNamedOnTheCommandLineStillApplies() throws Exception {
        Path store = startServer("localhost");

        assertThat(runInNewJvm(DownloadMain.class, "")).contains("framework completed: false");
        assertThat(requests).isEmpty();
        assertThat(runInNewJvm(DownloadMain.class, "", "-Djavax.net.ssl.trustStore=" + store,
                "-Djavax.net.ssl.trustStorePassword=" + PASSWORD)).contains("framework completed: true");
        assertThat(requests).hasSize(1);
    }

    /** In a JVM of its own, because the framework keeps the settings of its first connection. */
    @Test
    void defaultsReplacedBeforeTheFirstConnectionDoNotChangeIt() throws Exception {
        Path store = startServer("localhost");

        assertThat(runInNewJvm(ReplacedDefaultsMain.class, store.toString()))
                .contains("framework completed: false", "plain connection: 200");
        assertThat(requests).as("only the plain connection arrives").hasSize(1);
    }

    @Test
    void theSameFactoryIsReturnedEachTime() throws Exception {
        assertThat(FrameworkTls.socketFactory()).isSameAs(FrameworkTls.socketFactory());
    }

    @Test
    void aSocketThatCannotLoadTheSettingsFailsTheAttempt() {
        try (var tls = mockStatic(FrameworkTls.class)) {
            tls.when(FrameworkTls::socketFactory).thenThrow(new IOException("unreadable key store"));

            List<String> log = new ArrayList<>();
            assertThatThrownBy(() -> new AgentSocket(URI.create("wss://localhost:1"), Map.of(), 5000,
                    mock(AgentConnection.SocketEvents.class), (level, line) -> log.add(level + " " + line)))
                    .isInstanceOf(UncheckedIOException.class);
            assertThat(log).containsExactly("WARNING UltiCloud: connection error: unreadable key store");
            assertThat(socket("ws://localhost:1", mock(AgentConnection.SocketEvents.class))).isNotNull();
        }
    }

    // ---------------------------------------------------------------- fixtures

    /** Replaces all three process-wide defaults with ones that accept this test's certificate. */
    private void replaceProcessWideDefaults() {
        replaceProcessWideDefaults(accepting);
    }

    private static void replaceProcessWideDefaults(SSLContext accepting) {
        HttpsURLConnection.setDefaultSSLSocketFactory(accepting.getSocketFactory());
        HttpsURLConnection.setDefaultHostnameVerifier((host, session) -> true);
        SSLContext.setDefault(accepting);
    }

    /** Starts the server with a new certificate for {@code name} and returns the store that holds it. */
    private Path startServer(String name) throws Exception {
        Path store = dir.resolve("server.p12");
        // The arguments are constants of this test and its temporary folder; no shell interprets them.
        // nosemgrep: java_inject_rule-CommandInjection, java.lang.security.audit.command-injection-process-builder.command-injection-process-builder
        var keytool = new ProcessBuilder(javaTool("keytool"), "-genkeypair", "-keyalg", "EC", "-dname", "CN=" + name,
                "-ext", "SAN=dns:" + name, "-keystore", store.toString(), "-storepass", PASSWORD)
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        assertThat(keytool.waitFor()).isZero();
        KeyStore keys = KeyStore.getInstance(store.toFile(), PASSWORD.toCharArray());
        var keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(keys, PASSWORD.toCharArray());
        var serving = SSLContext.getInstance("TLSv1.3");
        serving.init(keyManagers.getKeyManagers(), null, null);
        accepting = accepting(keys);

        // A test server that listens on loopback only; nothing is requested here.
        // nosemgrep: java_ssrf_rule-SSRF
        server = HttpsServer.create(new InetSocketAddress(InetAddress.getByName("localhost"), 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(serving));
        server.createContext("/", exchange -> {
            try (exchange) {
                requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
                byte[] body = "{}".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        HttpRequestUtils.setBaseUrlForTesting("https://localhost:" + port());
        PluginInstallUtils.setBaseUrlForTesting("https://localhost:" + port());
        return store;
    }

    /** @return a context that accepts the certificate in {@code keys} */
    private static SSLContext accepting(KeyStore keys) throws Exception {
        var trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(keys);
        var context = SSLContext.getInstance("TLSv1.3");
        context.init(null, trustManagers.getTrustManagers(), null);
        return context;
    }

    private int port() {
        return server.getAddress().getPort();
    }

    private static String url(int port) {
        return "https://localhost:" + port + "/file";
    }

    private static String javaTool(String name) {
        return Path.of(System.getProperty("java.home"), "bin", name).toString();
    }

    private static boolean completes(Action action) {
        try {
            action.run();
            return true;
        } catch (IOException refused) {
            return false;
        }
    }

    private static boolean downloaded(String url, Path target) {
        return CatalogueHttp.download(url, target, 1000).kind() == CatalogueHttp.Kind.OK;
    }

    private static AgentSocket socket(String uri, AgentConnection.SocketEvents events) {
        return new AgentSocket(URI.create(uri), Map.of(), 5000, events, (level, line) -> { });
    }

    /** The server answers every request with 200, which the client reports as a refused upgrade. */
    private static boolean agentSocketReachesHttp(int port) throws Exception {
        var answered = new CompletableFuture<Boolean>();
        var socket = socket("wss://localhost:" + port + "/v1/agent", new AgentConnection.SocketEvents() {
            @Override
            public void onOpen() {
                answered.completeExceptionally(new AssertionError("unexpected upgrade"));
            }

            @Override
            public void onText(String text) {
                answered.completeExceptionally(new AssertionError("unexpected text"));
            }

            @Override
            public void onUpgradeRefused(int status, UpgradeRejection rejection) {
                answered.complete(true);
            }

            @Override
            public void onClosed(int code, String reason, boolean remote) {
                answered.complete(false);
            }
        });
        socket.connect();
        return answered.get(15, TimeUnit.SECONDS);
    }

    /** @return the output lines of {@code main}, started with the URL, a target file and {@code argument} */
    private List<String> runInNewJvm(Class<?> main, String argument, String... options) throws Exception {
        Path output = dir.resolve("output");
        List<String> command = new ArrayList<>(List.of(javaTool("java"), "-cp",
                System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"))));
        command.addAll(List.of(options));
        command.addAll(List.of(main.getName(), url(port()), dir.resolve("child.jar").toString(), argument));
        // Fixed executable and entry point, separate arguments, no shell.
        // nosemgrep: java_inject_rule-CommandInjection, java.lang.security.audit.command-injection-process-builder.command-injection-process-builder
        Process child = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertThat(child.waitFor(30, TimeUnit.SECONDS)).as("child exited").isTrue();
            return Files.readAllLines(output);
        } finally {
            child.destroyForcibly();
        }
    }

    /** One catalogue download in a JVM of its own, whose TLS settings come from its command line. */
    public static final class DownloadMain {
        public static void main(String[] args) {
            System.out.println("framework completed: " + downloaded(args[0], Path.of(args[1])));
        }
    }

    /** Replaces the process-wide defaults first, then opens the first framework connection and a plain one. */
    public static final class ReplacedDefaultsMain {
        public static void main(String[] args) throws Exception {
            replaceProcessWideDefaults(accepting(KeyStore.getInstance(Path.of(args[2]).toFile(), PASSWORD.toCharArray())));
            System.out.println("framework completed: " + downloaded(args[0], Path.of(args[1])));
            var plain = (HttpsURLConnection) URI.create(args[0]).toURL().openConnection();
            System.out.println("plain connection: " + plain.getResponseCode());
        }
    }
}
