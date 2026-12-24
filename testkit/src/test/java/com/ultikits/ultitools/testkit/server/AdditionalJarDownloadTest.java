package com.ultikits.ultitools.testkit.server;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.ultikits.ultitools.testkit.server.UltiToolsServerTest.ProjectKind.MODULE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** URL entries of alsoInstall, served by a local HTTP server. */
@Timeout(15)
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class AdditionalJarDownloadTest {
    private static final String CACHE = "ultitools.test.paperCacheDirectory";

    @TempDir
    Path project;
    private final AtomicInteger requests = new AtomicInteger();
    private HttpServer host;
    private String previousCache;
    private Path plugin;
    private String sha256;

    @BeforeEach
    void serveOnePlugin() throws IOException {
        previousCache = System.setProperty(CACHE, project.resolve("cache").toString());
        plugin = ServerFixtures.jar(project.resolve("origin/helper.jar"),
                Map.of("plugin.yml", "name: Helper\nmain: example.Helper\nversion: '1.0'\n"));
        sha256 = PaperDownload.sha256(plugin);
        host = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        host.createContext("/files/", exchange -> {
            try (exchange) {
                requests.incrementAndGet();
                if (exchange.getRequestURI().getPath().endsWith("/missing.jar")) {
                    exchange.sendResponseHeaders(404, -1);
                } else {
                    exchange.sendResponseHeaders(200, Files.size(plugin));
                    Files.copy(plugin, exchange.getResponseBody());
                }
            }
        });
        host.start();
    }

    @AfterEach
    void stopServing() {
        host.stop(0);
        if (previousCache == null) {
            System.clearProperty(CACHE);
        } else {
            System.setProperty(CACHE, previousCache);
        }
    }

    @Test
    void stagesAVerifiedDownloadAndReusesItOffline() throws Exception {
        String value = url("helper.jar?build=7", sha256.toUpperCase(Locale.ROOT));
        Path run = Files.createDirectory(project.resolve("run"));
        RealServer.stage(run, resolve(value), ServerSeed.NONE);
        assertThat(run.resolve("plugins").resolve(sha256 + ".jar")).hasSameBinaryContentAs(plugin);
        host.stop(0);
        assertThat(resolve(value).additional()).singleElement()
                .satisfies(jar -> assertThat(jar.path()).hasSameBinaryContentAs(plugin));
        assertThat(requests).hasValue(1);
    }

    @Test
    void replacesACachedCopyThatNoLongerMatches() throws Exception {
        Path cached = resolve(url("helper.jar", sha256)).additional().getFirst().path();
        Files.writeString(cached, "damaged");
        assertThat(resolve(url("helper.jar", sha256)).additional().getFirst().path()).isEqualTo(cached)
                .hasSameBinaryContentAs(plugin);
        assertThat(requests).hasValue(2);
    }

    @Test
    void refusesOtherBytesWithoutKeepingThem() throws Exception {
        String expected = "0".repeat(64);
        assertFailure(ServerDiagnostic.ADDITIONAL_DOWNLOAD, url("helper.jar", expected), expected, sha256);
        try (var files = Files.walk(project.resolve("cache"))) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    void namesTheUrlAndCacheLocationWhenOffline() {
        String value = url("helper.jar", sha256);
        host.stop(0);
        assertFailure(ServerDiagnostic.ADDITIONAL_DOWNLOAD, value, value.substring(0, value.indexOf('#')), "ConnectException",
                project.resolve("cache/also-install").resolve(sha256 + ".jar").toString());
    }

    @Test
    void reportsAnHttpError() {
        assertFailure(ServerDiagnostic.ADDITIONAL_DOWNLOAD, url("missing.jar", sha256), "HTTP 404");
    }

    @Test
    void refusesUrlsWithoutAUsableChecksumBeforeAnyRequest() {
        String base = url("helper.jar", sha256);
        for (String value : List.of(base.substring(0, base.indexOf('#')), url("helper.jar", "abc"), base + "0",
                base.replace("#sha256=", "#sha1="), base.replace("http://", "http://user:secret@"))) {
            assertFailure(ServerDiagnostic.ADDITIONAL_NOT_FOUND, value, "#sha256=<64 hex digits>");
        }
        for (String credentials : List.of("user:secret@", "user:top/secret@")) {
            assertThat(assertThrows(ServerDiagnostic.Failure.class,
                    () -> resolve(base.replace("http://", "http://" + credentials)))).hasMessageNotContaining("secret");
        }
        assertThat(requests).hasValue(0);
    }

    @Test
    void reportsTheSameJarFromTwoUrlsAsRepeated() {
        assertFailure(ServerDiagnostic.ADDITIONAL_DUPLICATE,
                new String[]{url("helper.jar", sha256), url("mirror/helper.jar", sha256)}, "repeats");
    }

    private String url(String file, String checksum) {
        return "http://127.0.0.1:" + host.getAddress().getPort() + "/files/" + file + "#sha256=" + checksum;
    }

    private void assertFailure(ServerDiagnostic diagnostic, String value, String... details) {
        assertFailure(diagnostic, new String[]{value}, details);
    }

    private void assertFailure(ServerDiagnostic diagnostic, String[] values, String... details) {
        var failure = assertThrows(ServerDiagnostic.Failure.class, () -> resolve(values));
        assertThat(failure.diagnostic()).isEqualTo(diagnostic);
        assertThat(failure).hasMessageContainingAll(details).hasMessageContaining(diagnostic.page());
    }

    private ServerArtifacts resolve(String... values) throws Exception {
        Path framework = ServerFixtures.frameworkJar(project.resolve("repository/framework.jar"), ServerFixtures.kitVersion());
        ServerFixtures.jar(project.resolve("output/module.jar"), "plugin.yml");
        try (var loader = new URLClassLoader(new URL[]{framework.toUri().toURL()}, null)) {
            return ServerArtifacts.resolve(loader, project, "output/module.jar", MODULE, List.of(values));
        }
    }
}
