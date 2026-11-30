package fixture.timing;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.api.UltiToolsAPI;

public class ExternalSchedulePlugin extends JavaPlugin {
    private int runs;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }

    void recordRun() {
        runs++;
    }

    public int runs() {
        return runs;
    }
}
