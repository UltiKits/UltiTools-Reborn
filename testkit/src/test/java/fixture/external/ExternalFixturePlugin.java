package fixture.external;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.api.UltiToolsAPI;

public class ExternalFixturePlugin extends JavaPlugin {
    private static boolean omitConnect;
    private boolean disabledWhileFrameworkEnabled;

    public static void omitConnect(boolean omit) {
        omitConnect = omit;
    }

    @Override
    public void onEnable() {
        if (!omitConnect) {
            UltiToolsAPI.connect(this, ExternalEntry.class);
        }
    }

    @Override
    public void onDisable() {
        disabledWhileFrameworkEnabled = getServer().getPluginManager().isPluginEnabled("UltiTools");
        UltiToolsAPI.disconnect(this);
    }

    public boolean wasDisabledWhileFrameworkEnabled() {
        return disabledWhileFrameworkEnabled;
    }
}
