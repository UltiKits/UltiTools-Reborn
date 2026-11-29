package com.ultikits.ultitools.testkit.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Timeout(15)
class PaperDownloadTest {
    @TempDir
    Path temporary;

    @Test
    void usesPinnedBuildAndContactThenReusesVerifiedCacheWithoutNetwork() throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        PaperDownload downloader;
        Path cached;
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper))) {
            downloader = downloader(fill, PaperDownload.DEFAULT_CONTACT);
            cached = downloader.resolve();
            assertThat(cached).hasSameBinaryContentAs(paper);
            assertThat(fill.paths).containsExactly("/v3/projects/paper/versions/" + PaperTarget.VERSION
                    + "/builds/" + PaperTarget.BUILD, "/paper.jar");
            assertThat(fill.agents).containsExactly("ultitools-testkit (+https://dev.ultikits.com/)",
                    "ultitools-testkit (+https://dev.ultikits.com/)");
        }
        assertThat(downloader.resolve()).isEqualTo(cached).hasSameBinaryContentAs(paper);
    }

    @Test
    void rejectsMismatchWithoutPublishingJarOrLeavingPartialFile() throws Exception {
        try (var fill = new FillStub(new byte[]{1, 2, 3}, "0".repeat(64))) {
            var failure = assertThrows(ServerDiagnostic.Failure.class,
                    () -> downloader(fill, "https://example.org/testing").resolve());
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.CHECKSUM);
            assertThat(failure).hasMessageContaining("SHA-256").hasMessageContaining("How to fix:")
                    .hasMessageContaining("Where to read:");
            assertThat(fill.agents).containsOnly("ultitools-testkit (+https://example.org/testing)");
            try (var paths = Files.walk(temporary)) {
                assertThat(paths.map(path -> path.getFileName().toString()).toList())
                        .doesNotContain("paper.jar", "paper.sha256").noneMatch(name -> name.endsWith(".part"));
            }
        }
    }

    @Test
    void rejectsMetadataWithoutSha256BeforeDownloadingBytes() throws Exception {
        try (var fill = new FillStub(new byte[]{1, 2, 3}, "")) {
            var failure = assertThrows(ServerDiagnostic.Failure.class,
                    () -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve());
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.DOWNLOAD);
            assertThat(fill.paths).hasSize(1).doesNotContain("/paper.jar");
        }
    }

    @Test
    void aCorruptedCacheEntryIsNeverReused() throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper))) {
            var downloader = downloader(fill, PaperDownload.DEFAULT_CONTACT);
            Path cached = downloader.resolve();
            Files.writeString(cached, "corrupt cache entry");
            assertThat(downloader.resolve()).isEqualTo(cached).hasSameBinaryContentAs(paper);
            assertThat(fill.paths.stream().filter("/paper.jar"::equals).count()).isEqualTo(2);
        }
    }

    @Test
    void concurrentMissesPublishOnlyOneDownload() throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper));
             ExecutorService threads = Executors.newFixedThreadPool(2)) {
            var one = threads.submit(() -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve());
            var two = threads.submit(() -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve());
            assertThat(one.get()).isEqualTo(two.get()).hasSameBinaryContentAs(paper);
            assertThat(fill.paths).hasSize(2);
        }
    }

    private PaperDownload downloader(FillStub fill, String contact) {
        return new PaperDownload(fill.uri(), temporary.resolve("cache"), contact);
    }

    private static final class FillStub implements AutoCloseable {
        private final HttpServer server;
        private final CopyOnWriteArrayList<String> paths = new CopyOnWriteArrayList<>();
        private final CopyOnWriteArrayList<String> agents = new CopyOnWriteArrayList<>();

        FillStub(byte[] bytes, String sha256) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v3/", exchange -> {
                String metadata = """
                        {"id":%d,"downloads":{"server:default":{"url":"%s/paper.jar","checksums":{"sha256":"%s"}}}}
                        """.formatted(PaperTarget.BUILD, uri(), sha256);
                reply(exchange, metadata.getBytes(StandardCharsets.UTF_8));
            });
            server.createContext("/paper.jar", exchange -> reply(exchange, bytes));
            server.start();
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        }

        void reply(HttpExchange exchange, byte[] bytes) throws IOException {
            try (exchange) {
                paths.add(exchange.getRequestURI().getPath());
                agents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
