package com.ultikits.ultitools.testkit.server;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Flow;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

import static com.ultikits.ultitools.testkit.server.ServerProperties.positiveSeconds;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;

/** Resolves the chosen server or a pinned extra JAR; publishes a cache entry only after verifying its bytes. */
final class PaperDownload {
    static final String CONTACT_PROPERTY = "ultitools.test.paperContact";
    static final String DEFAULT_CONTACT = "https://dev.ultikits.com/";
    private static final String IDLE_TIMEOUT = "ultitools.test.paperDownloadIdleTimeoutSeconds";
    private static final String LOCK_TIMEOUT = "ultitools.test.paperCacheLockTimeoutSeconds";
    private static final String BUNDLE_TIMEOUT = "ultitools.test.paperBundleTimeoutSeconds";
    private static final long LOCK_POLL_NANOS = Duration.ofMillis(50).toNanos();
    private static final URI FILL = URI.create("https://fill.papermc.io");
    static final Pattern PINNED_URL = Pattern.compile("([^#]+)#sha256=([0-9a-fA-F]{64})");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final ReentrantLock JVM_CACHE_LOCK = new ReentrantLock();
    private static final Gson JSON = new Gson();

    private final URI fill;
    private final Path cacheDirectory;
    private final String userAgent;

    static PaperDownload defaults(Path cacheDirectory) {
        return new PaperDownload(FILL, cacheDirectory,
                System.getProperty(CONTACT_PROPERTY, DEFAULT_CONTACT));
    }

    PaperDownload(URI fill, Path cacheDirectory, String contact) {
        this.fill = fill;
        this.cacheDirectory = cacheDirectory;
        if (!isWebUrl(contact) || contact.indexOf('(') >= 0 || contact.indexOf(')') >= 0) {
            throw ServerDiagnostic.CONFIGURATION.failure(CONTACT_PROPERTY + " must be an HTTP(S) contact URL.");
        }
        this.userAgent = "ultitools-testkit (+" + contact + ")";
    }

    Path resolve(ServerChoice choice) {
        Path entry = cacheDirectory.resolve(choice.entry()).toAbsolutePath();
        Path jar = entry.resolve("paper.jar");
        Path checksum = entry.resolve("paper.sha256");
        Path lockPath = entry.resolve("download.lock");
        int lockSeconds = positiveSeconds(LOCK_TIMEOUT, 600);
        try {
            Files.createDirectories(entry);
            long deadline = System.nanoTime() + SECONDS.toNanos(lockSeconds);
            if (!JVM_CACHE_LOCK.tryLock(lockSeconds, SECONDS)) {
                throw lockTimeout(lockPath);
            }
            try (var channel = FileChannel.open(lockPath, CREATE, WRITE);
                 var lock = awaitFileLock(channel, lockPath, deadline)) {
                String expected = choice.sha256() != null ? choice.sha256()
                        : Files.isRegularFile(checksum) ? Files.readString(checksum).strip() : "";
                if (!SHA256.matcher(expected).matches() || !Files.isRegularFile(jar)
                        || !sha256(jar).equalsIgnoreCase(expected)) {
                    expected = fetch(choice, jar, checksum);
                }
                prepareBundle(jar, expected);
                return jar;
            } finally {
                JVM_CACHE_LOCK.unlock();
            }
        } catch (InterruptedException | java.nio.channels.FileLockInterruptionException interrupted) {
            Thread.currentThread().interrupt();
            throw ServerDiagnostic.INTERRUPTED.failure("Paper resolution was interrupted.", interrupted);
        } catch (IOException | JsonParseException failure) {
            throw ServerDiagnostic.DOWNLOAD.failure("Could not resolve " + choice + " into " + entry + ": " + failure.getMessage(), failure);
        }
    }

    /** One JAR pinned by its SHA-256. The digest names the entry, so it cannot go stale and concurrent runs agree on it. */
    Path resolveAdditional(URI uri, String sha256) {
        Path jar = cacheDirectory.resolve("also-install").resolve(sha256 + ".jar").toAbsolutePath();
        Duration idle = Duration.ofSeconds(positiveSeconds(IDLE_TIMEOUT, 30));
        try (HttpClient client = httpClient()) {
            if (!Files.isRegularFile(jar) || !sha256(jar).equals(sha256)) {
                Files.createDirectories(jar.getParent());
                installDownload(client, idle, new Download(uri, sha256), jar, ServerDiagnostic.ADDITIONAL_DOWNLOAD, uri.toString());
            }
            return jar;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw ServerDiagnostic.INTERRUPTED.failure("The download of " + uri + " was interrupted.", interrupted);
        } catch (IOException failure) {
            throw ServerDiagnostic.ADDITIONAL_DOWNLOAD.failure("Could not download the alsoInstall JAR " + uri + " (" + failure
                    + "), and there is no usable copy at " + jar + ".", failure);
        }
    }

