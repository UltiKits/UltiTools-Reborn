package com.ultikits.testfixtures.modulepermissions;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import org.bukkit.Bukkit;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;

/** Version 3 also registers one of its declared nodes in code. Version 9 declines to start. */
@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.modulepermissions")
public class PermissionModule extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        if (getVersion().startsWith("3.")) {
            Bukkit.getPluginManager().addPermission(new Permission("fixture.use", PermissionDefault.FALSE));
        }
        return !getVersion().startsWith("9.");
    }
}
