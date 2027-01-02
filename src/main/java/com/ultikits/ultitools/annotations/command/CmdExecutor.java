package com.ultikits.ultitools.annotations.command;

import com.ultikits.ultitools.annotations.Component;

import java.lang.annotation.*;

/**
 * Command executor annotation.
 *
 * @author qianmo
 * @version 1.0.0
 * @see <a href="https://dev.ultikits.com/guide/essentials/cmd-executor#first-command">Command Executor</a>
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Component
public @interface CmdExecutor {

    /**
     * @return permission
     */
    /**
     * <b>Note on what a player sees when they lack this permission (#383).</b> This value is also
     * registered with Bukkit, so Paper removes the command from an unpermitted player's command
     * tree and answers with a parse error -- the framework's own refusal message is shown to the
     * console only. Declare the permission on {@code @CmdMapping} instead if a player should be
     * told why. See {@code PermissionValidator}'s class javadoc.
     */
    String permission() default "";

    /**
     * @return description
     */
    String description() default "";

    /**
     * The root label followed by its aliases.
     * <p>
     * A second command that declares a root label already in use is refused, also when both classes
     * belong to the same module or connected plugin. A taken alias is dropped and the rest of the
     * command is registered. Both cases are logged with the two classes (as of 7.10.0).
     *
     * @return command alias
     */
    String[] alias();

    /**
     * @return if requires op
     */
    boolean requireOp() default false;

    /**
     * Skips automatic registration. A module then registers the class with
     * {@code CommandManager#register}; a connected plugin has no way to do so. Either can also run it from
     * its own {@code BrigadierCommand} with the same label. As of 7.10.0 the console names executors that were
     * still not registered when the server built its commands. As of 7.19.0 it leaves out an executor whose
     * module or plugin registered the first label in another way.
     *
     * @return if it is manually register
     */
    boolean manualRegister() default false;
}
