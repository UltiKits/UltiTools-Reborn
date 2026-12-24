package example.testplayer;

import com.ultikits.ultitools.api.UltiToolsAPI;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/** An ordinary external plugin that records when Paper handled each click and quit. */
public final class PlayerFixturePlugin extends JavaPlugin implements Listener {
    static final List<String> EVENTS = new ArrayList<>();

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    @EventHandler
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getName().equals("Denied")) {
            event.disallow(AsyncPlayerPreLoginEvent.Result.KICK_OTHER, Component.text("Refused by the fixture"));
        }
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        event.setCancelled(true);
        record("click " + event.getWhoClicked().getName() + " slot " + event.getRawSlot());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        record("quit " + event.getPlayer().getName());
    }

    private static void record(String event) {
        EVENTS.add(event + " tick " + Bukkit.getCurrentTick());
    }
}
