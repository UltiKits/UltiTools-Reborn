package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.ui.layout.DialogImages;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.function.Supplier;
import org.jetbrains.annotations.ApiStatus;

/** Server-thread registry, scoped to one UI manager. A service instance identifies one attachment. */
@ApiStatus.Internal
public final class ImageRegistry {
    Consumer<Entry> removed = ignored -> {};
    final Map<Object, Entry> entries = new IdentityHashMap<>();

    public DialogImages bind(Object owner, String key, PluginCodeSource source, Supplier<Path> directory,
                             BiConsumer<Level, String> log) {
        var entry = new Entry(key, log);
        entries.put(owner, entry);
        Thread server = Thread.currentThread();
        return new DialogImages() {
            @Override public void generate() { register(null, null, false); }
            @Override public void offer(String url, String sha1) { register(url, sha1, true); }

            @SuppressWarnings("PMD.CompareObjectsWithEquals") // Both the thread and attachment require identity.
            private void register(String url, String sha1, boolean publish) {
                if (Thread.currentThread() != server) throw new IllegalStateException("Use the server thread");
                if (entries.get(owner) != entry) return;
                if (entry.registrationAttempted) {
                    entry.once("duplicate", "Ignoring repeated registration. Only the first call to generate or offer takes effect.");
                    return;
                }
                entry.registrationAttempted = true;
                try {
                    ImagePack pack = ImagePack.generate(key, source);
                    pack.write(directory.get().resolve("dialog-images"));
                    entry.load(pack, url, sha1, publish);
                } catch (ImagePack.Invalid invalid) {
                    entry.once("invalid", invalid.getMessage());
                } catch (IOException | RuntimeException | LinkageError failure) {
                    entry.once("generation", "Check PNG files and output permissions (" + failure.getClass().getSimpleName() + ")");
                }
            }
        };
    }

    public void remove(Object owner) {
        var previous = entries.remove(owner);
        if (previous != null) removed.accept(previous);
    }
    public void clear() { entries.values().forEach(removed); entries.clear(); }

    static final class Entry {
        final String key;
        final BiConsumer<Level, String> log;
        final Set<String> warnings = new HashSet<>();
        boolean registrationAttempted;
        String namespace;
        String hash;
        int bytes;
        URI uri;
        UUID id;
        Map<String, ImagePack.Size> sizes = Map.of();

        Entry(String key, BiConsumer<Level, String> log) { this.key = key; this.log = log; }

        void imageWarning(String name, String reason) {
            if (warnings.add("image:" + name)) log.accept(Level.WARNING, "Dialog images for " + key + ": " + reason);
        }

        void once(String site, String reason) {
            if (warnings.add(site)) log.accept(Level.WARNING, "Dialog images for " + key + ": " + reason);
        }

        void load(ImagePack pack, String address, String sha1, boolean publish) {
            namespace = pack.namespace();
            hash = pack.zip().sha1();
            bytes = pack.zip().bytes().length;
            sizes = pack.sizes();
            id = UUID.nameUUIDFromBytes(namespace.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String result = "Local only. Upload this ZIP or merge its assets.";
            if (publish) {
                URI candidate = https(address);
                if (candidate == null) result = "Local only. Supply a public HTTPS URL.";
                else if (!hash.equalsIgnoreCase(sha1)) result = "Local only. Check SHA-1.";
                else {
                    uri = candidate;
                    result = "Registered.";
                }
            }
            String message = result + " dialog-images/" + pack.file() + " (" + bytes + " B, SHA-1 " + hash + ", " + namespace + ")";
            if (publish && uri == null) once("publish", message);
            else log.accept(Level.INFO, "Dialog images for " + key + ": " + message);
        }

        private static URI https(String address) {
            if (address == null || address.length() > 2048) return null;
            try {
                URI url = URI.create(address);
                if ("https".equalsIgnoreCase(url.getScheme()) && url.getHost() != null && url.getUserInfo() == null
                        && url.getPort() != 0 && url.getPort() <= 65535 && !url.getRawAuthority().endsWith(":")
                        && url.getFragment() == null && url.toASCIIString().length() <= 2048) return URI.create(url.toASCIIString());
            } catch (IllegalArgumentException ignored) { /* The exception may contain the address. */ }
            return null;
        }
    }
}
