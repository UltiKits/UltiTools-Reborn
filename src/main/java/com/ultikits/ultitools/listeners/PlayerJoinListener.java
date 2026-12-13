package com.ultikits.ultitools.listeners;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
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

    CompletableFuture<File> downloadExpansion(String name) {
        return PlaceholderApiBridge.download(name);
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
            Map<String, CompletableFuture<File>> batch = new HashMap<>();
            long time = 30L;
            for (String name : placeholderList) {
                if (PlaceholderApiBridge.isRegistered(name)
                        || attempts.getOrDefault(name, 0) >= MAX_ATTEMPTS
                        || expansionFile(placeholderApi, name).exists() || !pending.add(name)) {
                    continue;
                }
                batch.put(name, CompletableFuture.completedFuture(null));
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

    private void download(Plugin plugin, String name, Map<String, CompletableFuture<File>> batch) {
        File destination = expansionFile(plugin, name);
        if (!plugin.isEnabled() || PlaceholderApiBridge.isRegistered(name) || destination.exists()) {
            batch.remove(name);
            pending.remove(name);
            return;
        }
        attempts.merge(name, 1, Integer::sum);
        var transfer = downloadExpansion(name);
        batch.put(name, transfer);
        // Only inspect a destination absent at dispatch, once its writer has finished.
        transfer.whenComplete((file, failure) -> {
            if (!transfer.isCancelled() && (failure != null || file != null)) {
                quarantineIncomplete(destination);
            }
        });
    }

    private static void quarantineIncomplete(File destination) {
        var path = destination.toPath();
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || installed(destination)) {
            return;
        }
        try {
            Files.move(path, path.resolveSibling(path.getFileName() + ".partial-" + UUID.randomUUID()));
        } catch (IOException error) {
            Bukkit.getLogger().warning("Could not set aside incomplete expansion " + path + ": " + error.getMessage());
        }
    }

    private void checkDownloads(Plugin plugin, Map<String, CompletableFuture<File>> batch, int remaining) {
        if (!plugin.isEnabled()) {
            release(batch);
            return;
        }
        boolean reload = false;
        for (String name : batch.keySet()) {
            if (PlaceholderApiBridge.isRegistered(name)) {
                continue;
            }
            var transfer = batch.get(name);
            if (Future.State.SUCCESS.equals(transfer.state())
                    && transfer.resultNow() != null && installed(transfer.resultNow())) {
                reload = true;
            } else if (remaining > 1) {
                // Wait for the whole batch so a slow sibling does not cause a second reload.
                FrameworkScheduling.scheduler().global().runLater(
                        Ticks.of(60L), () -> checkDownloads(plugin, batch, remaining - 1));
                return;
            }
        }
        release(batch);
        if (reload) {
            executeReloadCommand();
        }
    }

    private void release(Map<String, CompletableFuture<File>> batch) {
        // A refresh can cancel the future without interrupting its writer. In that case
        // keep the reservation until restart rather than risk overlapping downloads.
        batch.forEach((name, transfer) -> transfer.whenComplete((file, failure) -> {
            if (!transfer.isCancelled()) {
                pending.remove(name);
            }
        }));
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

    static final class PlaceholderApiBridge {
        private static CompletableFuture<File> download(String name) {
            return download(name, me.clip.placeholderapi.PlaceholderAPIPlugin.getInstance().getCloudExpansionManager(),
                    System.getenv("PAPI_BLOCKED_EXPANSIONS"));
        }

        static CompletableFuture<File> download(String name,
                me.clip.placeholderapi.expansion.manager.CloudExpansionManager cloud, String blocked) {
            // Preserve the eCloud command's block list and verified-version policy.
            if (blocked != null && Arrays.stream(blocked.split(",")).anyMatch(name::equalsIgnoreCase)) {
                return CompletableFuture.completedFuture(null);
            }
            var expansion = cloud == null ? null : cloud.findCloudExpansionByName(name).orElse(null);
            var version = expansion == null ? null : expansion.getVersion();
            if (version == null || !version.isVerified() || cloud.isDownloading(expansion)) {
                return CompletableFuture.completedFuture(null);
            }
            return cloud.downloadExpansion(expansion, version);
        }

        private static boolean isRegistered(String placeholder) {
            return me.clip.placeholderapi.PlaceholderAPI.isRegistered(placeholder);
        }
    }
}
