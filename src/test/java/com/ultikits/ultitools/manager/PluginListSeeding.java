package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

/**
 * Test-only access to the module list's lifecycle mutations without full registration.
 */
public final class PluginListSeeding {

    private PluginListSeeding() {
    }

    /**
     * Appends {@code plugin} to {@code manager}'s internal loaded-module list.
     *
     * @param manager the plugin manager to seed
     * @param plugin  the module to list as loaded
     */
    public static void add(PluginManager manager, UltiToolsPlugin plugin) {
        manager.listModule(plugin);
    }

    public static void remove(PluginManager manager, UltiToolsPlugin plugin) {
        manager.delistModule(plugin);
    }

    /**
     * Empties {@code manager}'s internal loaded-module list, which {@code getPluginList().clear()}
     * can no longer do since #507.
     *
     * @param manager the plugin manager to clear
     */
    public static void clear(PluginManager manager) {
        manager.getPluginList().forEach(manager::delistModule);
    }
}
