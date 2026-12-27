package com.ultikits.testfixtures.toggles;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.List;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.toggles")
public class TreeModule extends UltiToolsPlugin {
    private final boolean starts;

    public TreeModule(Path folder, String version, boolean starts) {
        super("Trees", version, List.of(), List.of(), 0, TreeModule.class.getName(), folder.toString());
        this.starts = starts;
    }

    @Override
    public boolean registerSelf() {
        return starts;
    }

    @Override
    protected void onUnregister() {
        getContext().getBean(TreeFeatures.class).cleanUp("onUnregister");
    }
}
