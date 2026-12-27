package com.ultikits.testfixtures.durationconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.BareNumber;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/** Lengths of time as a module or an external plugin declares them; {@code cooldown} used to be an {@code int} of seconds. */
@ConfigEntity("home.yml")
public class HomeSettings extends AbstractConfigEntity {
    @ConfigEntry(comment = "Cooldown of /home, such as 30s or 5m", bareNumber = BareNumber.SECONDS)
    public Duration cooldown = Duration.ofMinutes(5);
    @ConfigEntry(path = "backup-every", comment = "How often to back up, such as 30m or 1h30m")
    public Duration backupEvery = Duration.ofMinutes(90);
    @ConfigEntry
    public Map<String, Duration> tiers = new LinkedHashMap<>(Map.of("vip", Duration.ofSeconds(30)));

    public HomeSettings() {
        super("home.yml");
    }
}
