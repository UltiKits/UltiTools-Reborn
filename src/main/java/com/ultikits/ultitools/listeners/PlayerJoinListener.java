package com.ultikits.ultitools.listeners;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarFile;

import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;

import com.ultikits.ultitools.annotations.EventListener;

@EventListener
public class PlayerJoinListener implements Listener {
    private final List<String> placeholderList = Arrays.asList("player", "server", "math", "vault", "localtime");

    private static final int MAX_ATTEMPTS = 3;
    private static final int MAX_CHECKS = 20;
    private final Set<String> pending = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> attempts = new ConcurrentHashMap<>();

    // make the word first letter uppercase
    public static String toUpperCaseFirstOne(String s) {
        if (Character.isUpperCase(s.charAt(0)))
            return s;
        else
            return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /**
     * Execute a command to download a PlaceholderAPI expansion.
     * This method is extracted from the scheduled task for testability.
     *
     * @param placeholder the placeholder expansion name to download
     */
    static void executeDownloadCommand(String placeholder) {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "papi ecloud download " + toUpperCaseFirstOne(placeholder));
    }

    /**
     * Execute a command to reload PlaceholderAPI.
     * This method is extracted from the scheduled task for testability.
     */
    static void executeReloadCommand() {
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "papi reload");
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Plugin placeholderApi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        if (placeholderApi == null || !placeholderApi.isEnabled()) {
            return;
        }
        try {
            Set<String> batch = new HashSet<>();
            long time = 30L;
            for (String name : placeholderList) {
                if (PlaceholderApiBridge.isRegistered(name)
                        || attempts.getOrDefault(name, 0) >= MAX_ATTEMPTS
                        || expansionFile(placeholderApi, name).exists() || !pending.add(name)) {
                    continue;
                }
                batch.add(name);
                FrameworkScheduling.scheduler().global().runLater(
                        Ticks.of(time), () -> download(placeholderApi, name, batch));
                time += 30L;
            }
            if (!batch.isEmpty()) {
                FrameworkScheduling.scheduler().global().runLater(
                        Ticks.of(time + 30L), () -> checkDownloads(placeholderApi, batch, MAX_CHECKS));
            }
        } catch (LinkageError error) {
            Bukkit.getLogger().warning("PlaceholderAPI became unavailable while handling player join: " + error.getClass().getSimpleName());
        }
    }

    private static File expansionFile(Plugin plugin, String name) {
        // eCloud uses the lower-case expansion index for the destination.
        return new File(plugin.getDataFolder(), "expansions/Expansion-" + name + ".jar");
    }

    private void download(Plugin plugin, String name, Set<String> batch) {
        if (!plugin.isEnabled() || PlaceholderApiBridge.isRegistered(name)
                || expansionFile(plugin, name).exists() || PlaceholderApiBridge.isDownloading(plugin, name)) {
            batch.remove(name);
            pending.remove(name);
            return;
        }
        attempts.merge(name, 1, Integer::sum);
        executeDownloadCommand(name);
    }

    private void checkDownloads(Plugin plugin, Set<String> batch, int remaining) {
        if (!plugin.isEnabled()) {
            pending.removeAll(batch);
            return;
        }
        boolean reload = false;
        for (var iterator = batch.iterator(); iterator.hasNext();) {
            String name = iterator.next();
            boolean registered = PlaceholderApiBridge.isRegistered(name);
            if (!registered && !installed(expansionFile(plugin, name))) {
                continue;
            }
            reload |= !registered;
            iterator.remove();
            pending.remove(name);
        }
        // Keep failed attempts reserved for about a minute before a join can retry.
        if (remaining > 1 && !batch.isEmpty()) {
            FrameworkScheduling.scheduler().global().runLater(
                    Ticks.of(60L), () -> checkDownloads(plugin, batch, remaining - 1));
        } else {
            pending.removeAll(batch);
        }
        if (reload) {
            executeReloadCommand();
        }
    }

    private static boolean installed(File file) {
        if (!file.isFile()) {
            return false;
        }
        // eCloud writes directly to the destination, which may still be incomplete.
        try (JarFile jar = new JarFile(file)) {
            return jar.stream().anyMatch(entry -> entry.getName().endsWith(".class"));
        } catch (IOException incomplete) {
            return false;
        }
    }

    private static final class PlaceholderApiBridge {
        private static boolean isDownloading(Plugin plugin, String name) {
            if (plugin instanceof me.clip.placeholderapi.PlaceholderAPIPlugin api) {
                var cloud = api.getCloudExpansionManager();
                return cloud != null && cloud.findCloudExpansionByName(name).filter(cloud::isDownloading).isPresent();
            }
            return false;
        }

        private static boolean isRegistered(String placeholder) {
            return me.clip.placeholderapi.PlaceholderAPI.isRegistered(placeholder);
        }
    }
}
