package com.ultikits.ultitools.ui.dialog.panel;

import com.ultikits.ultitools.ui.dialog.panel.ImageRegistry.Entry;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;

/** One optional batch per connection, after the framework pack has actually loaded. */
final class ImageDelivery {
    private static final Comparator<String> OWNER_ORDER = Comparator
            .comparing((String key) -> key.substring(key.indexOf(':') + 1)).thenComparing(Comparator.naturalOrder());
    final ImageRegistry registry = new ImageRegistry();
    private final Map<Player, Batch> connections = new IdentityHashMap<>();
    private final Map<Entry, Set<UUID>> failures = new IdentityHashMap<>();
    private Set<String> disabled = Set.of();
    private Set<String> merged = Set.of();
    private boolean enabled;
    private boolean send;

    ImageDelivery() { registry.removed = this::forget; }

    void reload(ConfigurationSection config, PanelSettings next, boolean reset, Consumer<String> warn) {
        var before = disabled;
        var oldMerged = merged;
        try {
            String root = "dialog-panel.images";
            if (config.isSet(root) && !config.isConfigurationSection(root)) throw new IllegalArgumentException();
            disabled = keys(config, root + ".disabled");
            merged = keys(config, root + ".merged");
            send = next.url() != null;
            enabled = send || next.mode().equals("merged");
        } catch (IllegalArgumentException invalid) {
            warn.accept("Invalid dialog-panel.images. Use lists of module:Name or plugin:Name. Images disabled.");
            disabled = merged = Set.of();
            enabled = send = false;
        }
        if (reset || !enabled) clear();
        else for (var entry : registry.entries.values()) {
            if (before.contains(entry.key) != disabled.contains(entry.key)
                    || oldMerged.contains(entry.key) != merged.contains(entry.key)) forget(entry);
        }
    }

    void checkKeys(Consumer<String> warn) {
        var unknown = new TreeSet<>(disabled);
        unknown.addAll(merged);
        for (var entry : registry.entries.values()) if (entry.namespace != null) unknown.remove(entry.key);
        for (String key : unknown) {
            warn.accept("No registered dialog images for " + key + ". Check the exact owner name in dialog-panel.images.");
        }
    }

