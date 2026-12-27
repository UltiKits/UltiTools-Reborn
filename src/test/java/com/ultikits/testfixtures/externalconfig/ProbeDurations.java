package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import com.ultikits.ultitools.config.BareNumber;
import java.time.Duration;

@ConfigEntity("durations.yml")
public class ProbeDurations extends AbstractConfigEntity {
    @ConfigEntry(bareNumber = BareNumber.SECONDS) public Duration cooldown = Duration.ofMinutes(5);
    @ConfigEntry public Duration every = Duration.ofSeconds(5);

    public ProbeDurations() { super("durations.yml"); }
}
