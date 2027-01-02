package example.inplugins.module;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;

@ConfigEntity("config/settings.yml")
public final class InPluginsFixtureConfig extends AbstractConfigEntity {
    @ConfigEntry(path = "label")
    private String label = "default-label";

    public InPluginsFixtureConfig(String configFilePath) {
        super(configFilePath);
    }

    public String label() {
        return label;
    }
}