    private static Set<String> keys(ConfigurationSection config, String path) {
        Object value = config.get(path);
        if (value == null) return Set.of();
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException();
        var result = new HashSet<String>();
        for (Object item : list) {
            if (!(item instanceof String key) || !(key.startsWith("module:") || key.startsWith("plugin:")))
                throw new IllegalArgumentException();
            String name = key.substring(key.indexOf(':') + 1);
            if (name.isBlank() || !name.equals(name.strip()) || name.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException();
            result.add(key);
        }
        return result;
    }

    private void forget(Entry entry) {
        failures.remove(entry);
        for (var batch : connections.values()) {
            batch.loaded.remove(entry);
            batch.discarded.remove(entry);
            batch.pending.replace(entry.id, entry, null); // Keep only the ID until the batch settles.
        }
    }

    void clear() { connections.clear(); failures.clear(); }
    void quit(Player p) { connections.remove(p); }

    private boolean eligible(Entry entry) {
        return send && entry.uri != null && !disabled.contains(entry.key) && !merged.contains(entry.key)
                && failures.getOrDefault(entry, Set.of()).size() < 3;
    }

    private List<Entry> selected() {
        var candidates = new TreeMap<String, Entry>(OWNER_ORDER);
        var conflicts = new HashSet<String>();
        for (var entry : registry.entries.values()) {
            if (eligible(entry) && candidates.putIfAbsent(entry.key, entry) != null) conflicts.add(entry.key);
        }
        var chosen = new ArrayList<Entry>();
        int total = 0;
        for (Entry entry : candidates.values()) {
            if (conflicts.contains(entry.key)) entry.once("duplicate-owner", "Multiple active registrations. Images paused.");
            else if (chosen.size() >= 8 || total + entry.bytes > 16_000_000) entry.once("limit", "Connection image limit reached.");
            else {
                chosen.add(entry);
                total += entry.bytes;
            }
        }
        return chosen;
    }

    boolean disabled(Entry entry) {
        return !enabled || disabled.contains(entry.key);
    }

    Entry available(Player p, Object owner) {
        Entry entry = registry.entries.get(owner);
        if (entry == null || disabled(entry)) return null;
        if (merged.contains(entry.key)) {
            if (entry.namespace == null) return null;
            for (var other : registry.entries.values()) {
                if (other != entry && other.namespace != null && other.key.equals(entry.key)) {
                    entry.once("duplicate-owner", "Multiple active registrations. Images paused.");
                    return null;
                }
            }
            return entry;
        }
        var batch = connections.get(p);
        return batch != null && batch.loaded.contains(entry) ? entry : null;
    }

    void offer(Player p) {
        if (!send || !p.isOnline() || connections.containsKey(p)) return;
        var batch = new Batch();
        connections.put(p, batch);
        batch.submit(p, selected());
    }

    boolean pending(Player player) {
        var batch = connections.get(player);
        return batch != null && !batch.pending.isEmpty();
    }

    boolean status(PlayerResourcePackStatusEvent event) {
        var batch = connections.get(event.getPlayer());
        if (batch == null) return false;
        boolean waiting = !batch.pending.isEmpty();
        batch.receive(event.getPlayer(), event.getID(), event.getStatus());
        return waiting && batch.pending.isEmpty();
    }

    private final class Batch {
        final Map<UUID, Entry> pending = new LinkedHashMap<>();
        final Set<Entry> loaded = new HashSet<>();
        final List<Entry> discarded = new ArrayList<>();
        boolean failed;
        boolean retried;
        boolean declined;

        void submit(Player p, List<Entry> entries) {
            if (entries.isEmpty()) return;
            try {
                var server = p.getServer();
                var existing = server.getServerResourcePack();
                if (server.isResourcePackRequired() || !p.isOnline()) return;
                for (var entry : entries) {
                    if (!eligible(entry)) continue;
                    if (entry.id.equals(PanelPack.ID) || (existing != null && entry.id.equals(existing.getId()))) {
                        entry.once("id-conflict", "Image pack ID already in use. Merge this pack instead.");
                    } else pending.put(entry.id, entry);
                }
                if (pending.isEmpty()) return;
                var packs = pending.values().stream()
                        .map(e -> ResourcePackInfo.resourcePackInfo(e.id, e.uri, e.hash)).toList();
                p.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
                        .packs(packs).replace(false).required(false).build());
            } catch (RuntimeException | LinkageError failure) {
                entries.forEach(e -> e.once("send", "Cannot send image pack."));
                pending.clear();
            }
        }

        void receive(Player p, UUID id, Status status) {
            if (status == Status.ACCEPTED || status == Status.DOWNLOADED) return;
            if (!pending.containsKey(id)) {
                if (ControlDelivery.ID.equals(id) && status == Status.FAILED_DOWNLOAD) {
                    failed = true;
                    retryDiscarded(p);
                }
                if (status != Status.SUCCESSFULLY_LOADED) loaded.removeIf(e -> e.id.equals(id));
                return;
            }
            recordStatus(p, pending.remove(id), status);
            retryDiscarded(p);
        }

        private void retryDiscarded(Player p) {
            if (!pending.isEmpty() || !failed || declined || retried || discarded.isEmpty()) return;
            retried = true;
            discarded.sort(Comparator.comparing(e -> e.key, OWNER_ORDER));
            submit(p, discarded);
        }

        private void recordStatus(Player p, Entry entry, Status status) {
            if (entry == null) {
                if (status == Status.DECLINED) declined = true;
                else if (status != Status.SUCCESSFULLY_LOADED && status != Status.DISCARDED) failed = true;
            } else switch (status) {
                case SUCCESSFULLY_LOADED -> {
                    loaded.add(entry);
                    if (failures.getOrDefault(entry, Set.of()).size() < 3) failures.remove(entry);
                }
                case DECLINED -> declined = true;
                case DISCARDED -> discarded.add(entry);
                default -> {
                    failed = true;
                    entry.once("download", "Image pack failed. Check the hosted ZIP and SHA-1.");
                    if (status == Status.FAILED_DOWNLOAD) {
                        var ids = failures.computeIfAbsent(entry, ignored -> new HashSet<>());
                        if (ids.size() < 3 && ids.add(p.getUniqueId()) && ids.size() == 3)
                            entry.once("paused", "Downloads paused after three players failed. Restart or change the source.");
                    }
                }
            }
        }
    }
}
