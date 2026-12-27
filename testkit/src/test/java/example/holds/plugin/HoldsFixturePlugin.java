package example.holds.plugin;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.services.PlayerHolds;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/** An ordinary external plugin with a game whose teardown clears what its players carry. */
public final class HoldsFixturePlugin extends JavaPlugin {
    private PlayerHolds holds;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
        holds = UltiToolsAPI.getBeanRegistry(this).getBean(PlayerHolds.class);
    }

    @Override
    public void onDisable() {
        Bukkit.getOnlinePlayers().stream().filter(holds::isHeld).forEach(player -> {
            player.getInventory().clear();
            getLogger().info("holds fixture: cleared " + player.getName());
        });
    }
}
