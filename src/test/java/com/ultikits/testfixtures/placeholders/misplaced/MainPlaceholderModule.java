package com.ultikits.testfixtures.placeholders.misplaced;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Placeholder;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.List;

/** Declares a placeholder on the main class, where only a bean may have one. */
@UltiToolsModule
public class MainPlaceholderModule extends UltiToolsPlugin {
    public MainPlaceholderModule(Path folder) {
        super("MainPlaceholder", "1.0.0", List.of(), List.of(), 0, MainPlaceholderModule.class.getName(),
                folder.toString());
    }

    @Override
    public boolean registerSelf() {
        return true;
    }

    @Placeholder("coins")
    public long coins() {
        return 1;
    }
}
