package com.ultikits.testfixtures.renamedconfig.before;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("settings.yml")
public class Settings extends AbstractConfigEntity {
    @ConfigEntry public boolean active = true;

    public Settings() { super("settings.yml"); }
}
