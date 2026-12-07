package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;

@Service
public class InvalidBoundScheduleProbe {
    @Scheduled(config = ProbeSettings.class, periodKey = "unknown")
    public void tick() {
        // An invalid declaration must never reach the scheduler.
    }
}
