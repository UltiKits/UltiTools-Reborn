package example.alsoinstall.plugin;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.text.Text;
import org.bukkit.plugin.java.JavaPlugin;

public final class DependentFixturePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        if (!getServer().getPluginManager().isPluginEnabled("AlsoInstallPlainFixture")) {
            throw new IllegalStateException("The plain plugin must be enabled first");
        }
        UltiToolsAPI.connect(this);
        // Gives the framework a reason to register /settings, which the plain plugin already has.
        UltiToolsAPI.getBeanRegistry(this).getBean(PlayerToggles.class)
                .define("tips", Text.plain("Tips"), () -> true).register();
        getLogger().info("also-install: dependency plugin enabled and connected");
    }
}
