package com.ultikits.ultitools.text.internal;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.compat.LimitedBody;
import com.ultikits.ultitools.utils.FrameworkTls;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.jetbrains.annotations.Nullable;

/**
 * Minecraft's language files: the operator's own, then the cache, then Mojang's servers. Blocking, for one thread.
 * A download follows the SHA-1 chain from the version manifest to the language file.
 */
final class LanguageFiles {
    static final int MAX_FILE_BYTES = 4 * 1024 * 1024;
    private static final String SHA1 = "[0-9a-f]{40}";

    private final Path root;
    private final String version;
    private final Source source;
    private final Consumer<String> warn;
    private @Nullable Map<String, Asset> index;

    /** Where the files come from. {@code allowed} is asked about every address before it is opened. */
    record Source(URI manifest, String assets, Predicate<URI> allowed, Duration timeout) {
        private static final Set<String> HOSTS = Set.of("piston-meta.mojang.com", "resources.download.minecraft.net");

        static Source mojang() {
            return new Source(URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"),
                    "https://resources.download.minecraft.net/", Source::official, Duration.ofSeconds(30));
        }

        static boolean official(URI address) {
            return "https".equals(address.getScheme()) && address.getPort() == -1 && address.getRawUserInfo() == null
                    && HOSTS.contains(address.getHost());
        }
    }

    /** A file the operator supplied that cannot be used. */
    static final class BadCustomFile extends IOException {
        private static final long serialVersionUID = 1L;

        BadCustomFile(Path file, String reason) {
            super("Cannot use the language file " + file + ": " + reason);
        }
    }

    /** Texts by translation key, empty when Mojang has no such language. */
    record Loaded(Map<String, String> texts, boolean downloaded) {}

    private record Asset(String hash, int size) {}

    LanguageFiles(Path root, String version, Source source, Consumer<String> warn) {
        this.root = root;
        this.version = version;
        this.source = source;
        this.warn = warn;
    }

    /**
     * @param code   a language code already limited to lower-case letters and one underscore
     * @param online whether a file that is not on disk may be downloaded
     * @return {@code null} when the file is not on disk and may not be downloaded
     */
    @Nullable Loaded read(String code, boolean online) throws IOException, InterruptedException {
        Path custom = root.resolve("custom").resolve(code + ".json");
        if (Files.exists(custom)) {
            return new Loaded(readCustom(custom), false);
        }
        byte[] cached = readCached(code);
        if (cached != null) {
            return new Loaded(parse(cached), false);
        }
        return online ? download(code) : null;
    }

    private static Map<String, String> readCustom(Path file) throws BadCustomFile {
        try {
            byte[] bytes = readLimited(file);
            if (bytes.length > MAX_FILE_BYTES) {
                throw new BadCustomFile(file, "it is larger than 4 MiB");
            }
            var texts = parse(bytes);
            if (texts.isEmpty()) {
                throw new BadCustomFile(file, "it contains no item or block names");
            }
            return texts;
        } catch (BadCustomFile known) {
            throw known;
        } catch (IOException failure) {
            throw new BadCustomFile(file, failure.getMessage());
        }
    }

