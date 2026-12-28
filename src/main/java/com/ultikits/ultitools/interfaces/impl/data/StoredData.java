package com.ultikits.ultitools.interfaces.impl.data;

import java.nio.file.Path;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Where a store keeps the data of one owner.
 *
 * @param plugin   the name of the module or external plugin, or {@code UltiTools}
 * @param version  its version, if known
 * @param internal whether it is a module or the framework, not an external plugin
 * @param path     the absolute path, or {@code null} in a database server
 */
@ApiStatus.Internal
public record StoredData(String plugin, @Nullable String version, boolean internal, @Nullable Path path) { }
