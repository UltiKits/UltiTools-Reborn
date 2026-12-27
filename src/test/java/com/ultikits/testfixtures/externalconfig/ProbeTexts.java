package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.text.ConfigText;
import java.util.ArrayList;
import java.util.List;

@ConfigEntity("texts.yml")
public class ProbeTexts extends AbstractConfigEntity {
    @ConfigEntry public ConfigText join = ConfigText.of("&aHi {player}");
    @ConfigEntry public List<ConfigText> lines = new ArrayList<>();
    @ConfigEntry public int seconds = 5;

    public ProbeTexts() { super("texts.yml"); }
}
