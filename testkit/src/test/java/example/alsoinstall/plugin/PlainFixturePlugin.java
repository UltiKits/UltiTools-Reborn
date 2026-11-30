package example.alsoinstall.plugin;

import org.bukkit.plugin.java.JavaPlugin;

public final class PlainFixturePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        getLogger().info("also-install: plain plugin enabled");
    }
}
