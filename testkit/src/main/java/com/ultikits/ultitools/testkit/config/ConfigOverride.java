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

    /** @return the annotated entity declaring the key, or the sentinel when using {@link #file()} */
    Class<? extends AbstractConfigEntity> entity() default AbstractConfigEntity.class;

    /** @return the existing setting's dotted path */
    String key();

    /** @return one YAML flow value, for example {@code true}, {@code 20} or {@code ["a", "b"]} */
    String value();
}
