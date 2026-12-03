package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.Component;
import com.ultikits.ultitools.annotations.ConditionalOnConfig;
import org.bukkit.plugin.java.JavaPlugin;

public class ExternalConfigProbe extends JavaPlugin {
    @Component
    public static class ConfigConsumer {
        @Autowired public ProbeSettings settings;
    }

    @Component
    @ConditionalOnConfig(value = "settings.yml", path = "enabled")
    public static class ConditionalBean {
    }

}
