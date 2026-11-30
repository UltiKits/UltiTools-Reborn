package fixture.splitexternal;

import com.ultikits.ultitools.api.UltiToolsAPI;
import fixture.splitexternal.features.Activity;
import org.bukkit.plugin.java.JavaPlugin;

public class SplitExternalPlugin extends JavaPlugin {
    private Activity activity;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    public void setActivity(Activity activity) {
        this.activity = activity;
    }

    public Activity activity() {
        return activity;
    }
}
