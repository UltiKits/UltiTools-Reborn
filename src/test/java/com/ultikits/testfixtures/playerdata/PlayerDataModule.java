package com.ultikits.testfixtures.playerdata;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.UltiToolsModule;
import java.nio.file.Path;
import java.util.List;

@UltiToolsModule(scanBasePackages = "com.ultikits.testfixtures.playerdata")
public class PlayerDataModule extends UltiToolsPlugin {
    public PlayerDataModule(Path folder, String version) {
        super("PlayerDataModule", version, List.of(), List.of(), 0, PlayerDataModule.class.getName(), folder.toString());
    }

    @Override
    public boolean registerSelf() {
        return true;
    }
}
