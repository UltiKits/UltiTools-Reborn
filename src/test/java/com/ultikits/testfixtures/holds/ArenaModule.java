package com.ultikits.testfixtures.holds;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.List;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.holds")
public class ArenaModule extends UltiToolsPlugin {
    public boolean starts = true;
    public Runnable onStart = () -> { };
    public Runnable onUnregister = () -> { };

    public ArenaModule(Path folder, String version) {
        super("Arena", version, List.of(), List.of(), 0, ArenaModule.class.getName(), folder.toString());
    }

    public Arena arena() { return getContext().getBean(Arena.class); }

    @Override
    public boolean registerSelf() {
        onStart.run();
        return starts;
    }

    @Override
    protected void onUnregister() { onUnregister.run(); }
}
