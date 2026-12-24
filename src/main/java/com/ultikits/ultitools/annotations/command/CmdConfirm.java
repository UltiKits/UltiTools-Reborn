package com.ultikits.ultitools.annotations.command;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Asks the sender to confirm before a {@code @CmdMapping} method runs. For commands that delete or
 * overwrite something. Works the same in modules and in external plugins connected with
 * {@code UltiToolsAPI.connect(this)}; hand-written {@code BrigadierCommand}s are not covered.
 * <ul>
 *   <li><b>Player:</b> a yes/no dialog. The command runs only if the player chooses yes in time.</li>
 *   <li><b>Server console, remote console (RCON) and UltiCloud panel:</b> the first call only prints
 *       the question. The command runs when the same mapping is called again with the same arguments
 *       in time, in a later server tick: one input that runs the command several times, such as
 *       {@code execute as} with several targets, only asks. Each of the three keeps one waiting call per
 *       executor, so another confirmable call replaces it, and everyone using the same one of the three
 *       shares it. Text arguments must match exactly; a player selector such as {@code @r} must also
 *       resolve to the same player.</li>
 *   <li><b>Every other sender</b> (command blocks, command minecarts, other entities): refused.</li>
 * </ul>
 * <p>
 * <b>The method must still check its own conditions.</b> The framework confirms that the sender wants
 * the command, not that it is still possible or safe. Up to {@link #seconds()} seconds pass between the
 * question and the call: the world may be gone, the player offline, the home already replaced. For a
 * player, the arguments are the objects resolved when the question was asked. Look up the current
 * state again inside the method, exactly as without this annotation.
 * <p>
 * Every check (sender type, permission, {@code @UsageLimit}, {@code @CmdCD}, custom validators) runs
 * before the question and again before the confirmed call. An unconfirmed call holds no usage lock and
 * starts no cooldown. Unloading the module or disconnecting the plugin drops waiting confirmations.
 * <p>
 * This guards against mistakes, not against automation: anything that runs the command as the console
 * again in a later tick, such as a scheduled task, confirms by repeating.
 *
 * <p>
 * <b>UltiTools 7.9 and earlier ignore this annotation and run the command without asking.</b> A module
 * that uses it must declare {@code api-version: 71000}; an external plugin must not register the
 * command on an older UltiTools.
 *
 * <pre>{@code
 * @CmdConfirm(seconds = 30, message = "my-module:world.delete.confirm")
 * @CmdMapping(format = "delete <world>")
 * public void delete(@CmdSender CommandSender sender, @CmdParam("world") String name) {
 *     World world = Bukkit.getWorld(name);
 *     if (world == null) { ... }   // still needed: it may have been deleted meanwhile
 * }
 * }</pre>
 *
 * @since 7.10.0
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface CmdConfirm {
    /**
     * How long the sender may take to confirm, from 1 to 43200 (12 hours). Another value is refused
     * when the command is registered.
     *
     * @return seconds
     */
    int seconds() default 30;

    /**
     * Question to show, as a message key in {@code "<namespace>:<path>"} form, for example
     * {@code "my-module:world.delete.confirm"}. The message may use {@code <command>}, the command as
     * typed. A malformed key is refused when the command is registered.
     *
     * @return the namespaced message key, or empty for the framework's question
     */
    String message() default "";
}
