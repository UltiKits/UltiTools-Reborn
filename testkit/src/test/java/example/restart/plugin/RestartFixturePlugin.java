package example.restart.plugin;

import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.interfaces.DataOperator;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/** An ordinary external plugin that stores one kind of note and deliberately forgets the other. */
public final class RestartFixturePlugin extends JavaPlugin {
    final List<String> unsaved = new ArrayList<>();
    boolean failOnDisable;

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
        if (failOnDisable) {
            throw new IllegalStateException("Fixture onDisable failed");
        }
    }

    DataOperator<StoredNote> stored() {
        return UltiToolsAPI.getDataOperator(this, StoredNote.class);
    }
}
