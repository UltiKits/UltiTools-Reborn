package demo.harbor.external;

import com.ultikits.ultitools.api.UltiToolsAPI;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class PanelPlugin extends JavaPlugin implements Listener {
    private static final UUID OTHER = UUID.fromString("e5114821-37dd-4712-9043-7e06f7ffa514");
    private static final String URL = "http://127.0.0.1:18715/other.zip";
    private String earlyForm;

    @Override public void onEnable() {
        UltiToolsAPI.connect(this);
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override public void onDisable() { UltiToolsAPI.disconnect(this); }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) || args.length != 2) return false;
        if (args[0].equals("early")) {
            earlyForm = args[1];
            sender.sendMessage("EARLY " + earlyForm);
            return true;
        }
        var player = getServer().getPlayerExact(args[1]);
        if (player == null) return false;
        switch (args[0]) {
            case "replace" -> player.setResourcePack(OTHER, URL, (byte[]) null, (Component) null, false);
            case "clear" -> player.removeResourcePacks();
            default -> { return false; }
        }
        getLogger().info("STACK " + args[0] + " " + player.getName());
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void join(PlayerJoinEvent event) {
        var name = event.getPlayer().getName();
        getLogger().info("JOIN " + name + " " + event.getPlayer().getUniqueId());
        if (name.equals(earlyForm)) {
            earlyForm = null;
            getServer().dispatchCommand(getServer().getConsoleSender(), "harborx form-en " + name);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void loaded(PlayerClientLoadedWorldEvent event) {
        getLogger().info("WORLD " + event.getPlayer().getName() + " timeout=" + event.isTimeout());
    }

    @EventHandler public void status(PlayerResourcePackStatusEvent event) {
        getLogger().info("PACK " + event.getPlayer().getName() + " " + event.getID() + " " + event.getStatus());
    }
}
