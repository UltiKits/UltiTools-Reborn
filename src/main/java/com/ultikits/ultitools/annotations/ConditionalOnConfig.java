package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Conditionally registers a component based on a YAML config value.
 * <p>
 * When placed on a {@code @Service}, {@code @CmdExecutor}, {@code @EventListener}, or any
 * component class, the framework checks the specified config file and key <b>once</b> when it
 * scans the module at load or the external plugin at connect. Only a YAML boolean {@code true}
 * counts as true: a string such as {@code "true"}, a missing key or file, or a file that cannot
 * be read or parsed counts as {@code false}.
 * A false result skips the component unless {@code negate = true}, which reverses the decision.
 * If the file holds the path in more than one form, the framework refuses the module load or
 * external plugin connection.
 *
 * <p>For example, given a {@code config/config.yml} relative to the owning host's configuration
 * folder, the following checks {@code enabled: true} under {@code features.warp} in that file:
 * <pre>{@code
 * @CmdExecutor(alias = {"warp"})
 * @ConditionalOnConfig(value = "config/config.yml", path = "features.warp.enabled")
 * public class WarpCommands extends BaseCommandExecutor {
 * }
 * }</pre>
 *
 * <p><b>A restart is required for a change to the named key to take effect, in both
 * directions.</b> {@code ul reload} re-reads the config file, but only <i>reports</i> the drift
 * as a {@code Level.WARNING} naming the class, the file, the key, and the new direction -- it
 * does not register or unregister anything (issue #392, D-01). See {@code
 * com.ultikits.ultitools.context.ConditionalRegistrationEvaluator} for the reporting mechanism
 * and why re-registering on reload was rejected.
 *
 * <p>For a command or listener that must change without restarting, use {@link EnabledBy}; for a
 * scheduled method, {@link Scheduled#enabledKey()}. In any other component, check the current config
 * value instead of using this annotation to control registration.
 *
 * @since 6.2.0
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ConditionalOnConfig {
    /**
     * Config file path relative to the module's configuration folder
     * ({@code plugins/UltiTools/pluginConfig/<module name>/}, given by
     * {@code UltiToolsPlugin#getResourceFolderPath()}) or the external plugin's Bukkit data folder.
     * For example, {@code config/config.yml} is relative to the owning host's folder.
     *
     * @return the config file path
     */
    String value();

    /**
     * The setting's dotted path, resolved as for {@link ConfigEntry#path()}: it can be written as
     * nested keys, one flat dotted key, or a mix. A slash is part of a key, not a separator.
     *
     * @return the config key path
     */
    String path();

    /**
     * If true, register when the config value is false (inverted logic).
     *
     * @return true to negate the condition
     */
    boolean negate() default false;
}
