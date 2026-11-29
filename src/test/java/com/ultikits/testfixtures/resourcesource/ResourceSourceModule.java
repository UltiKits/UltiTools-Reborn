package com.ultikits.testfixtures.resourcesource;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(config = false, cmdExecutor = false, eventListener = false)
public final class ResourceSourceModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }
}
