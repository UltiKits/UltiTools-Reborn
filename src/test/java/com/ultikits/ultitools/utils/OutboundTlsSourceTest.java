package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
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

    /** Ways to open a connection, or to read the process-wide TLS defaults. Spaces and line breaks may separate the parts. */
    private static final Pattern DIRECT = Pattern.compile(String.join("|",
            "(?:\\.|::)\\s*open(?:Connection|Stream)\\b",
            "\\.\\s*getContent\\s*\\(",
            "\\bImageIO\\s*(?:\\.|::)\\s*read\\b",
            "\\bHttpClient\\s*(?:\\.|::)\\s*new",
            "\\bSSL(?:Server)?SocketFactory\\s*(?:\\.|::)\\s*getDefault\\b",
            "\\bSSLContext\\s*(?:\\.|::)\\s*getDefault\\b",
            "\\bHttpsURLConnection\\s*(?:\\.|::)\\s*getDefault",
            "\\b(?:extends|new)\\s+(?:\\w+\\s*\\.\\s*)*WebSocketClient\\b",
            "\\bnew\\s+(?:\\w+\\s*\\.\\s*)*Socket\\s*\\(",
            "\\bSession\\s*\\.\\s*get(?:Default)?Instance\\s*\\("));

    /** A read inside a JAR file is no connection. */
    private static final Pattern JAR_READ = Pattern.compile(
            "\\(\\s*JarURLConnection\\s*\\)\\s*\\w+\\s*\\.\\s*openConnection\\b");

    /** Literals come first, so that a comment sign inside one does not start a comment. */
    private static final Pattern LITERAL_OR_COMMENT = Pattern.compile("(?s)\"\"\".*?\"\"\""
            + "|\"(?:\\\\.|[^\"\\\\\\n])*+\"|'(?:\\\\.|[^'\\\\\\n])*+'|//[^\\n]*+|/\\*.*?\\*/");

    /** The files that may contain one, with the text that shows they hand over the framework's settings. */
    private static final Map<String, String> ALLOWED = Map.of(
            "utils/FrameworkTls.java", "https.setSSLSocketFactory(socketFactory())",
            "utils/AgentSocket.java", "setSocketFactory(FrameworkTls.socketFactory())",
            "services/impl/DefaultEmailService.java", "\"mail.smtp.ssl.socketFactory\", FrameworkTls.socketFactory()",
            "text/internal/LanguageFiles.java", ".sslContext(FrameworkTls.context())");

    @Test
    void noOtherSourceOpensAConnection() throws IOException {
        List<String> hits = new ArrayList<>();
        List<String> allowedSeen = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String name = SOURCES.relativize(file).toString().replace('\\', '/');
                for (String hit : directConnections(Files.readString(file))) {
                    (ALLOWED.containsKey(name) ? allowedSeen : hits).add(name + ":" + hit);
                }
            }
        }
        assertThat(hits).as("use FrameworkTls.open or FrameworkTls.socketFactory").isEmpty();
        // The scan really reads the sources: each allowed file has exactly one such place.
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
            "Socket socket = new java.net.Socket(host, port);",
            "var client = HttpClient\n        .newBuilder().build();",
            "SSLSocketFactory\n        .getDefault().createSocket();",
            "Object body = url.getContent();",
            "BufferedImage image = ImageIO.read(url);",
            "InputStream in = url // reads the page\n        . /* now */ openStream();",
            "String page = \"https://example.invalid\"; url.openStream();",
            "Callable<InputStream> open = url::openStream;",
            "Session session = Session.getInstance(props);"
    })
    void control_eachWayIsRecognized(String source) {
        assertThat(directConnections(source)).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "JarURLConnection jar = (JarURLConnection) resource.openConnection();",
            "HttpURLConnection conn = FrameworkTls.open(url);",
            "/* Not url.openStream(). */ int a; // nor new Socket(host, port)",
            "String hint = \"call url.openStream()\";"
    })
    void control_otherSourceIsNotReported(String source) {
        assertThat(directConnections(source)).isEmpty();
    }

    /** @return each place as {@code <line>: <text>}, looking at the code without comments and literals */
    private static List<String> directConnections(String source) {
        // Comments and literals become blanks but keep their line breaks, so that the line numbers stay right.
        String code = LITERAL_OR_COMMENT.matcher(source)
                .replaceAll(match -> match.group().replaceAll("[^\\n]", " "));
        code = JAR_READ.matcher(code).replaceAll(match -> match.group().replaceAll("[^\\n]", " "));
        List<String> places = new ArrayList<>();
        Matcher direct = DIRECT.matcher(code);
        while (direct.find()) {
            long line = code.substring(0, direct.start()).chars().filter(c -> c == '\n').count() + 1;
            places.add(line + ": " + direct.group().replaceAll("\\s+", " "));
        }
        return places;
    }
}
