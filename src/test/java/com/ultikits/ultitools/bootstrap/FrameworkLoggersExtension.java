package com.ultikits.ultitools.bootstrap;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Undoes the logger redirect of a test that calls {@code bootstrap()} and, unlike Paper, not {@code createPlugin()}. */
public final class FrameworkLoggersExtension implements AfterEachCallback {
    @Override
    public void afterEach(ExtensionContext context) {
        BootstrapLogger.restoreFrameworkLoggers();
    }
}
