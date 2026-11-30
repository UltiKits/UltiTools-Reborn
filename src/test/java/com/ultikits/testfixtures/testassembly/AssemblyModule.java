package com.ultikits.testfixtures.testassembly;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule
public class AssemblyModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        AssemblyComponents.EVENTS.add("registerSelf");
        return true;
    }
}
