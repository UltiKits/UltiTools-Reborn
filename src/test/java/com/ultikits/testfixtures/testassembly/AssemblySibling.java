package com.ultikits.testfixtures.testassembly;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(cmdExecutor = false)
public class AssemblySibling extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }
}
