package com.ultikits.testfixtures.externalconfig;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntity;
import com.ultikits.ultitools.annotations.ConfigEntry;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/** A record as a configuration value in an external plugin (#1852). */
@ConfigEntity("records.yml")
public class ProbeRecords extends AbstractConfigEntity {
    @ConfigEntry public Map<String, Warp> warps = Map.of("spawn", new Warp(0, null));

    public ProbeRecords() { super("records.yml"); }

    public record Warp(@ConfigEntry(previousPaths = "price") int cost, @Nullable String permission) { }
}
