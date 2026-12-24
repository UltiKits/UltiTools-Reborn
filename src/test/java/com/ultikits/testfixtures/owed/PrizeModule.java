package com.ultikits.testfixtures.owed;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.owed")
public class PrizeModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }

    @Override
    public void onUnregister() { /* The framework keeps the owed items. */ }
}