    private static byte[] readLimited(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(MAX_FILE_BYTES + 1);
        }
    }

    /** A cached file carries its own checksum in its name, so it needs no network to be checked. */
    private byte @Nullable [] readCached(String code) {
        Path directory = root.resolve(version);
        if (!Files.isDirectory(directory)) {
            return null;
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, code + ".*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                String hash = name.substring(code.length() + 1, name.length() - ".json".length());
                byte[] bytes = readLimited(file);
                if (sha1(bytes).equals(hash)) {
                    return bytes;
                }
                Files.delete(file);
            }
        } catch (IOException unreadable) {
            warn.accept("Cannot read the item name cache in " + directory + ": " + unreadable);
        }
        return null;
    }

    private Loaded download(String code) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(source.timeout())
                .sslContext(FrameworkTls.context()).build();
        try {
            if (index == null) {
                index = readIndex(client);
            }
            Asset asset = index.get(code);
            if (asset == null) {
                return new Loaded(Map.of(), true);
            }
            URI address = URI.create(source.assets() + asset.hash().substring(0, 2) + "/" + asset.hash());
            byte[] bytes = fetch(client, address, asset.size(), asset.hash());
            var texts = parse(bytes);
            store(code, asset.hash(), bytes);
            return new Loaded(texts, true);
        } finally {
            client.shutdownNow();
        }
    }

    private Map<String, Asset> readIndex(HttpClient client) throws IOException, InterruptedException {
        try {
            JsonObject entry = null;
            for (JsonElement candidate : json(fetch(client, source.manifest(), MAX_FILE_BYTES, null)).getAsJsonArray("versions")) {
                if (version.equals(candidate.getAsJsonObject().get("id").getAsString())) {
                    entry = candidate.getAsJsonObject();
                    break;
                }
            }
            if (entry == null) {
                throw new IOException("Mojang lists no Minecraft version " + version);
            }
            JsonObject assets = json(fetchListed(client, entry)).getAsJsonObject("assetIndex");
            return languages(json(fetchListed(client, assets)).getAsJsonObject("objects"));
        } catch (IllegalStateException | UnsupportedOperationException | NullPointerException
                 | NumberFormatException | ClassCastException malformed) {
            throw new IOException("Mojang's file list has an unexpected format", malformed);
        }
    }

    private static Map<String, Asset> languages(JsonObject objects) throws IOException {
        var result = new HashMap<String, Asset>();
        String prefix = "minecraft/lang/";
        for (var object : objects.entrySet()) {
            String name = object.getKey();
            if (name.startsWith(prefix) && name.endsWith(".json")) {
                var value = object.getValue().getAsJsonObject();
                String hash = value.get("hash").getAsString();
                int size = value.get("size").getAsInt();
                if (!hash.matches(SHA1) || size < 0 || size > MAX_FILE_BYTES) {
                    throw new IOException("Mojang's file list has an invalid entry for " + name);
                }
                result.put(name.substring(prefix.length(), name.length() - ".json".length()), new Asset(hash, size));
            }
        }
        return result;
    }

    /** Fetches the file an entry with {@code url} and {@code sha1} describes. */
    private byte[] fetchListed(HttpClient client, JsonObject entry) throws IOException, InterruptedException {
        URI address;
        try {
            address = URI.create(entry.get("url").getAsString());
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Mojang's file list has an invalid address", invalid);
        }
        return fetch(client, address, MAX_FILE_BYTES, entry.get("sha1").getAsString());
    }

    private byte[] fetch(HttpClient client, URI address, int limit, @Nullable String hash)
            throws IOException, InterruptedException {
        if (!source.allowed().test(address)) {
            throw new IOException("Refused the address " + address);
        }
        var request = HttpRequest.newBuilder(address).header("User-Agent", "UltiTools").build();
        var answer = client.sendAsync(request, LimitedBody.of(HttpResponse.BodyHandlers.ofByteArray(), limit));
        HttpResponse<byte[]> response;
        try {
            // A request timeout ends with the headers. This one also covers the body.
            response = answer.get(source.timeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException late) {
            answer.cancel(true);
            throw new IOException("No complete answer in time from " + address.getHost(), late);
        } catch (ExecutionException failure) {
            throw new IOException("Cannot download from " + address.getHost() + ": " + failure.getCause(), failure);
        }
        if (response.statusCode() != 200) {
            throw new IOException(address.getHost() + " answered with status " + response.statusCode());
        }
        if (hash != null && !sha1(response.body()).equals(hash)) {
            throw new IOException("The checksum of a file from " + address.getHost() + " does not match");
        }
        return response.body();
    }

    /** The texts are usable without the cache, so a full or read-only disk only costs another download later. */
    private void store(String code, String hash, byte[] bytes) {
        Path directory = root.resolve(version);
        try {
            Files.createDirectories(directory);
            Path partial = Files.createTempFile(directory, code, ".tmp");
            try {
                Files.write(partial, bytes);
                Files.move(partial, directory.resolve(code + "." + hash + ".json"), StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(partial);
            }
        } catch (IOException failure) {
            warn.accept("Cannot save item names in " + directory + ": " + failure);
        }
    }

    private static JsonObject json(byte[] bytes) throws IOException {
        try {
            return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException malformed) {
            throw new IOException("it is not a valid JSON object", malformed);
        }
    }

    /** Keeps the keys item names are made of. */
    private static Map<String, String> parse(byte[] bytes) throws IOException {
        var texts = new HashMap<String, String>();
        for (var entry : json(bytes).entrySet()) {
            boolean name = entry.getKey().startsWith("item.") || entry.getKey().startsWith("block.");
            if (name && entry.getValue().isJsonPrimitive()) {
                texts.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return texts;
    }

    private static String sha1(byte[] bytes) {
        try {
            // Mojang publishes SHA-1 only.
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(bytes)); // nosemgrep
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }
}
