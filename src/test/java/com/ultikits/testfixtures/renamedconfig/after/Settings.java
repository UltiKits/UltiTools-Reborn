package com.ultikits.testfixtures.renamedconfig.after;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("settings.yml")
public class Settings extends AbstractConfigEntity {
    @ConfigEntry(previousPaths = "active") public boolean enabled = true;

    public Settings() { super("settings.yml"); }
}
