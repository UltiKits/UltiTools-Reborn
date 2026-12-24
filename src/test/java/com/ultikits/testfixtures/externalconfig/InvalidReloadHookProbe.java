package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.annotations.OnReload;
import com.ultikits.ultitools.annotations.Service;

@Service
public class InvalidReloadHookProbe {
    @OnReload
    public void restart(String unsupported) {
        throw new AssertionError(unsupported);
    }
}
