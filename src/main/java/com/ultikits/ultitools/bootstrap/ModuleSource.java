package com.ultikits.ultitools.bootstrap;

import java.nio.file.Path;
import java.util.Objects;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.utils.PluginYmlReader.PluginYmlInfo;

/** A module descriptor paired with its own JAR or compiled classes directory. */
@ApiStatus.Internal
public record ModuleSource(PluginYmlInfo descriptor, Path codeRoot) {
    public ModuleSource {
        Objects.requireNonNull(descriptor, "descriptor");
        codeRoot = Objects.requireNonNull(codeRoot, () -> "Module '" + descriptor.getName() + "' must have a code root")
                .toAbsolutePath().normalize();
    }
}
