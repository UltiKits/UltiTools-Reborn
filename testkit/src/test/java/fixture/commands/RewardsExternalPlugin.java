package fixture.commands;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.scheduling.Scheduler;

/** An ordinary plugin that uses the framework without being a module. */
public class RewardsExternalPlugin extends JavaPlugin {
    private Rewards rewards;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    public Rewards rewards() {
        return rewards;
    }

    @Service
    public static class RewardsService {
        public RewardsService(JavaPlugin plugin, Scheduler scheduler) {
            ((RewardsExternalPlugin) plugin).rewards = new Rewards(scheduler);
        }
    }
}
