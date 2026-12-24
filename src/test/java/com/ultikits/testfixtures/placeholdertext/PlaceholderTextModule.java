package com.ultikits.testfixtures.placeholdertext;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.text.PlaceholderApiText;
import org.bukkit.OfflinePlayer;

/** Written the way a module author would: public API only, and no PlaceholderAPI type or dependency. */
public class PlaceholderTextModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        return true;
    }

    public String rank(OfflinePlayer viewer) {
        return PlaceholderApiText.resolve(viewer, "Rank: %probe_rank%");
    }
}
