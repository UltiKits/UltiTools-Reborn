package com.ultikits.testfixtures.playerdata;

import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.playerdata.PlayerData;
import com.ultikits.ultitools.playerdata.PlayerDataService;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

/** Third-party code that uses only the public API; a module and an external plugin share it unchanged. */
@Service
public class TradeSettingsService {
    /** Every instance created so far. It only grows, so a test cannot miss a new copy. */
    public static final AtomicInteger CREATED = new AtomicInteger();
    public final PlayerData<TradeSettings> settings;
    public boolean refusedOnDestroy;

    public TradeSettingsService(PlayerDataService players) {
        settings = players.of(TradeSettings.class);
        CREATED.incrementAndGet();
    }

    public String describe(UUID player) {
        var known = settings.get(player);
        return known.row().map(row -> "trades=" + row.getTrades()).orElse(known.isLoaded() ? "no row" : "not loaded");
    }

    public CompletableFuture<ModifyResult> countTrade(UUID player) {
        return settings.change(player, TradeSettingsService::addTrade);
    }

    public static boolean addTrade(TradeSettings row) {
        row.setTrades(row.getTrades() + 1);
        return true;
    }

    @PreDestroy
    public void tooLate() {
        try {
            settings.change(new UUID(0, 1), row -> true);
        } catch (RejectedExecutionException unloaded) {
            refusedOnDestroy = true;
        }
    }
}
