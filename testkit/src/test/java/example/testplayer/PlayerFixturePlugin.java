package example.testplayer;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.services.PlayerToggle;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.text.Text;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

/** An ordinary external plugin that records when Paper handled each click, the work the click deferred, and each quit. */
public final class PlayerFixturePlugin extends JavaPlugin implements Listener {
    static final List<String> EVENTS = new ArrayList<>();
    private PlayerToggle greeting;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> getLogger().info("player fixture: commands are built"));
        getServer().getPluginManager().registerEvents(this, this);
        greeting = UltiToolsAPI.getBeanRegistry(this).getBean(PlayerToggles.class)
                .define("greeting", Text.plain("Greeting"), () -> true).register();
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
    public void onJoin(PlayerJoinEvent event) {
        record("join " + event.getPlayer().getName() + " greeting " + greeting.reason(event.getPlayer()));
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        event.setCancelled(true);
        HumanEntity player = event.getWhoClicked();
        record("click " + player.getName() + " slot " + event.getRawSlot());
        // The usual way to defer work until after an inventory event.
        getServer().getScheduler().runTask(this,
                () -> record("deferred " + player.getName() + " online " + ((Player) player).isOnline()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        String name = event.getPlayer().getName();
        record("quit " + name);
        if (name.equals("SlowQuit")) {
            // Saves slowly, so a test that continues too early does not find the file.
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(700));
            try {
                Files.writeString(Files.createDirectories(getDataPath()).resolve("saved-on-quit"), name);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    private static void record(String event) {
        EVENTS.add(event + " tick " + Bukkit.getCurrentTick());
    }
}
