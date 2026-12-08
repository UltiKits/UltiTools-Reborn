package com.ultikits.ultitools.testkit.config;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.jetbrains.annotations.ApiStatus;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;

/** Replaces one setting before module registration, in the test class's temporary server only. */
@ApiStatus.Experimental
@Target({})
@Retention(RetentionPolicy.RUNTIME)
public @interface ConfigOverride {
    /** @return a module listed in {@code @UltiToolsTest} */
    Class<? extends UltiToolsPlugin> module();

    /** @return the bundled YAML path relative to the module, or empty when using {@link #entity()} */
    String file() default "";

    /**
     * @return the entity declaring the key and the staged YAML path, or the sentinel when using {@link #file()};
     *         a path chosen by manual module registration is not used
     */
    Class<? extends AbstractConfigEntity> entity() default AbstractConfigEntity.class;

    /** @return the dotted key in bundled YAML or the path of a declared {@code @ConfigEntry} in entity mode */
    String key();

    /** @return one YAML flow value, for example {@code true}, {@code 20} or {@code ["a", "b"]} */
    String value();
}
