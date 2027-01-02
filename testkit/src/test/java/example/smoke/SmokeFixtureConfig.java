package example.smoke;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("config/smoke.yml")
public final class SmokeFixtureConfig extends AbstractConfigEntity {
    @ConfigEntry(path = "greeting", comment = "The first word in a greeting.")
    private String greeting = "Hello";

    public SmokeFixtureConfig(String configFilePath) {
        super(configFilePath);
    }

    String greeting() {
        return greeting;
    }
}
