package com.ultikits.ultitools.ui.dialog.panel;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.plugin.Plugin;

/** Main thread only, except for removal of pending GET keys by the network thread. */
final class PackRoutes {
    private final Map<Player,Set<UUID>> other = new IdentityHashMap<>();
    private final Map<Player,String> sites = new IdentityHashMap<>();
    private final Map<Player,Attempt> panels = new IdentityHashMap<>(), controls = new IdentityHashMap<>();
    private final LinkedHashMap<String,Set<UUID>> failures = new LinkedHashMap<>();
    private final Map<String,Object> pending = new ConcurrentHashMap<>();
    private final String panelPath, controlPath;
    private final boolean snapshot;
    private final Consumer<String> once;
    private Plugin plugin;
    PackHttp http;
    private Runnable remove;

    PackRoutes(PanelPack panel, PanelPack control, boolean snapshot, Consumer<String> once) {
        panelPath = "/" + panel.sha1() + ".zip";
        controlPath = "/" + control.sha1() + ".zip";
        this.snapshot = snapshot;
        this.once = once;
        // The vanilla username header is only a correlation hint, never an authorization signal.
        http = new PackHttp(Map.of(panelPath,panel.bytes(),controlPath,control.bytes()),
                (path,user) -> pending.remove(path+user));
    }

