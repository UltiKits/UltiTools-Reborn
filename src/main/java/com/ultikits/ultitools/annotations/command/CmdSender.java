package com.ultikits.ultitools.annotations.command;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Command sender annotation. <br> Support auto-cast to {@link org.bukkit.command.CommandSender} and {@link org.bukkit.entity.Player}.
 *
 * @see <a href="https://dev.ultikits.com/guide/essentials/cmd-executor#basic-usage">Command Executor</a>
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
public @interface CmdSender {
}
