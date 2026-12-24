package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.annotations.OnConfigChange;
import com.ultikits.ultitools.annotations.OnReload;
import com.ultikits.ultitools.annotations.Service;
import java.util.ArrayList;
import java.util.List;

/** An external plugin's service with both reload hooks, written with the public API only. */
@Service
public class ReloadHookProbe {
    public final List<String> calls = new ArrayList<>();
    @Autowired private ProbeSettings settings;

    @OnConfigChange(ProbeSettings.class)
    void rebuild() {
        calls.add("config " + settings.seconds);
    }

    @OnReload
    void restart(ReloadReport report) {
        calls.add("reload " + settings.seconds);
        if (settings.seconds == 9) {
            report.partial("the probe did not restart");
        }
    }
}
