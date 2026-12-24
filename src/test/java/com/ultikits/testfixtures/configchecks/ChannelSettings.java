package com.ultikits.testfixtures.configchecks;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.annotations.config.OnViolation;
import com.ultikits.ultitools.annotations.config.Pattern;
import com.ultikits.ultitools.annotations.config.Range;
import com.ultikits.ultitools.annotations.config.Size;
import com.ultikits.ultitools.config.ConfigProblems;
import java.util.List;

/** Written the way a third party writes it: public API only. */
@ConfigEntity("channels.yml")
public class ChannelSettings extends AbstractConfigEntity {
    @ConfigEntry @Range(min = 0, max = 1, onViolation = OnViolation.USE_DEFAULT) public double volume = 0.5;
    @ConfigEntry @Range(min = 0, max = 1) public double interest = 0.1;
    @ConfigEntry @Pattern(regex = "[a-z]+", onViolation = OnViolation.USE_DEFAULT) public String prefix = "chat";
    @ConfigEntry(path = "api-token") @Pattern(regex = "[a-z]+", onViolation = OnViolation.USE_DEFAULT)
    public String apiToken = "unset";
    @ConfigEntry @Size(min = 1, max = 3, onViolation = OnViolation.USE_DEFAULT)
    public List<String> channels = List.of("global", "staff");
    @ConfigEntry(path = "default-channel") public String defaultChannel = "global";
    @ConfigEntry(path = "quiet-channel") public String quietChannel = "";

    public ChannelSettings() {
        super("channels.yml");
    }

    @Override
    protected void check(ConfigProblems problems) {
        if (!channels.contains(defaultChannel)) {
            problems.refuse("default-channel '" + defaultChannel + "' is not one of channels");
        }
        if (!quietChannel.isEmpty() && !channels.contains(quietChannel)) {
            problems.warn("quiet-channel '" + quietChannel + "' is not one of channels; no channel is quiet");
        }
    }
}
