package com.ultikits.ultitools.annotations;

import java.lang.annotation.*;

/**
 * Event listener annotation.
 *
 * @see <a href="https://dev.ultikits.com/guide/essentials/event-listener">Event Listener</a>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@Component
public @interface EventListener {
    boolean manualRegister() default false;
}
