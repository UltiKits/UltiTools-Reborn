package com.ultikits.ultitools.manager;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.File;
import java.util.logging.Logger;
import me.clip.placeholderapi.PlaceholderAPIPlugin;
import me.clip.placeholderapi.configuration.PlaceholderAPIConfig;
import me.clip.placeholderapi.expansion.manager.LocalExpansionManager;
import me.clip.placeholderapi.replacer.CharsReplacer;
import me.clip.placeholderapi.replacer.Replacer;
import org.bukkit.OfflinePlayer;
import org.mockito.MockedStatic;

/**
 * PlaceholderAPI's own registry and replacer behind a stand-in for its plugin class. That class reads
 * {@code Bukkit.getServer().getBukkitVersion()} when it is first used.
 */
final class PlaceholderApiStandIn implements AutoCloseable {
    final LocalExpansionManager registry;
    final MockedStatic<PlaceholderAPIPlugin> pluginClass;

    PlaceholderApiStandIn(File folder) {
        PlaceholderAPIPlugin plugin = mock(PlaceholderAPIPlugin.class);
        when(plugin.getPlaceholderAPIConfig()).thenReturn(mock(PlaceholderAPIConfig.class));
        when(plugin.getDataFolder()).thenReturn(folder);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        registry = new LocalExpansionManager(plugin);
        when(plugin.getLocalExpansionManager()).thenReturn(registry);
        pluginClass = mockStatic(PlaceholderAPIPlugin.class);
        pluginClass.when(PlaceholderAPIPlugin::getInstance).thenReturn(plugin);
        pluginClass.when(PlaceholderAPIPlugin::booleanTrue).thenReturn("on");
        pluginClass.when(PlaceholderAPIPlugin::booleanFalse).thenReturn("off");
    }

    /** The text as other plugins show it. */
    String show(OfflinePlayer viewer, String text) {
        return new CharsReplacer(Replacer.Closure.PERCENT).apply(text, viewer, registry::getExpansion);
    }

    @Override
    public void close() {
        pluginClass.close();
    }
}
