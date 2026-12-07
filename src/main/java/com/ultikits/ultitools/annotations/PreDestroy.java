package com.ultikits.ultitools.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method to be called before the bean is destroyed.
 * <p>
 * This annotation is applied to a method that needs to be executed before the bean
 * is removed from the container.
 * On close, the container invokes the callbacks in reverse order of completed singleton
 * creation. Each managed singleton instance is destroyed once, even if it has aliases.
 * </p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface PreDestroy {
}
