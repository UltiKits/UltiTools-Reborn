package com.ultikits.ultitools.manager;

import java.io.File;
import java.util.Set;

/** Data scopes for tests in other packages. */
public final class DataScopes {
    private DataScopes() { }

    public static DataScope of(String plugin, File dataFolder, Class<?>... owned) {
        return new DataScope(plugin, dataFolder, Set.of(owned));
    }
}
