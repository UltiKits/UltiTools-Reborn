package org.example.ultitools.external;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.api.UltiToolsAPI;

public class ExternalExamplePlugin extends JavaPlugin {
    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
    }

    @Override
    public void onDisable() {
        UltiToolsAPI.disconnect(this);
    }
}
