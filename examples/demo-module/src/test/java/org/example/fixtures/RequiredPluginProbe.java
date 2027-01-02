package org.example.fixtures;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import net.milkbowl.vault.economy.Economy;
import java.util.logging.Logger;

/** A late refusal leaves the construction marker even when Vault is absent. */
@UltiToolsModule(scanBasePackages = "org.example.fixtures")
public final class RequiredPluginProbe extends UltiToolsPlugin {
    public RequiredPluginProbe() {
        // Keep the marker independent of the framework setup in the superclass constructor.
        this(announce());
    }

    private RequiredPluginProbe(Logger logger) {
        super();
        logger.fine(Economy.class.getName());
    }

    private static Logger announce() {
        Logger logger = Logger.getLogger(RequiredPluginProbe.class.getName());
        logger.info("Q02_REQUIRED_PLUGIN_PROBE_CONSTRUCTED");
        return logger;
    }

    @Override
    public boolean registerSelf() {
        return true;
    }
}
