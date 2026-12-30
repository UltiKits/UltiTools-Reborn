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
            var base = PanelSettings.Pack.read(config,"",false,_ -> {},true);
            var overlay = PanelSettings.Pack.read(config,"",true,_ -> {},true);
            if (owner != null && config.getBoolean("dialog-panel.self-host",true)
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
        String name = address.getHostString().toLowerCase(Locale.ROOT);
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
        if (site.isEmpty()) {
            if (snapshot) {
                once.accept(PanelSettings.NO_RELEASE);
                return false;
            }
        } else {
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
        final Object token = new Object();
        boolean accepted, downloaded, retry, done, counted;

        Attempt(String site, String key, byte[] hash, String official) {
            this.site = site;
            this.key = key;
            this.hash = hash;
            this.official = official;
        }

        void failed(UUID player) {
            if (counted) return;
            counted = true;
            if (!failures.containsKey(site) && failures.size() >= 256) failures.pollFirstEntry();
            var ids = failures.computeIfAbsent(site,_ -> new HashSet<>());
            if (ids.size() < 3 && ids.add(player) && ids.size() == 3)
                once.accept("Dialog pack self-hosting paused for an unreachable join address.");
        }

        boolean consume(Player p, UUID id, Status status) {
            if (done) return status != Status.DISCARDED;
            if (status == Status.ACCEPTED) {
                if (!accepted && !retry) p.getScheduler().runDelayed(plugin,_ -> {
                    if (pending.remove(key,token)) failed(p.getUniqueId());
                },null,200L);
                accepted = true;
                return true;
            }
            if (retry && !accepted && (status == Status.FAILED_DOWNLOAD || status == Status.INVALID_URL
                    || status == Status.DOWNLOADED || status == Status.SUCCESSFULLY_LOADED)) return true;
            pending.remove(key,token);
            if (status == Status.DOWNLOADED) {
                downloaded = true;
                return true;
            }
            if (status == Status.SUCCESSFULLY_LOADED && retry && !downloaded) return true;
            done = true;
            if (retry) return false;
            if (status == Status.SUCCESSFULLY_LOADED) failures.remove(site);
            if (status != Status.FAILED_DOWNLOAD && status != Status.INVALID_URL) return false;
            failed(p.getUniqueId());
            sites.put(p,"");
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
        if (!PanelPack.ID.equals(id) && !ControlDelivery.ID.equals(id)) return false;
        var attempt = attempts(id).get(event.getPlayer());
        return attempt != null && attempt.consume(event.getPlayer(),id,event.getStatus());
    }

    void quit(Player player) {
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
        http.close();
        if (remove != null) remove.run();
        reset();
    }
}
