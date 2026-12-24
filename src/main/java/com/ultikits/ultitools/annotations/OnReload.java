package com.ultikits.ultitools.annotations;

import com.ultikits.ultitools.abstracts.ReloadReport;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a bean method to run each time the module or connected external plugin that owns the bean is reloaded.
 * <pre>{@code
 * @Service
 * public class SideBarService {
 *     @OnReload
 *     void restart(ReloadReport report) {
 *         ...
 *     }
 * }
 * }</pre>
 * <p>
 * <b>Who can use it.</b> Module authors and developers of connected external plugins alike. The method must be on a
 * singleton bean of that module or plugin. It never runs on a prototype bean, on an object the container does not
 * manage, or on the main class: a {@code JavaPlugin} main class is not a bean, and a module's main class overrides
 * {@code onReload} instead.
 * <p>
 * <b>When it runs.</b> During {@code /ul reload}, {@code /ul reload <name>}, a module's {@code reloadSelf()} or
 * {@code reloadWithReport()}, and {@code UltiToolsAPI.reload(plugin)}; on the server thread; after the framework has
 * reloaded the configuration, config-bound timings and messages, after every {@link OnConfigChange} method, and
 * before the module main class's {@code onReload}. It does not run at startup, after a panel edit of one
 * configuration file, or when those framework steps throw. {@link OnConfigChange} covers the panel edit.
 * <p>
 * <b>Order.</b> Beans run in the order in which their creation completed, so a bean runs after the beans injected
 * into it, unless they depend on each other in a circle. The order of several methods on one bean is not specified.
 * <p>
 * <b>Failures.</b> If the method throws, the framework logs a WARNING with the stack trace, records the method in
 * the {@link ReloadReport} as a part that did not reload, and continues with the next method. The reload is then
 * reported as partial.
 * <p>
 * <b>Declaration.</b> Any visibility; not static; returns {@code void}; takes no parameter or one
 * {@link ReloadReport}, to record parts that did not reload without throwing. Any other declaration refuses the
 * module or plugin at startup. Nothing is registered: a bean is not called once its container starts to close or no
 * longer holds it.
 *
 * @since 7.10.0
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OnReload {
}
