package com.ultikits.testfixtures.holds;

import com.ultikits.ultitools.api.UltiToolsAPI;
import org.bukkit.plugin.java.JavaPlugin;

/** An external plugin that keeps its own Bukkit lifecycle. */
public class ArenaPlugin extends JavaPlugin {
    public Arena arena;
    public Runnable onDisable = () -> { };

    @Override
    public void onEnable() {
        UltiToolsAPI.connect(this);
        arena = UltiToolsAPI.getBeanRegistry(this).getBean(Arena.class);
    }

    @Override
    public void onDisable() { onDisable.run(); }
}
