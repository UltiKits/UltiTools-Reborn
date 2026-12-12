package com.ultikits.testfixtures.firstassembly.connector;

import java.util.List;

import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

public class Connector extends UltiToolsPlugin {
    public static class PaperPlugin extends JavaPlugin { }

    public Connector() {
        super("Connector", "1.0", List.of(), List.of(), 700, Connector.class.getName(),
                UltiTools.getInstance().getDataFolder().getAbsolutePath());
    }

    @Override
    public boolean registerSelf() {
        return true;
    }
}
