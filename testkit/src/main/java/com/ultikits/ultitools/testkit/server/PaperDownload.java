package com.ultikits.ultitools.testkit.server;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Pattern;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.WRITE;

/** Resolves the exact framework target and only publishes a cache entry after verifying its bytes. */
final class PaperDownload {
    static final String CONTACT_PROPERTY = "ultitools.test.paperContact";
    static final String DEFAULT_CONTACT = "https://dev.ultikits.com/";
    private static final URI FILL = URI.create("https://fill.papermc.io");
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final ReentrantLock JVM_CACHE_LOCK = new ReentrantLock();
    private static final Gson JSON = new Gson();

    private final URI fill;
    private final Path cacheDirectory;
    private final String userAgent;

    static PaperDownload defaults() {
        return new PaperDownload(FILL, Path.of(System.getProperty("user.home"), ".cache", "ultitools-testkit", "paper"),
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

    Path resolve() {
        Path entry = cacheDirectory.resolve(PaperTarget.VERSION).resolve(Integer.toString(PaperTarget.BUILD));
        Path jar = entry.resolve("paper.jar");
        Path checksum = entry.resolve("paper.sha256");
        try {
            Files.createDirectories(entry);
            JVM_CACHE_LOCK.lockInterruptibly();
            try (var channel = FileChannel.open(entry.resolve("download.lock"), CREATE, WRITE);
                 var lock = channel.lock()) {
                if (Files.isRegularFile(jar) && Files.isRegularFile(checksum)) {
                    String expected = Files.readString(checksum).strip();
                    if (SHA256.matcher(expected).matches() && sha256(jar).equalsIgnoreCase(expected)) {
                        return jar;
                    }
                }
                fetch(entry, jar, checksum);
                return jar;
            } finally {
                JVM_CACHE_LOCK.unlock();
            }
        } catch (InterruptedException | java.nio.channels.FileLockInterruptionException interrupted) {
            Thread.currentThread().interrupt();
            throw ServerDiagnostic.INTERRUPTED.failure("Paper resolution was interrupted.", interrupted);
        } catch (IOException | JsonParseException failure) {
            throw ServerDiagnostic.DOWNLOAD.failure("Could not resolve Paper " + PaperTarget.VERSION + " build "
                    + PaperTarget.BUILD + " into " + entry + ": " + failure.getMessage(), failure);
        }
    }

    private void fetch(Path entry, Path jar, Path checksum) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL).build()) {
            URI metadata = fill.resolve("/v3/projects/paper/versions/" + PaperTarget.VERSION + "/builds/" + PaperTarget.BUILD);
            var response = client.send(request(metadata, Duration.ofSeconds(30)), HttpResponse.BodyHandlers.ofString());
            requireSuccess(response);
            FillBuild build = JSON.fromJson(response.body(), FillBuild.class);
            FillArtifact artifact = build == null || build.id() == null || build.id() != PaperTarget.BUILD
                    || build.downloads() == null ? null : build.downloads().get("server:default");
            if (artifact == null || artifact.checksums() == null || artifact.checksums().sha256() == null
                    || !SHA256.matcher(artifact.checksums().sha256()).matches() || !isWebUrl(artifact.url())) {
                throw new IOException("Fill metadata lacks the requested server:default URL and SHA-256 for the pinned build");
            }
            URI download = URI.create(artifact.url());
            if ("https".equals(fill.getScheme()) && !"https".equalsIgnoreCase(download.getScheme())) {
                throw new IOException("Fill returned a non-HTTPS server download URL");
            }
            String expected = artifact.checksums().sha256().toLowerCase(Locale.ROOT);
            Path temporary = Files.createTempFile(entry, "paper-", ".part");
            try {
                // Discard error bodies rather than treating an HTTP error page as a JAR.
                var jarResponse = client.send(request(download, Duration.ofMinutes(3)), info -> info.statusCode() == 200
                        ? HttpResponse.BodySubscribers.ofFile(temporary) : HttpResponse.BodySubscribers.replacing(temporary));
                requireSuccess(jarResponse);
                String actual = sha256(temporary);
                if (!actual.equals(expected)) {
                    throw ServerDiagnostic.CHECKSUM.failure("Paper " + PaperTarget.VERSION + " build " + PaperTarget.BUILD
                            + " expected SHA-256 " + expected + " but downloaded " + actual + ".");
                }
                try {
                    Files.move(temporary, jar, ATOMIC_MOVE, REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    // The cache lock also excludes readers on providers without atomic moves.
                    Files.move(temporary, jar, REPLACE_EXISTING);
                }
                Files.writeString(checksum, expected + "\n");
            } finally {
                Files.deleteIfExists(temporary);
            }
        }
    }

    private static boolean isWebUrl(String value) {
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

    private HttpRequest request(URI uri, Duration timeout) {
        return HttpRequest.newBuilder(uri).header("User-Agent", userAgent).timeout(timeout).GET().build();
    }

    private static void requireSuccess(HttpResponse<?> response) throws IOException {
        if (response.statusCode() != 200) {
            throw new IOException("HTTP " + response.statusCode() + " for " + response.uri());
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
