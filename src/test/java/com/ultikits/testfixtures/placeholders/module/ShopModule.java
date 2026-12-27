package com.ultikits.testfixtures.placeholders.module;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.List;

@UltiToolsModule
public class ShopModule extends UltiToolsPlugin {
    public ShopModule(Path folder) {
        super("Shop_Module", "1.0.0", List.of(), List.of(), 0, ShopModule.class.getName(), folder.toString());
    }

    @Override
    public boolean registerSelf() {
        return true;
    }
}
