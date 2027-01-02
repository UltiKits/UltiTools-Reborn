package com.ultikits.ultitools.testkit.server;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Timeout(15)
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class PaperDownloadTest {
    @TempDir
    Path temporary;

    @Test
    void defaultsUseTheHomeCacheUnlessTheCacheDirectoryIsOverridden() throws IOException {
        Path defaultLauncher = warmCache(temporary.resolve(".cache/ultitools-testkit/paper"));
        Path overrideLauncher = warmCache(temporary.resolve("Paper cache"));
        String property = "ultitools.test.paperCacheDirectory";
        String previousHome = System.setProperty("user.home", temporary.toString());
        String previousCache = System.clearProperty(property);
        try {
            assertThat(PaperDownload.defaults(ServerProperties.paperCacheDirectory()).resolve(ServerChoice.DEFAULT)).isEqualTo(defaultLauncher);
            System.setProperty(property, temporary.resolve("Paper cache").toString());
            assertThat(PaperDownload.defaults(ServerProperties.paperCacheDirectory()).resolve(ServerChoice.DEFAULT)).isEqualTo(overrideLauncher);
        } finally {
            System.setProperty("user.home", previousHome);
            if (previousCache == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previousCache);
            }
        }
    }

    private static Path warmCache(Path root) throws IOException {
        Path entry = Files.createDirectories(root.resolve(PaperTarget.VERSION).resolve(Integer.toString(PaperTarget.BUILD)));
        Path launcher = Files.writeString(entry.resolve("paper.jar"), "Cached Paper launcher fixture");
        String checksum = PaperDownload.sha256(launcher);
        Files.writeString(entry.resolve("paper.sha256"), checksum);
        Files.writeString(entry.resolve("bundle.ready"), checksum);
        return launcher;
    }

    @Test
    void usesPinnedBuildAndContactThenReusesVerifiedCacheWithoutNetwork() throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        PaperDownload downloader;
        Path cached;
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper))) {
            downloader = downloader(fill, PaperDownload.DEFAULT_CONTACT);
            cached = downloader.resolve(ServerChoice.DEFAULT);
            assertThat(cached).hasSameBinaryContentAs(paper);
            assertThat(fill.paths).containsExactly("/v3/projects/paper/versions/" + PaperTarget.VERSION
                    + "/builds/" + PaperTarget.BUILD, "/paper.jar");
            assertThat(fill.agents).containsExactly("ultitools-testkit (+https://dev.ultikits.com/)",
                    "ultitools-testkit (+https://dev.ultikits.com/)");
        }
        assertThat(downloader.resolve(ServerChoice.DEFAULT)).isEqualTo(cached).hasSameBinaryContentAs(paper);
    }

    @Test
    void rejectsMismatchWithoutPublishingJarOrLeavingPartialFile() throws Exception {
        try (var fill = new FillStub(new byte[]{1, 2, 3}, "0".repeat(64))) {
            var failure = assertThrows(ServerDiagnostic.Failure.class,
                    () -> downloader(fill, "https://example.org/testing").resolve(ServerChoice.DEFAULT));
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
                    () -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve(ServerChoice.DEFAULT));
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.DOWNLOAD);
            assertThat(fill.paths).hasSize(1).doesNotContain("/paper.jar");
        }
    }

    @Test
    void aCorruptedCacheEntryIsNeverReused() throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper))) {
            var downloader = downloader(fill, PaperDownload.DEFAULT_CONTACT);
            Path cached = downloader.resolve(ServerChoice.DEFAULT);
            Files.writeString(cached, "corrupt cache entry");
            assertThat(downloader.resolve(ServerChoice.DEFAULT)).isEqualTo(cached).hasSameBinaryContentAs(paper);
            assertThat(fill.paths.stream().filter("/paper.jar"::equals).count()).isEqualTo(2);
        }
    }

    @Test
    void aCachedJarMustMatchTheChecksumOfItsChoiceNotOnlyTheOneBesideIt() throws Exception {
        Path pinned = ServerFixtures.paperJar(temporary.resolve("pinned.jar"));
        var choice = new ServerChoice(null, 0, pinned.toUri(), PaperDownload.sha256(pinned));
        try (var fill = new FillStub(new byte[0], "")) {
            var downloader = downloader(fill, PaperDownload.DEFAULT_CONTACT);
            Path cached = downloader.resolve(choice);
            Files.writeString(cached, "another server");
            Files.writeString(cached.resolveSibling("paper.sha256"), PaperDownload.sha256(cached));
            assertThat(downloader.resolve(choice)).isEqualTo(cached).hasSameBinaryContentAs(pinned);
            assertThat(fill.paths).isEmpty();
        }
    }

    @Test
    void concurrentMissesPublishOnlyOneDownload() throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper));
             ExecutorService threads = Executors.newFixedThreadPool(2)) {
            var one = threads.submit(() -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve(ServerChoice.DEFAULT));
            var two = threads.submit(() -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve(ServerChoice.DEFAULT));
            assertThat(one.get()).isEqualTo(two.get()).hasSameBinaryContentAs(paper);
            assertThat(fill.paths).hasSize(2);
        }
    }

    @Test
    void preparesTheBundleOnceForTheSameRunDirectory() throws Exception {
        assertSharedBundle(true);
    }

    @Test
    void preparesTheBundleOnceForDifferentRunDirectories() throws Exception {
        assertSharedBundle(false);
    }

    private void assertSharedBundle(boolean reuseRunDirectory) throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        var artifacts = ServerFixtures.artifacts(temporary);
        Path first = Files.createDirectory(temporary.resolve("first"));
        Path second = reuseRunDirectory ? first : Files.createDirectory(temporary.resolve("second"));
        PaperDownload downloader;
        Path launcher;
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper))) {
            downloader = downloader(fill, PaperDownload.DEFAULT_CONTACT);
            launcher = downloader.resolve(ServerChoice.DEFAULT);
            startAndStop(first, artifacts, launcher);
        }
        if (reuseRunDirectory) {
            // Only undo the staging step; leave any Paperclip output in place.
            Files.delete(first.resolve("server.properties"));
            Files.delete(first.resolve("plugins/UltiTools-API.jar"));
            Files.delete(first.resolve("plugins").resolve(ProbeJar.FILE_NAME));
            Files.delete(first.resolve("plugins/UltiTools/plugins").resolve(artifacts.project().getFileName()));
        }
        startAndStop(second, artifacts, downloader.resolve(ServerChoice.DEFAULT));
        assertThat(launcher.resolveSibling("bundle/bundle-steps.txt")).hasContent("patch-only\n");
        assertThat(first.resolve("bundle-steps.txt")).doesNotExist();
        assertThat(second.resolve("bundle-steps.txt")).doesNotExist();
    }

    @Test
    void failsPromptlyWhenHeadersArriveButTheBodyStalls() throws Exception {
        byte[] bytes = {1, 2, 3};
        Path paper = Files.write(temporary.resolve("expected.jar"), bytes);
        try (var fill = new FillStub(bytes, PaperDownload.sha256(paper));
             var property = new TestProperty("ultitools.test.paperDownloadIdleTimeoutSeconds", "1")) {
            fill.pauses = List.of(3_000L);
            assertIdleFailure(fill);
        }
    }

    @Test
    void slowProgressRenewsTheIdleBudgetButStoppingAfterProgressStillFails() throws Exception {
        Path paper = ServerFixtures.paperJar(temporary.resolve("fixture.jar"));
        try (var fill = new FillStub(Files.readAllBytes(paper), PaperDownload.sha256(paper));
             var property = new TestProperty("ultitools.test.paperDownloadIdleTimeoutSeconds", "1")) {
            fill.pauses = List.of(250L, 250L, 250L, 250L, 250L, 250L);
            Path cached = downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve(ServerChoice.DEFAULT);
            assertThat(cached).hasSameBinaryContentAs(paper);
            Files.delete(cached);
            // The first chunk alone must not reset the deadline for the rest of the response permanently.
            fill.pauses = List.of(0L, 3_000L);
            assertIdleFailure(fill);
        }
    }

    @Test
    void waitsOnlyTheConfiguredTimeForALockHeldByAnotherChannel() throws Exception {
        Path lockFile = temporary.resolve("cache").resolve(PaperTarget.VERSION)
                .resolve(Integer.toString(PaperTarget.BUILD)).resolve("download.lock");
        Files.createDirectories(lockFile.getParent());
        try (var channel = FileChannel.open(lockFile, CREATE, WRITE);
             var lock = channel.lock();
             var fill = new FillStub(new byte[]{1}, "0".repeat(64));
             var property = new TestProperty("ultitools.test.paperCacheLockTimeoutSeconds", "1")) {
            long start = System.nanoTime();
            var failure = assertThrows(ServerDiagnostic.Failure.class,
                    () -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve(ServerChoice.DEFAULT));
            assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.DOWNLOAD);
            assertThat(failure).hasMessageContaining(lockFile.toString()).hasMessageContaining("lock");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofMillis(900), Duration.ofSeconds(5));
            assertThat(fill.paths).isEmpty();
        }
    }

    private void assertIdleFailure(FillStub fill) throws IOException {
        long start = System.nanoTime();
        var failure = assertThrows(ServerDiagnostic.Failure.class,
                () -> downloader(fill, PaperDownload.DEFAULT_CONTACT).resolve(ServerChoice.DEFAULT));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(3));
        assertThat(failure.diagnostic()).isEqualTo(ServerDiagnostic.DOWNLOAD);
        assertThat(failure).hasMessageContaining("no progress").hasMessageContaining("/paper.jar")
                .hasMessageContaining("What happened:").hasMessageContaining("How to fix:").hasMessageContaining("Where to read:");
        try (var files = Files.walk(temporary.resolve("cache"))) {
            assertThat(files.map(path -> path.getFileName().toString()).toList())
                    .doesNotContain("paper.jar").noneMatch(name -> name.endsWith(".part"));
        }
    }

    private static void startAndStop(Path run, ServerArtifacts artifacts, Path launcher) {
        RealServer server = RealServer.start(run, artifacts, launcher, Duration.ofSeconds(5));
        server.stop(Duration.ofSeconds(5));
    }

    private static final class TestProperty implements AutoCloseable {
        private final String key;
        private final String previous;

        TestProperty(String key, String value) {
            this.key = key;
            previous = System.setProperty(key, value);
        }

        @Override
        public void close() {
            if (previous == null) {
                System.clearProperty(key);
            } else {
                System.setProperty(key, previous);
            }
        }
    }

    private PaperDownload downloader(FillStub fill, String contact) {
        return new PaperDownload(fill.uri(), temporary.resolve("cache"), contact);
    }

    private static final class FillStub implements AutoCloseable {
        private final HttpServer server;
        private final CopyOnWriteArrayList<String> paths = new CopyOnWriteArrayList<>();
        private final CopyOnWriteArrayList<String> agents = new CopyOnWriteArrayList<>();

        private volatile List<Long> pauses = List.of();

        FillStub(byte[] bytes, String sha256) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v3/", exchange -> {
                String metadata = """
                        {"id":%d,"downloads":{"server:default":{"url":"%s/paper.jar","checksums":{"sha256":"%s"}}}}
                        """.formatted(PaperTarget.BUILD, uri(), sha256);
                reply(exchange, metadata.getBytes(StandardCharsets.UTF_8), List.of());
            });
            server.createContext("/paper.jar", exchange -> reply(exchange, bytes, pauses));
            server.start();
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
        }

        void reply(HttpExchange exchange, byte[] bytes, List<Long> bodyPauses) throws IOException {
            try (exchange) {
                paths.add(exchange.getRequestURI().getPath());
                agents.add(exchange.getRequestHeaders().getFirst("User-Agent"));
                exchange.sendResponseHeaders(200, bytes.length);
                var body = exchange.getResponseBody();
                int offset = 0;
                for (long delay : bodyPauses) {
                    try {
                        Thread.sleep(delay);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                    body.write(bytes, offset++, 1);
                    body.flush();
                }
                body.write(bytes, offset, bytes.length - offset);
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
