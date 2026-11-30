package example.alsoinstall.modulea;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.PluginDependency;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@PluginDependency(depends = "AlsoInstallModuleB")
@UltiToolsModule(scanBasePackages = "example.alsoinstall.modulea")
public final class AlsoInstallModuleA extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        getLogger().info("also-install: module A registered");
        return true;
    }
}
