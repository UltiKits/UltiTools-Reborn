package com.ultikits.ultitools.api;

import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.UltiTools;

/**
 * Lets a module's JAR also be installed as an ordinary plugin, in {@code plugins/}.
 * <p>
 * Add an empty subclass to the module and name it as {@code main} in a {@code paper-plugin.yml} next to the module's
 * own {@code plugin.yml}:
 * <pre>{@code
 * public final class ShopPlugin extends ModulePlugin {
 * }
 * }</pre>
 * <pre>{@code
 * name: Shop
 * version: '1.0.0'
 * main: org.example.shop.plugin.ShopPlugin
 * api-version: '1.21.8'
 * dependencies:
 *   server:
 *     UltiTools:
 *       load: BEFORE
 *       required: true
 *       join-classpath: true
 * }</pre>
 * The same JAR then works in {@code plugins/} and in {@code plugins/UltiTools/plugins/}, with the same configuration
 * and data. Keep the subclass empty: {@code plugins/UltiTools/plugins/} does not use it, so code in it would run only
 * in {@code plugins/}.
 * <p>
 * Put the subclass into a package that the module does not scan, for example {@code org.example.shop.plugin} next to
 * {@code org.example.shop.module}. UltiTools before 7.19.0 does not have this class: there the module still starts from
 * {@code plugins/UltiTools/plugins/}, but it logs a skipped class if the subclass is in a scanned package.
 * <p>
 * The module starts when the server enables this plugin and ends when the server disables it. If the module does not
 * start, the plugin is disabled, and {@code /ul list} tells why.
 *
 * @since 7.19.0
 */
@ApiStatus.Experimental
public abstract class ModulePlugin extends JavaPlugin {

    /** Does nothing: what the module does belongs in its {@code UltiToolsPlugin} class, which runs from both folders. */
    @Override
    public final void onLoad() {
        // The module starts in onEnable.
    }

    /** Starts the module in this JAR. */
    @Override
    public final void onEnable() {
        UltiTools framework = UltiTools.getInstance();
        if (framework == null || !framework.isEnabled()) {
            getLogger().severe("UltiTools is not running, so this module does not start. UltiTools was disabled or did not start; the server log above says why.");
        } else if (framework.getPluginManager().startFromPluginsFolder(this, getFile())) {
            return;
        }
        getServer().getPluginManager().disablePlugin(this);
    }

    /** Ends the module, unless UltiTools already did. */
    @Override
    public final void onDisable() {
        UltiTools framework = UltiTools.getInstance();
        if (framework != null && framework.getPluginManager() != null) {
            framework.getPluginManager().stopFromPluginsFolder(this);
        }
    }
}
