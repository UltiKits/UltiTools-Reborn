package com.ultikits.testfixtures.placeholders.misplaced;

import com.ultikits.ultitools.annotations.Placeholder;
import org.bukkit.plugin.java.JavaPlugin;

/** Declares a placeholder on the main class, where only a bean may have one. */
public class MainPlaceholderPlugin extends JavaPlugin {
    @Placeholder("coins")
    public long coins() {
        return 1;
    }
}
