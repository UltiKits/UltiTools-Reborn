package com.ultikits.ultitools.testkit;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.testkit.internal.ExternalPlugins;

/** Assertions for tests running with {@link UltiToolsTest}. */
@ApiStatus.Experimental
public final class UltiToolsTestAssertions {
    private UltiToolsTestAssertions() { }

    /**
     * Asserts that the external plugin is enabled and UltiTools reports it connected.
     *
     * @param plugin the plugin instance to check
     * @throws AssertionError if the plugin is null, not the current server instance, disabled, or not connected
     */
    public static void assertExternalPluginConnected(JavaPlugin plugin) {
        ExternalPlugins.assertConnected(plugin);
    }
}
