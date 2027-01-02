package com.ultikits.ultitools.ui.dialog.panel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.Plugin;

/** Optional overlay. An unknown server pack can replace only half the shaders. */
final class ControlDelivery {
    static final UUID ID = UUID.fromString("1b932d31-dc5a-45c7-82d0-951cd7e11cf4");
    static final String FILE_NAME = "ultitools-dialog-controls-2.zip";
    static final String URL = PanelSettings.RELEASE + FILE_NAME;
    private final Map<Player, ControlClock> active = new IdentityHashMap<>();
    private final Map<Player, UUID> other = new IdentityHashMap<>();
    private final Map<Player, Boolean> offered = new IdentityHashMap<>();
    private static final AtomicBoolean UNKNOWN_PACK_WARNED = new AtomicBoolean();
    private final AtomicBoolean warned;

    private final Set<UUID> failed = new HashSet<>();
    private Consumer<String> warning;
    private String mode = "auto";
    private String url;
    byte[] hash;
    PackRoutes routes;
    Plugin plugin;

    ControlDelivery() { this(UNKNOWN_PACK_WARNED); }

    ControlDelivery(AtomicBoolean warned) { this.warned = warned; }

    static PanelPack pack() throws IOException {
        var files = new TreeMap<String,byte[]>();
        // One shader set per client format. Java 26.3 is 97.1, Java 26.4 and 26.4.1 are 104.0.
        files.put("pack.mcmeta", """
                {"pack":{"description":"UltiTools dialog controls","min_format":[97,1],"max_format":[104,0]},
                "overlays":{"entries":[{"directory":"controls","min_format":[97,1],"max_format":[97,1]},
                {"directory":"controls_26_4","min_format":[104,0],"max_format":[104,0]}]}}
                """.getBytes(StandardCharsets.UTF_8));
        for (String overlay : List.of("controls","controls_26_4"))
            for (String name : List.of("gui.vsh","text.vsh","text.fsh","position_tex_color.vsh","position_tex_color.fsh"))
                files.put(overlay + "/assets/minecraft/shaders/core/" + name, shader(overlay + "/" + name));
        return PanelPack.archive(files);
    }

    // Stored ZIP entries. Keep preprocessor line breaks and omit source-only comments.
    private static byte[] shader(String path) throws IOException {
        try (var in = ControlDelivery.class.getResourceAsStream("/dialog-assets/" + path)) {
            if (in == null) throw new IOException("Missing shader " + path);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
                    .map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("//"))
                    .collect(java.util.stream.Collectors.joining("\n","","\n")).getBytes(StandardCharsets.UTF_8);
        }
    }

    void reload(ConfigurationSection config, String version, Consumer<String> warn) {
        reload(config,version,warn,false);
    }

    void reload(ConfigurationSection config, String version, Consumer<String> warn, boolean local) {
        warning = warn;
        var pack = PanelSettings.Pack.read(config, version, true, warn, local);
        mode = pack.mode();
        String next = pack.url();
        if (!Objects.equals(url, next)) {
            failed.clear();
            if (routes != null) routes.resetControls();
            offered.clear();
        }
        url = next;
    }

    private boolean eligible(Player player) {
        if (url == null || plugin == null) return false;
        if ("on".equals(mode)) return true;
        if (!"auto".equals(mode)) return false;
        UUID id = other.get(player);
        if (id == null) return true;
        // Use the direct sink so PanelDelivery never caches a client-supplied ID in a log key.
        if (warned.compareAndSet(false, true)) warning.accept("Unknown server pack " + id + ". Using dark controls. "
                + "Check assets/minecraft/shaders/core/ for text, position_tex_color and gui (including overlays). If absent set dialog-panel.controls to 'on' and reconnect.");
        return false;
    }

    boolean offer(Player player, Consumer<String> warn) {
        if (plugin == null || url == null || "off".equals(mode)) return false;
        if (failed.size() >= 3 || failed.contains(player.getUniqueId())) return false;
        var serverPack = player.getServer().getServerResourcePack();
        if (serverPack != null) other.put(player, serverPack.getId());
        if (!eligible(player) || player.getServer().isResourcePackRequired()
                || ID.equals(other.get(player)) || offered.containsKey(player)) return false;
        sendPack(player, warn);
        return offered.containsKey(player);
    }

    private void sendPack(Player player, Consumer<String> warn) {
        try {
            if (hash == null) hash = HexFormat.of().parseHex(pack().sha1());
            offered.put(player, false);
            if (routes == null) player.addResourcePack(ID, url, hash.clone(), null, false);
            else if (!routes.send(player,ID,hash,url)) offered.remove(player);
        } catch (IOException | RuntimeException | LinkageError failure) {
            offered.remove(player);
            warn.accept("Cannot offer dialog controls. Using dark controls.");
        }
    }

    void status(PlayerResourcePackStatusEvent event, ImageRegistry registry) {
        Player player = event.getPlayer();
        UUID id = event.getID();
        if (ID.equals(id)) {
            if (!offered.containsKey(player)) return;
            var status = event.getStatus();
            offered.put(player, status == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED);
            if (status == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD && failed.size() < 3
                    && failed.add(player.getUniqueId()) && failed.size() == 3) {
                warning.accept("Dialog controls downloads failed for three players. Offers paused until restart or a URL change.");
            }
        } else if (registry.entries.values().stream().noneMatch(entry -> id.equals(entry.id))) {
            other.put(player, id);
        }
    }

    boolean ready(Player player) {
        return "merged".equals(mode) || Boolean.TRUE.equals(offered.get(player)) && eligible(player);
    }

    Runnable open(Player player, int band, Consumer<String> warn) {
        stop(player);
        if (ready(player)) {
            try {
                var clock = new ControlClock(player, band);
                clock.start(plugin);
                active.put(player, clock);
                return () -> { if (active.remove(player, clock)) clock.stop(); };
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                warn.accept("Cannot signal form colors. Using dark controls.");
            }
        }
        return () -> {};
    }

    void stop(Player player) {
        var clock = active.remove(player);
        if (clock != null) clock.stop();
    }

    void quit(Player player) {
        stop(player);
        offered.remove(player);
        other.remove(player);
    }

    void clear() {
        List.copyOf(active.keySet()).forEach(this::stop);
        offered.clear();
        other.clear();
    }
}
