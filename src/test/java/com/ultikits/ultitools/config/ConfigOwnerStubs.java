package com.ultikits.ultitools.config;

import java.nio.file.Path;
import java.util.Optional;

public final class ConfigOwnerStubs {
    private ConfigOwnerStubs() {
        throw new AssertionError("Test utility");
    }

    public static ConfigOwner plugin(Object token, String name, Path folder) {
        return ConfigOwner.forPlugin(token, name, folder.toFile(), Optional::empty);
    }
}
