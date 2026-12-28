package com.ultikits.testfixtures.quitcache.external;

import com.ultikits.testfixtures.quitcache.QuitProbe;
import com.ultikits.ultitools.annotations.EventListener;
import org.bukkit.plugin.java.JavaPlugin;

public class QuitPlugin extends JavaPlugin {
    @EventListener
    public static class Sessions extends QuitProbe {}
}
