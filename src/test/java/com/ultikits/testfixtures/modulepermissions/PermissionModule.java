package com.ultikits.testfixtures.modulepermissions;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import org.bukkit.Bukkit;

/** A module that relies on the nodes in its {@code plugin.yml}. Version 9 declines to start. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.modulepermissions")
public class PermissionModule extends UltiToolsPlugin {
    /** Set by {@link #registerSelf()}, which must already see the declared node. */
    private boolean nodeSeenAtStart;

    @Override
    public boolean registerSelf() {
        nodeSeenAtStart = Bukkit.getPluginManager().getPermission("fixture.use") != null;
        return !getVersion().startsWith("9.");
    }

    @Override
    public String toString() {
        return "nodeSeenAtStart=" + nodeSeenAtStart;
    }
}
