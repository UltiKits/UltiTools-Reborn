package com.ultikits.testfixtures.placeholdertext;

import com.ultikits.ultitools.text.PlaceholderApiText;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.java.JavaPlugin;

/** Written the way an external plugin developer would: an ordinary plugin without a PlaceholderAPI dependency. */
public class PlaceholderTextPlugin extends JavaPlugin {
    public String rank(OfflinePlayer viewer) {
        return PlaceholderApiText.resolve(viewer, "Rank: %probe_rank%");
    }
}
