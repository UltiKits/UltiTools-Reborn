package fixture.purchase;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.scheduling.Scheduler;

/** An ordinary plugin that uses the framework without being a module. */
public class KioskPlugin extends JavaPlugin {
    private Kiosk kiosk;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    public Kiosk kiosk() {
        return kiosk;
    }

    @Service
    public static class KioskService {
        public KioskService(JavaPlugin plugin, Scheduler scheduler) {
            ((KioskPlugin) plugin).kiosk = new Kiosk(scheduler);
        }
    }
}
