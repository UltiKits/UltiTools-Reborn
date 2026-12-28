package com.ultikits.testfixtures.holds;

import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.services.PlayerHolds;
import com.ultikits.ultitools.ui.UiService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** Written the way a module author or external plugin developer would: public API only. */
@Service
public class Arena {
    public final PlayerHolds holds;
    public final UiService ui;
    public Runnable onDestroy = () -> { };

    public Arena(PlayerHolds holds, UiService ui) {
        this.holds = holds;
        this.ui = ui;
    }

    /** The usual clean-up of a game: everything the players carry belongs to it. */
    public void clearEverybody() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (holds.isHeld(player)) { player.getInventory().clear(); }
        }
    }

    @PreDestroy
    public void destroy() { onDestroy.run(); }
}
