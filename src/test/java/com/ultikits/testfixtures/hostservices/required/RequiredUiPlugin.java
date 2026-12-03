package com.ultikits.testfixtures.hostservices.required;

import com.ultikits.ultitools.annotations.Service;
import com.ultikits.ultitools.ui.UiService;
import org.bukkit.plugin.java.JavaPlugin;

public class RequiredUiPlugin extends JavaPlugin {
    public UiService ui;

    @Service
    public static class Probe {
        public Probe(RequiredUiPlugin plugin, UiService ui) {
            plugin.ui = ui;
        }
    }
}
