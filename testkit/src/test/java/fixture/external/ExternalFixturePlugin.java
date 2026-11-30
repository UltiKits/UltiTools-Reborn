package fixture.external;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.api.UltiToolsAPI;

public class ExternalFixturePlugin extends JavaPlugin {
    private static boolean omitConnect;
    private static boolean failDisable;
    private boolean disabledWhileFrameworkEnabled;
    public AssemblyProbe probe;

    public static void omitConnect(boolean omit) {
        omitConnect = omit;
    }

    public static void failDisable(boolean fail) {
        failDisable = fail;
    }

    @Override
    public void onEnable() {
        if (!omitConnect) {
            UltiToolsAPI.connect(this);
        }
    }

    @Override
    public void onDisable() {
        disabledWhileFrameworkEnabled = getServer().getPluginManager().isPluginEnabled("UltiTools");
        if (failDisable) {
            throw new IllegalStateException("fixture onDisable failed");
        }
        UltiToolsAPI.disconnect(this);
    }

    public boolean wasDisabledWhileFrameworkEnabled() {
        return disabledWhileFrameworkEnabled;
    }
}
