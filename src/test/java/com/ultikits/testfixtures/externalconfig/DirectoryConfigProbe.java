package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.util.List;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.externalconfig")
public class DirectoryConfigProbe extends UltiToolsPlugin {
    public static String overridePath = "config/lang";

    @Override public boolean registerSelf() { return true; }

    @Override public List<AbstractConfigEntity> getAllConfigs() {
        return List.of(new ProbeLanguage(overridePath));
    }
}
