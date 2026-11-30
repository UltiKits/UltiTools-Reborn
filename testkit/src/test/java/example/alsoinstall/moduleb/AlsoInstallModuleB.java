package example.alsoinstall.moduleb;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;

@UltiToolsModule(scanBasePackages = "example.alsoinstall.moduleb")
public final class AlsoInstallModuleB extends UltiToolsPlugin {
    @Override
    public boolean registerSelf() {
        getLogger().info("also-install: module B registered");
        return true;
    }
}
