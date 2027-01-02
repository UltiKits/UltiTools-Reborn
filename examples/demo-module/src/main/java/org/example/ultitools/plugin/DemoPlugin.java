package org.example.ultitools.plugin;

import com.ultikits.ultitools.api.ModulePlugin;

/**
 * Starts the module when this JAR is in {@code plugins/}. It is outside the package the module scans, so that an
 * UltiTools version without {@code ModulePlugin} does not log it as a skipped class.
 */
public final class DemoPlugin extends ModulePlugin {
}
