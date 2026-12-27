package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Every outgoing connection of the framework is opened with the settings of {@link FrameworkTls}. */
@DisplayName("Outgoing connections are opened through FrameworkTls")
class OutboundTlsSourceTest {
    private static final Path SOURCES = Path.of("src/main/java/com/ultikits/ultitools");

    /** Ways to open a connection, or to read the process-wide TLS defaults. A read inside a JAR file is no connection. */
    private static final Pattern DIRECT = Pattern.compile(
            "^(?!.*\\(JarURLConnection\\)).*\\.openConnection\\("
                    + "|\\.openStream\\("
                    + "|\\bHttpClient\\s*\\.\\s*new"
                    + "|\\bSSL(Server)?SocketFactory\\.getDefault\\("
                    + "|\\bSSLContext\\.getDefault\\("
                    + "|\\bHttpsURLConnection\\.getDefault"
                    + "|\\b(extends|new) WebSocketClient\\b"
                    + "|\\bnew Socket\\("
                    + "|\\bSession\\.get(Default)?Instance\\(");

    /** The files that may contain one, with the text that shows they hand over the framework's settings. */
    private static final Map<String, String> ALLOWED = Map.of(
            "utils/FrameworkTls.java", "https.setSSLSocketFactory(socketFactory())",
            "utils/AgentSocket.java", "setSocketFactory(FrameworkTls.socketFactory())",
            "services/impl/DefaultEmailService.java", "\"mail.smtp.ssl.socketFactory\", FrameworkTls.socketFactory()");

    @Test
    void noOtherSourceOpensAConnection() throws IOException {
        List<String> hits = new ArrayList<>();
        List<String> allowedSeen = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String name = SOURCES.relativize(file).toString().replace('\\', '/');
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    if (opensDirectly(lines.get(i))) {
                        (ALLOWED.containsKey(name) ? allowedSeen : hits).add(name + ":" + (i + 1) + ": " + lines.get(i).trim());
                    }
                }
            }
        }
        assertThat(hits).as("use FrameworkTls.open or FrameworkTls.socketFactory").isEmpty();
        // The scan really reads the sources: each allowed file has exactly one such line.
        assertThat(allowedSeen).hasSize(ALLOWED.size());
    }

    @Test
    void theAllowedSourcesHandOverTheFrameworksSettings() throws IOException {
        for (var entry : ALLOWED.entrySet()) {
            assertThat(Files.readString(SOURCES.resolve(entry.getKey()))).as(entry.getKey()).contains(entry.getValue());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "HttpURLConnection c = (HttpURLConnection) url.openConnection();",
            "try (InputStream in = url.openStream()) {",
            "var client = HttpClient.newBuilder().build();",
            "SSLSocketFactory.getDefault().createSocket();",
            "SSLContext context = SSLContext.getDefault();",
            "HttpsURLConnection.getDefaultSSLSocketFactory();",
            "final class OtherSocket extends WebSocketClient {",
            "Socket socket = new Socket(host, port);",
            "Session session = Session.getInstance(props);"
    })
    void control_eachWayIsRecognized(String line) {
        assertThat(opensDirectly(line)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "JarURLConnection jar = (JarURLConnection) resource.openConnection();",
            "HttpURLConnection conn = FrameworkTls.open(url);"
    })
    void control_otherLinesAreNotReported(String line) {
        assertThat(opensDirectly(line)).isFalse();
    }

    private static boolean opensDirectly(String line) {
        String code = line.strip();
        return !code.startsWith("*") && !code.startsWith("//") && !code.startsWith("/*") && DIRECT.matcher(code).find();
    }
}
