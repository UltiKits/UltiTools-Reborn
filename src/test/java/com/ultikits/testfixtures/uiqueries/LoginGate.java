package com.ultikits.testfixtures.uiqueries;

import com.ultikits.ultitools.ui.UiService;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryOpenEvent;

/** A login listener written only against the public API: before login, no screen may open but its own. */
public final class LoginGate implements Listener {
    private final UiService ui;

    public LoginGate(UiService ui) { this.ui = ui; }

    @EventHandler
    public void onOpen(InventoryOpenEvent event) {
        if (!ui.owns(event.getInventory())) { event.setCancelled(true); }
    }
}
