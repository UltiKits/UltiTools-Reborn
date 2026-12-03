package com.ultikits.testfixtures.hostassembly.external;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("checkpoint.yml")
public class CheckpointConfig extends AbstractConfigEntity {
    @ConfigEntry public boolean enabled = true;

    public CheckpointConfig() { super("checkpoint.yml"); }
}
