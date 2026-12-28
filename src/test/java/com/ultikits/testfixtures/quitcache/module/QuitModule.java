package com.ultikits.testfixtures.quitcache.module;

import com.ultikits.testfixtures.quitcache.QuitProbe;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.List;

@UltiToolsModule
public class QuitModule extends UltiToolsPlugin {
    public QuitModule(Path folder) {
        super("QuitModule", "1.0.0", List.of(), List.of(), 0, QuitModule.class.getName(), folder.toString());
    }

    @Override public boolean registerSelf() { return true; }

    @EventListener
    public static class Sessions extends QuitProbe {}
}
