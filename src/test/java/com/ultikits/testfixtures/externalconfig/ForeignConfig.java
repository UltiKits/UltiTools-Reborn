package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("foreign.yml")
public class ForeignConfig extends AbstractConfigEntity {
    @ConfigEntry public boolean enabled = true;

    public ForeignConfig() { super("foreign.yml"); }
}
