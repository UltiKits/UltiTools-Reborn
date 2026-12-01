package org.example.fixtures;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import net.milkbowl.vault.economy.Economy;
import java.util.logging.Logger;

/** Its second constructor cannot be resolved without Vault. Admission must precede construction. */
@UltiToolsModule(scanBasePackages = "org.example.fixtures")
public final class RequiredPluginProbe extends UltiToolsPlugin {
    public RequiredPluginProbe() {
        Logger.getLogger(RequiredPluginProbe.class.getName()).info("Q02_REQUIRED_PLUGIN_PROBE_CONSTRUCTED");
    }

    public RequiredPluginProbe(Economy unused) {
        this();
    }

    @Override
    public boolean registerSelf() {
        return true;
    }
}
