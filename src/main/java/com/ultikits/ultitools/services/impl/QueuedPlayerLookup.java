package com.ultikits.ultitools.services.impl;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.services.PlayerLookup;

/** The framework's {@link PlayerLookup}: cached names at once, the rest one by one on a worker. */
@ApiStatus.Internal
public final class QueuedPlayerLookup implements PlayerLookup {
    private final Scheduler scheduler;
    // Paper holds one lock for the whole request, so parallel lookups would only park more workers.
    private CompletableFuture<?> last = CompletableFuture.completedFuture(null);

    public QueuedPlayerLookup(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Override
    public CompletionStage<Optional<OfflinePlayer>> find(String name) {
        if (name.isBlank()) return CompletableFuture.completedStage(Optional.empty());
        OfflinePlayer known = Bukkit.getPlayerExact(name);
        if (known == null) known = Bukkit.getOfflinePlayerIfCached(name);
        if (known != null) return CompletableFuture.completedStage(Optional.of(known));
        return enqueue(name).minimalCompletionStage();
    }

    private synchronized CompletableFuture<Optional<OfflinePlayer>> enqueue(String name) {
        var lookup = last.handle((result, failure) -> null)
                .thenCompose(ready -> scheduler.async().supply(() -> request(name)));
        last = lookup;
        return lookup;
    }

    private static Optional<OfflinePlayer> request(String name) {
        OfflinePlayer player = Bukkit.getOfflinePlayer(name);
        // Paper's own check for asking the profile service. If that finds nothing, Paper makes up this UUID.
        boolean madeUp = Bukkit.getServerConfig().isProxyOnlineMode()
                && player.getUniqueId().equals(offlineId(name));
        return madeUp ? Optional.empty() : Optional.of(player);
    }

    private static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
    }
}
