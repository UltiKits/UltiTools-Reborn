package com.ultikits.ultitools.annotations;

import java.lang.annotation.*;

/**
 * Enable auto register annotation.
 *
 * @see <a href="https://dev.ultikits.com/guide/advanced/auto-register">Auto Register</a>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Documented
public @interface EnableAutoRegister {
    /**
     * @return an additional package for configuration entities and converters only
     * @deprecated As of 7.8.0, use {@link UltiToolsModule#scanBasePackages()} to select
     *             common roots for components, configuration entities and converters.
     *             Existing declarations retain their original scope.
     */
    @Deprecated(since = "7.8.0")
    String scanPackage() default "";

    /**
     * @return whether auto register event listener
     */
    boolean eventListener() default true;

    /**
     * @return whether auto register command executor
     */
    boolean cmdExecutor() default true;

    /**
     * @return whether auto register config entity
     */
    boolean config() default true;
}
