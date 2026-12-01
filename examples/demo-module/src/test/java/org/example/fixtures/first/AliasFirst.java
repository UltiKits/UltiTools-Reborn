package org.example.fixtures.first;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(scanBasePackages = "org.example.fixtures.first")
public final class AliasFirst extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }
}
