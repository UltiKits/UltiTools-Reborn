package com.ultikits.ultitools.annotations.command;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Command mapping annotation.
 *
 * @see <a href="https://dev.ultikits.com/guide/essentials/cmd-executor#basic-usage">Command Executor</a>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface CmdMapping {
    /**
     * @return command format  <br>
     * For example: if command is "/test" then <br> "" stands for "/test";<br>"&lt;player&gt;" stands for "/test &lt;player&gt;"; <br>"send &lt;message&gt;" stands for "/test send &lt;message&gt;"
     * <p>
     * As of 7.10.0 the last parameter can be optional: {@code "<amount> [currency]"} runs the same
     * method for {@code <amount>} and for {@code <amount> <currency>}, and passes {@code null} for
     * {@code currency} when it is omitted. The following is refused when the command is compiled:
     * <ul>
     *     <li>an optional parameter that is not last, so a format has at most one;</li>
     *     <li>an optional parameter of a primitive type, which cannot hold {@code null};</li>
     *     <li>an optional parameter whose name already appears earlier in the format;</li>
     *     <li>{@code [name...]}, because {@code <name...>} already accepts an empty tail;</li>
     *     <li>a literal at the same position in another mapping of the executor, because the input
     *     would be ambiguous. The framework's own help literal is not a mapping: it keeps
     *     precedence over an optional parameter directly after the command label.</li>
     * </ul>
     * A bracketed word is a parameter only if the method has a {@link CmdParam} of that name;
     * otherwise it remains a literal, as before 7.10.0.
     * <p>
     * Give every parameter its own name. As of 7.13.1, a required name that appears more than once logs
     * a warning at registration, and the method receives only the last value.
     */
    String format();

    /**
     * @return command permission
     */
    String permission() default "";

    /**
     * @return if command requires op
     */
    boolean requireOp() default false;

    /**
     * What this command does, shown by the help that {@code BaseCommandExecutor#handleHelp} generates.
     * This is a message key in {@code "<namespace>:<path>"} form, for example
     * {@code "my-module:command.send"}, so each reader sees it in their own language. Plain text is not
     * accepted: a malformed key logs a warning at registration, and help lists the command without a
     * description. An executor that overrides {@code handleHelp} does not show this value by itself.
     *
     * @return the namespaced message key, or empty for no description
     * @since 7.10.0
     */
    String description() default "";
}