    private static HttpClient httpClient() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
    }

    private static FileLock awaitFileLock(FileChannel channel, Path lockPath, long deadline)
            throws IOException, InterruptedException {
        for (long remaining; (remaining = deadline - System.nanoTime()) > 0;) {
            try {
                FileLock lock = channel.tryLock();
                if (lock != null) {
                    return lock;
                }
            } catch (OverlappingFileLockException busy) {
                // Another channel in this JVM holds the same lock.
            }
            NANOSECONDS.sleep(Math.min(remaining, LOCK_POLL_NANOS));
        }
        throw lockTimeout(lockPath);
    }

    private static IOException lockTimeout(Path lockPath) {
        return new IOException("Timed out waiting for Paper cache lock " + lockPath + " (" + LOCK_TIMEOUT + ").");
    }

    static Path bundleDirectory(Path launcher) {
        return launcher.toAbsolutePath().resolveSibling("bundle");
    }

    private static void prepareBundle(Path launcher, String expected) throws IOException, InterruptedException {
        Path marker = launcher.resolveSibling("bundle.ready");
        if (Files.isRegularFile(marker) && Files.readString(marker).equals(expected)) {
            return;
        }
        int seconds = positiveSeconds(BUNDLE_TIMEOUT, 180);
        Path log = launcher.resolveSibling("bundle.log");
        List<String> command = RealServer.javaCommand("-DbundlerRepoDir=" + bundleDirectory(launcher),
                "-Dpaperclip.patchonly=true", "-jar", launcher.toString());
        // nosemgrep: java.lang.security.audit.command-injection-process-builder.command-injection-process-builder -- The bundle path is one JVM argument, not shell input.
        var builder = new ProcessBuilder(command);
        builder.directory(launcher.getParent().toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        var process = builder.start();
        try {
            if (!process.waitFor(seconds, SECONDS)) {
                throw new IOException("Paperclip bundle preparation timed out after " + seconds + " s ("
                        + BUNDLE_TIMEOUT + "). See " + log + ".");
            }
            if (process.exitValue() != 0) {
                throw new IOException("Paperclip bundle preparation exited with code " + process.exitValue()
                        + ". See " + log + ".");
            }
            Files.writeString(marker, expected);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(5, SECONDS);
            }
        }
    }

    private String fetch(ServerChoice choice, Path jar, Path checksum) throws IOException, InterruptedException {
        try (HttpClient client = httpClient()) {
            Duration idle = Duration.ofSeconds(positiveSeconds(IDLE_TIMEOUT, 30));
            Download download = choice.uri() == null ? readDownload(client, choice, idle)
                    : new Download(choice.uri(), choice.sha256());
            installDownload(client, idle, download, jar, ServerDiagnostic.CHECKSUM, choice.toString());
            Files.writeString(checksum, download.sha256() + "\n");
            return download.sha256();
        }
    }

    private Download readDownload(HttpClient client, ServerChoice choice, Duration idle) throws IOException, InterruptedException {
        URI metadata = fill.resolve("/v3/projects/paper/versions/" + choice.version() + "/builds/" + choice.build());
        var json = new ByteArrayOutputStream();
        transfer(client, metadata, idle, json);
        FillBuild build = JSON.fromJson(json.toString(StandardCharsets.UTF_8), FillBuild.class);
        FillArtifact artifact = build == null || build.id() == null || build.id() != choice.build()
                || build.downloads() == null ? null : build.downloads().get("server:default");
        if (artifact == null || artifact.checksums() == null || artifact.checksums().sha256() == null
                || !SHA256.matcher(artifact.checksums().sha256()).matches() || !isWebUrl(artifact.url())) {
            throw new IOException("Fill metadata lacks the requested server:default URL and SHA-256 for the pinned build");
        }
        URI download = URI.create(artifact.url());
        if ("https".equals(fill.getScheme()) && !"https".equalsIgnoreCase(download.getScheme())) {
            throw new IOException("Fill returned a non-HTTPS server download URL");
        }
        return new Download(download, artifact.checksums().sha256().toLowerCase(Locale.ROOT));
    }

    private void installDownload(HttpClient client, Duration idle, Download download, Path jar,
                                 ServerDiagnostic mismatch, String label) throws IOException, InterruptedException {
        Path temporary = Files.createTempFile(jar.getParent(), "download-", ".part");
        try {
            try (var out = Files.newOutputStream(temporary)) {
                if ("file".equals(download.uri().getScheme())) {
                    Files.copy(Path.of(download.uri()), out);
                } else {
                    transfer(client, download.uri(), idle, out);
                }
            }
            String expected = download.sha256();
            String actual = sha256(temporary);
            if (!actual.equals(expected)) {
                throw mismatch.failure(label + " expected SHA-256 " + expected + " but downloaded " + actual + ".");
            }
            try {
                Files.move(temporary, jar, ATOMIC_MOVE, REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                // Readers check the digest, and the cache lock also excludes them from the Paper launcher.
                Files.move(temporary, jar, REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private record Download(URI uri, String sha256) {
    }

    static boolean isWebUrl(String value) {
        if (value == null) {
            return false;
        }
        try {
            URI uri = URI.create(value);
            return ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getUserInfo() == null
                    && value.chars().allMatch(c -> c >= 33 && c <= 126);
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private void transfer(HttpClient client, URI uri, Duration idle, OutputStream output)
            throws IOException, InterruptedException {
        // With ofPublisher the request timer ends at the headers; the body has its own idle budget.
        HttpRequest request = HttpRequest.newBuilder(uri).header("User-Agent", userAgent).timeout(idle).GET().build();
        HttpResponse<Flow.Publisher<List<ByteBuffer>>> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofPublisher());
        } catch (HttpTimeoutException timeout) {
            throw PaperBody.idleTimeout(uri, idle, timeout);
        }
        try (var body = new PaperBody()) {
            response.body().subscribe(body);
            if (response.statusCode() != 200) {
                throw new IOException("HTTP " + response.statusCode() + " for " + response.uri());
            }
            body.copyTo(Channels.newChannel(output), response.uri(), idle);
        }
    }

    static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var stream = new DigestInputStream(Files.newInputStream(file), digest)) {
                stream.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("JDK does not supply SHA-256", impossible);
        }
    }

    private record FillBuild(Integer id, Map<String, FillArtifact> downloads) {
    }

    private record FillArtifact(String url, Checksums checksums) {
    }

    private record Checksums(String sha256) {
    }
}
