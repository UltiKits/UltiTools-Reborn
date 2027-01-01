package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.Range;
import java.net.URI;

@ConfigEntity("settings.yml")
public class ProbeSettings extends AbstractConfigEntity {
    @ConfigEntry @Range(min = 1, max = 10) public int seconds = 5;
    @ConfigEntry public int bindingSeconds = 5;
    @ConfigEntry(previousPaths = "active") public boolean enabled = true;
    @ConfigEntry(comment = "{config.endpoint}") public URI endpoint = URI.create("urn:default");

    public ProbeSettings() { super("settings.yml"); }
}
