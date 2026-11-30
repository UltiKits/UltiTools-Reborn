package example.alsoinstall.plugin;

import com.ultikits.ultitools.api.UltiToolsAPI;
import org.bukkit.plugin.java.JavaPlugin;

public final class DependentFixturePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        if (!getServer().getPluginManager().isPluginEnabled("AlsoInstallPlainFixture")) {
            throw new IllegalStateException("The plain plugin must be enabled first");
        }
        UltiToolsAPI.connect(this);
        getLogger().info("also-install: dependency plugin enabled and connected");
    }
}
