package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Config entity annotation.
 *
 * @see <a href="https://dev.ultikits.com/guide/essentials/config-file">Configuration</a>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ConfigEntity {
    /**
     * @return config file path
     */
    String value();
}