    boolean configure(ConfigurationSection config, Plugin owner) {
        plugin = owner;
        try {
            var base = PanelSettings.Pack.read(config,"",false,ignored -> {},true);
            var overlay = PanelSettings.Pack.read(config,"",true,ignored -> {},true);
            if (owner != null && PanelSettings.selfHost(config,once)
                    && !owner.getServer().getServerConfig().isProxyEnabled()
                    && ("".equals(base.url()) || (!"off".equals(base.mode()) && "".equals(overlay.url())))) {
                if (remove == null) remove = http.listen();
                http.enabled = true;
                return true;
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            once.accept("Cannot install the dialog pack listener. Self-hosting unavailable.");
        }
        http.close();
        return false;
    }

    static String address(InetSocketAddress address) {
        if (address == null || address.getPort() == 0) return "";
        // From Java 26.4 on, a client that was redirected appends ?_o= and the address that the player typed.
        String name = address.getHostString().split("\\?",2)[0].toLowerCase(Locale.ROOT);
        // Paper removes the final dot of an SRV target only if nothing follows it.
        if (name.endsWith(".")) name = name.substring(0,name.length()-1);
        if (name.isEmpty() || name.length() > 253 || !name.matches("[a-z0-9.\\[\\]:-]+")) return "";
        if (name.contains(":") && !name.startsWith("[")) name = "["+name+"]";
        try {
            return URI.create("http://"+name+":"+address.getPort()).parseServerAuthority().toString();
        } catch (IllegalArgumentException | java.net.URISyntaxException invalid) {
            return "";
        }
    }

    private String choose(Player p) {
        if (http.broken) once.accept("Cannot attach the dialog pack listener. Self-hosting unavailable.");
        if (!http.enabled || http.broken || http.proxyProtocol || p.getHAProxyAddress() != null) return "";
        var site = address(p.getVirtualHost());
        return failures.getOrDefault(site,Set.of()).size() >= 3 ? "" : site;
    }

    private Map<Player,Attempt> attempts(UUID id) { return PanelPack.ID.equals(id) ? panels : controls; }

    boolean send(Player p, UUID id, byte[] hash, String url) {
        if (!url.isEmpty()) {
            p.addResourcePack(id,url,hash.clone(),null,false);
            return true;
        }
        String site = sites.computeIfAbsent(p,this::choose);
        boolean panel = PanelPack.ID.equals(id);
        String path = panel ? panelPath : controlPath;
        String official = panel ? PanelSettings.RELEASE+PanelPack.FILE_NAME : ControlDelivery.URL;
        if (site.isEmpty() && snapshot) {
            once.accept(PanelSettings.NO_RELEASE);
            return false;
        }
        if (!site.isEmpty()) {
            var attempt = new Attempt(site,path+p.getName(),hash,official);
            attempts(id).put(p,attempt);
            pending.put(attempt.key,attempt.token);
        }
        try {
            p.addResourcePack(id,site.isEmpty() ? official : site+path,hash.clone(),null,false);
        } catch (RuntimeException | LinkageError failure) {
            var a = attempts(id).remove(p);
            if (a != null) pending.remove(a.key,a.token);
            throw failure;
        }
        return true;
    }

    private final class Attempt {
        final String site, key, official;
        final byte[] hash;
        final Object token = new Object(), start = http.interruption;
        int generation;
        boolean accepted, downloaded, retry, done, counted;

        Attempt(String site, String key, byte[] hash, String official) {
            this.site = site;
            this.key = key;
            this.hash = hash;
            this.official = official;
        }

        void watch(Player p) {
            int round = ++generation;
            if (other.containsKey(p)) return;
            Runnable check = () -> {
                if (round == generation && pending.get(key) == token) failed(p);
            };
            p.getScheduler().runDelayed(plugin, ignored -> check.run(), check, 200L);
        }

        void failed(Player p) {
            if (counted || start != http.interruption || other.containsKey(p)) return;
            counted = true;
            if (!failures.containsKey(site) && failures.size() >= 256) failures.pollFirstEntry();
            var ids = failures.computeIfAbsent(site,ignored -> new HashSet<>());
            if (ids.size() < 3 && ids.add(p.getUniqueId()) && ids.size() == 3)
                once.accept("Dialog pack self-hosting paused for an unreachable join address.");
        }

        boolean consume(Player p, UUID id, Status status) {
            if (done) return status != Status.DISCARDED && status != Status.FAILED_RELOAD;
            if (status == Status.ACCEPTED) {
                if (!accepted && !retry) watch(p);
                accepted = true;
                return true;
            }
            if (retry && !accepted && (status == Status.FAILED_DOWNLOAD || status == Status.INVALID_URL
                    || status == Status.DOWNLOADED || status == Status.SUCCESSFULLY_LOADED)) return true;
            boolean missing = pending.remove(key,token);
            if (status == Status.DOWNLOADED) {
                downloaded = true;
                return true;
            }
            if (status == Status.SUCCESSFULLY_LOADED && retry && !downloaded) return true;
            done = true;
            if (retry) return status == Status.FAILED_DOWNLOAD && !counted;
            if (status == Status.SUCCESSFULLY_LOADED) failures.remove(site);
            if (status != Status.FAILED_DOWNLOAD && status != Status.INVALID_URL) return false;
            if (missing) failed(p);
            if (counted && missing && start == http.interruption) sites.put(p,"");
            else counted = false;
            if (!snapshot) {
                retry = true;
                accepted = downloaded = done = false;
                try {
                    p.addResourcePack(id,official,hash.clone(),null,false);
                } catch (RuntimeException | LinkageError failure) {
                    done = true;
                    once.accept("Cannot retry the dialog pack download.");
                }
            } else once.accept(PanelSettings.NO_RELEASE);
            return true;
        }
    }

    boolean consume(PlayerResourcePackStatusEvent event) {
        var id = event.getID();
        var p = event.getPlayer();
        if (PanelPack.ID.equals(id) || ControlDelivery.ID.equals(id)) {
            var attempt = attempts(id).get(p);
            return attempt != null && attempt.consume(p,id,event.getStatus());
        }
        // Vanilla serializes downloads even when multiple packs are already accepted.
        if (event.getStatus() == Status.ACCEPTED) {
            var ids = other.computeIfAbsent(p,ignored -> new HashSet<>());
            if (ids.size() < 32) ids.add(id);
        } else if (other.containsKey(p) && other.get(p).remove(id) && other.get(p).isEmpty()) {
            other.remove(p);
            for (var map : List.of(panels,controls)) {
                var a = map.get(p);
                if (a != null && a.accepted && pending.get(a.key) == a.token) a.watch(p);
            }
        }
        return false;
    }

    void quit(Player player) {
        other.remove(player);
        sites.remove(player);
        for (var map : List.of(panels,controls)) {
            var a = map.remove(player);
            if (a != null) pending.remove(a.key,a.token);
        }
    }

    void resetControls() {
        controls.values().forEach(a -> pending.remove(a.key,a.token));
        controls.clear();
    }

    void reset() {
        sites.clear();
        panels.clear();
        controls.clear();
        pending.clear();
    }

    void close() {
        other.clear();
        http.close();
        if (remove != null) remove.run();
        reset();
    }
}
