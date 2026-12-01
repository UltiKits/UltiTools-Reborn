package org.example.fixtures.second;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(scanBasePackages = "org.example.fixtures.second")
public final class AliasSecond extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }
}
