package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import java.util.LinkedHashMap;
import java.util.Map;

@ConfigEntity("renames.yml")
public class ProbeRenames extends AbstractConfigEntity {
    @ConfigEntry(previousPaths = "costs") public Map<String, Integer> prices = new LinkedHashMap<>();
    @ConfigEntry(previousPaths = "max", comment = "Maximum") public int limit = 10;
    @ConfigEntry(path = "debug.enabled", previousPaths = "debug") public boolean enabled;
    @ConfigEntry(path = "debug.amount") public int amount = 4;

    public ProbeRenames() { super("renames.yml"); }
}
