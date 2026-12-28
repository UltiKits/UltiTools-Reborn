package com.ultikits.testfixtures.quitcache.module;

import com.ultikits.testfixtures.quitcache.QuitProbe;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import com.ultikits.ultitools.UltiTools;
import java.nio.file.Path;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

@UltiToolsModule
public class QuitModule extends UltiToolsPlugin {
    public QuitModule(Path folder) {
        super("QuitModule", "1.0.0", List.of(), List.of(), 0, QuitModule.class.getName(), folder.toString());
    }

    @Override public boolean registerSelf() {
        var listener = getContext().getBean(MixedListener.class);
        Bukkit.getPluginManager().registerEvent(PlayerJoinEvent.class, listener, EventPriority.NORMAL,
                (target, event) -> listener.joins++, UltiTools.getInstance());
        return true;
    }

    @EventListener
    public static class MixedListener implements Listener {
        public int joins;
        public int quits;

        @EventHandler public void quit(PlayerQuitEvent event) { quits++; }
    }

    @EventListener
    public static class Sessions extends QuitProbe {}
}
