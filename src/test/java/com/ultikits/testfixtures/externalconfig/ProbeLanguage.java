package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("config/lang")
public class ProbeLanguage extends AbstractConfigEntity {
    @ConfigEntry public String greeting = "default";

    public ProbeLanguage(String path) { super(path); }
}
