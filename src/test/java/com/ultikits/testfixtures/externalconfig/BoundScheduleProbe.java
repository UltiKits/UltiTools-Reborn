package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.annotations.Service;

@Service
public class BoundScheduleProbe {
    public int runs;

    @Scheduled(config = ProbeSettings.class, periodKey = "bindingSeconds", delay = 1)
    public void tick() {
        runs++;
    }
}
