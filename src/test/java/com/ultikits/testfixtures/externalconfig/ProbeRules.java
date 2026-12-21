package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import java.util.LinkedHashMap;
import java.util.Map;

@ConfigEntity("rules.yml")
public class ProbeRules extends AbstractConfigEntity {
    @ConfigEntry public Map<String, String> rules = new LinkedHashMap<>();

    public ProbeRules() { super("rules.yml"); }
}
