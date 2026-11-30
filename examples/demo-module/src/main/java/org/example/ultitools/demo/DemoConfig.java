package org.example.ultitools.demo;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("config/greetings.yml")
public final class DemoConfig extends AbstractConfigEntity {
    @ConfigEntry(path = "greeting", comment = "The first word in a greeting.")
    private String greeting = "Hello";

    public DemoConfig(String configFilePath) {
        super(configFilePath);
    }

    public String greeting() {
        return greeting;
    }
}
