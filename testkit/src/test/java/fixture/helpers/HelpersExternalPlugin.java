package fixture.helpers;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.scheduling.Scheduler;

/** An ordinary plugin that uses the framework without being a module. */
public class HelpersExternalPlugin extends JavaPlugin {
    private Cleaner cleaner;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    public Cleaner cleaner() {
        return cleaner;
    }

    @Service
    public static class CleanerService {
        public CleanerService(JavaPlugin plugin, Scheduler scheduler) {
            ((HelpersExternalPlugin) plugin).cleaner = new Cleaner(scheduler);
        }
    }
}
