package com.ultikits.testfixtures.renamedconfig.after;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.util.List;

/** The update, which renames the setting and may refuse to start. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.renamedconfig.after")
public class RenamedModule extends UltiToolsPlugin {
    private final boolean starts;
    public Boolean seen;

    public RenamedModule(String folder, boolean starts) {
        super("Renamed", "2.0.0", List.of(), List.of(), 0, RenamedModule.class.getName(), folder);
        this.starts = starts;
    }

    @Override
    public boolean registerSelf() {
        seen = getConfig(Settings.class).enabled;
        return starts;
    }
}
