package fixture.pending;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.scheduling.Scheduler;

/** An ordinary plugin that uses the framework without being a module. */
public class PendingExternalPlugin extends JavaPlugin {
    private Shop shop;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    public Shop shop() {
        return shop;
    }

    @Service
    public static class ShopService {
        public ShopService(JavaPlugin plugin, Scheduler scheduler) {
            ((PendingExternalPlugin) plugin).shop = new Shop(scheduler);
        }
    }
}
