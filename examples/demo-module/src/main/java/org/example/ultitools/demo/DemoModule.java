package org.example.ultitools.demo;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(scanBasePackages = "org.example.ultitools.demo")
public final class DemoModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }
}
