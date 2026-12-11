package org.example.upmfixture;

import com.ultikits.ultitools.bootstrap.ModuleBootstrap;
import com.ultikits.ultitools.bootstrap.ModuleBootstrapContext;

public final class FailingBootstrap implements ModuleBootstrap {
    @Override
    public void bootstrap(ModuleBootstrapContext context) {
        throw new IllegalStateException("Intentional Demo bootstrap failure");
    }
}
