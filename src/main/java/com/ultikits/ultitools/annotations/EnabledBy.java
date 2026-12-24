package com.ultikits.ultitools.annotations;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Turns a command executor or a listener on and off with a boolean setting that follows a reload.
 * <pre>{@code
 * @CmdExecutor(alias = {"warp"})
 * @EnabledBy(config = FeatureConfig.class, key = "features.warp.enabled")
 * public class WarpCommands extends BaseCommandExecutor { ... }
 * }</pre>
 * Modules and connected external plugins can both use it, each with its own configuration entity.
 *
 * <p><b>Unlike {@link ConditionalOnConfig}</b>, which decides once at load whether the component exists
 * at all, the component is always created and injected. Only its entry points are switched:
 * <ul>
 *   <li><b>A {@code BaseCommandExecutor}</b> stays registered. While the setting is {@code false}, every
 *       use of the command gets one standard reply, {@code command.error.feature_off}: no command method,
 *       help method, custom validator or completion provider runs, and no cooldown starts. A sender who
 *       fails the class-level sender-type or permission check, or lacks the permission of the subcommand
 *       they typed, gets that refusal instead. Subcommand names can still be completed.</li>
 *   <li><b>A listener</b> registered by the framework, through {@link EventListener} or
 *       {@code ListenerManager}, receives no events while the setting is {@code false}. Turning it on
 *       registers its handlers again, behind other handlers of the same priority. To remove such a
 *       listener for good, call {@code ListenerManager.unregister}: after Bukkit's
 *       {@code HandlerList.unregisterAll}, turning the setting off and on registers it again. A listener
 *       passed to Bukkit directly is not switched.</li>
 * </ul>
 *
 * <p><b>When a change applies.</b> The setting is read at load or connect, then at each
 * {@code /ul reload} or {@code UltiToolsAPI.reload(this)}. A panel edit, or a value set in code, takes
 * effect at the next reload. If a reload fails, the running state is kept.
 *
 * <p><b>Turning a feature off cleans nothing up.</b> A command or handler that is already running
 * finishes, and open screens, submitted tasks and cached state stay. Use
 * {@link Scheduled#enabledKey()} with the same key to switch a scheduled method; this annotation does
 * not affect {@code @Scheduled} methods of the class it is on.
 *
 * <p><b>Checked at load or connect.</b> The host is refused when the configuration class is not
 * registered exactly once for it, the key names no {@code @ConfigEntry}, the field is not a primitive
 * {@code boolean}, or the class is neither a {@code BaseCommandExecutor} nor a Bukkit listener.
 * A subclass inherits the switch unless it declares its own.
 *
 * <p>Releases before 7.10.0 ignore this annotation, which would leave the feature always on. A module
 * that uses it must therefore declare at least {@code api-version: 71000}, or it is refused. An
 * external plugin declares no level; it should require UltiTools 7.10.0 itself.
 *
 * @since 7.10.0
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface EnabledBy {
    /**
     * Config entity class that holds the setting. It must be registered exactly once for the host.
     *
     * @return the config entity class
     */
    Class<? extends AbstractConfigEntity> config();

    /**
     * The {@code @ConfigEntry} path of a primitive {@code boolean} field, or the field name when the
     * path is empty. {@code true} means on.
     *
     * @return the setting's key
     */
    String key();
}
