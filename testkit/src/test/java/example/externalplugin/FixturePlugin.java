package example.externalplugin;

import com.ultikits.ultitools.api.UltiToolsAPI;
import org.bukkit.plugin.java.JavaPlugin;

/** An ordinary Paper-loaded plugin using only published APIs. */
public final class FixturePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
        FixtureRow row = new FixtureRow();
        row.setId(FixtureRow.EXAMPLE_ID);
        UltiToolsAPI.getDataOperator(this, FixtureRow.class).insert(row);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }
}
