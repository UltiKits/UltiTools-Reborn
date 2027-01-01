package com.ultikits.testfixtures.renamedconfig.before;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.util.List;

/** The released version, which still reads the setting under its first name. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.renamedconfig.before")
public class RenamedModule extends UltiToolsPlugin {
    public Boolean seen;

    public RenamedModule(String folder) {
        super("Renamed", "1.0.0", List.of(), List.of(), 0, RenamedModule.class.getName(), folder);
    }

    @Override
    public boolean registerSelf() {
        seen = getConfig(Settings.class).active;
        return true;
    }
}
