package com.ultikits.ultitools.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Holds several {@link RemovedKey} annotations on one class. Repeating {@link RemovedKey} creates it.
 *
 * @since 7.10.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface RemovedKeys {
    /** @return the removed keys */
    RemovedKey[] value();
}
