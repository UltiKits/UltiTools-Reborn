package com.ultikits.testfixtures.teleport;

import com.ultikits.ultitools.services.TeleportResult;
import com.ultikits.ultitools.services.TeleportService;
import com.ultikits.ultitools.services.TeleportWarmup;
import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Travel code as a third party writes it, using only the published API. A module gets the service by
 * constructor injection; a connected external plugin passes {@code getBeanRegistry(this).getBean(...)}.
 */
public class TravelFixture {
    private final TeleportService teleports;
    private final List<TeleportResult> results = new ArrayList<>();
    private int cooldowns;

    public TravelFixture(TeleportService teleports) {
        this.teleports = teleports;
    }

    public void travelNow(Player player, Location target) {
        finish(teleports.tryTeleport(player, target));
    }

    public TeleportWarmup travelAfter(Player player, Location target, int seconds, double tolerance) {
        TeleportWarmup warmup = teleports.startWarmup(player, target, seconds, tolerance,
                left -> Title.title(Component.text("To the harbour"), Component.text(left + " s")));
        warmup.result().thenAccept(this::finish);
        return warmup;
    }

    private void finish(TeleportResult result) {
        results.add(result);
        if (result == TeleportResult.MOVED) {
            cooldowns++;
        }
    }

    public List<TeleportResult> results() {
        return results;
    }

    public int cooldowns() {
        return cooldowns;
    }
}
