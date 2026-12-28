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
    /**
     * By default the framework registers scanned listeners after a module's {@code registerSelf()}
     * or during an external plugin's {@code UltiToolsAPI.connect(this)}. Set this to {@code true}
     * to call {@code getListenerManager().register(this, X.class)} in a module or register the bean
     * with Bukkit under your own plugin. Without the flag, as of 7.14.1 the module gets one
     * registration and one warning for the same object. The external plugin still handles events twice.
     *
     * @return whether you register this listener yourself
     */
    boolean manualRegister() default false;
}
