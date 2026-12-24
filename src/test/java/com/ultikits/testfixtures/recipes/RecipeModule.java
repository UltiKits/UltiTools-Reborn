package com.ultikits.testfixtures.recipes;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.recipes")
public class RecipeModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }

    @Override
    public void onUnregister() { /* The framework owns the recipe cleanup. */ }
}
