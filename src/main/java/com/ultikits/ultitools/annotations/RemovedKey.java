package com.ultikits.ultitools.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Tells server operators what happened to a configuration key an earlier version declared. Put it on the
 * {@link ConfigEntity} class, once per key, next to the settings that remain:
 *
 * <pre>{@code
 * @ConfigEntity("config/config.yml")
 * @RemovedKey(path = "messages.prefix", now = "messages/<locale>.yml")
 * @RemovedKey(path = "legacy-mode")
 * public class ChatConfig extends AbstractConfigEntity { ... }
 * }</pre>
 *
 * <p>If the file still holds the key when the configuration is first loaded, the framework's warning about
 * undeclared keys names the key and adds this text. The annotation never reads, moves or deletes a value, and
 * the file is not changed. A key that no file holds produces no output, and a key that a
 * {@link ConfigEntry} setting declares or contains is not reported.
 *
 * <p>Annotations on superclasses count too; for the same path the subclass wins. The annotation works the same
 * for a module and for a plugin connected with {@code UltiToolsAPI.connect(this)}.
 *
 * @since 7.10.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Repeatable(RemovedKeys.class)
public @interface RemovedKey {
    /**
     * The removed setting or section, as the dotted path its {@link ConfigEntry#path()} had. A path also covers
     * every undeclared key below it, unless a longer path is listed for that key.
     *
     * @return the dotted path
     */
    String path();

    /**
     * Where the setting is now, as operators should read it: a file, another key or a command. It appears in the
     * console as written and is not looked up in the message catalogue.
     *
     * @return the new location, or an empty string when nothing replaces the key
     */
    String now() default "";
}
