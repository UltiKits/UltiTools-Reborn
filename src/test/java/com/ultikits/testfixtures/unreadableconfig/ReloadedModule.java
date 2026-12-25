package com.ultikits.testfixtures.unreadableconfig;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import java.util.List;

/** Counts how often its reload reached the module's own hook. */
public class ReloadedModule extends UltiToolsPlugin {
    public int reloads;

    public ReloadedModule(String folder) {
        super("ReloadedModule", "1.0.0", List.of(), List.of(), 71000, ReloadedModule.class.getName(), folder);
    }

    @Override
    public boolean registerSelf() {
        return true;
    }

    @Override
    protected void onReload(ReloadReport report) {
        reloads++;
    }
}
