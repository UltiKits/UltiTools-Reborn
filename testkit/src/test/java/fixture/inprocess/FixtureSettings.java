package fixture.inprocess;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("config/test-options.yml")
public class FixtureSettings extends AbstractConfigEntity {
    @ConfigEntry(path = "features.greeting")
    private boolean greetingEnabled;

    @ConfigEntry
    private String greeting = "Java default";

    @ConfigEntry(path = "features.attempts")
    private int attempts = 2;

    public FixtureSettings(String path) {
        super(path);
    }

    public boolean isGreetingEnabled() {
        return greetingEnabled;
    }

    public String getGreeting() {
        return greeting;
    }

    public int getAttempts() {
        return attempts;
    }
}
