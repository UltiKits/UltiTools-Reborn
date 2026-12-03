package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("defaults.yml")
public class ProbeDefaults extends AbstractConfigEntity {
    @ConfigEntry public String name = "field default";

    public ProbeDefaults() { super("defaults.yml"); }
}
