package com.ultikits.testfixtures.livereplacement.ledger;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.PreDestroy;
import com.ultikits.ultitools.annotations.Service;

/** A bean that saves when its container closes, after {@code onUnregister}. */
@Service
public class LedgerKeeper {
    private final LedgerModule module;

    public LedgerKeeper(UltiToolsPlugin module) {
        this.module = (LedgerModule) module;
    }

    @PreDestroy
    public void close() throws Exception {
        module.preDestroy();
    }
}
