package com.ultikits.ultitools.testkit;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.api.UltiToolsAPI;

/** Assertions for tests running with {@link UltiToolsTest}. */
@ApiStatus.Experimental
public final class UltiToolsTestAssertions {
    private UltiToolsTestAssertions() { }

    /**
     * Asserts that the external plugin is enabled and UltiTools reports it connected.
     *
     * @param plugin the plugin instance to check
     * @throws AssertionError if the plugin is null, disabled, or not connected
     */
    public static void assertExternalPluginConnected(JavaPlugin plugin) {
        if (plugin == null || !plugin.isEnabled() || !UltiToolsAPI.isConnected(plugin)) {
            String name = plugin == null ? "<missing plugin>" : plugin.getName();
            throw new AssertionError("MockBukkit does not have '" + name
                    + "' enabled or UltiTools does not report it connected.");
        }
    }
}
