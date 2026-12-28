package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("endpoints")
public class ProbeEndpoints extends AbstractConfigEntity {
    @ConfigEntry(comment = "{config.endpoint}") public String endpoint = "default";

    public ProbeEndpoints(String path) { super(path); }
}
