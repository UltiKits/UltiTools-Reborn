package com.ultikits.ultitools.annotations;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a bean method to run after a configuration of the same module or connected external plugin was read again
 * from its file.
 * <pre>{@code
 * @Service
 * public class SideBarService {
 *     @Autowired
 *     private SideBarConfig config;
 *
 *     @OnConfigChange(SideBarConfig.class)
 *     void rebuild() {
 *         ...
 *     }
 * }
 * }</pre>
 * <p>
 * <b>Who can use it.</b> Module authors and developers of connected external plugins alike, on a singleton bean, as
 * for {@link OnReload}.
 * <p>
 * <b>When it runs.</b> On the server thread, in the following cases:
 * <ul>
 *   <li>after a panel edit of that configuration file (the panel edits module configurations only);</li>
 *   <li>after the module or plugin itself called {@code reload()} on the configuration;</li>
 *   <li>during a reload of the whole module or plugin, once per method, when all its configurations, config-bound
 *       timings and messages are reloaded and before any {@link OnReload} method. If a configuration then fails to
 *       reload, the methods for those that did reload still run.</li>
 *   <li>as of 7.14.1, also when such a reload only adds or removes files in a configuration directory of that class.</li>
 * </ul>
 * It runs whenever the file was read again, even if no value differs. It does not run for the first load at startup,
 * for a refused reload, for {@code save()} or for a value set in code.
 * <p>
 * A reload that the method itself starts does not call that same method again; other methods still run for it.
 * <p>
 * <b>Failures.</b> If the method throws, the framework logs a WARNING with the stack trace and continues with the
 * next method. A reload of the whole module or plugin is then reported as partial, also when an {@link OnReload}
 * method or the main class's {@code onReload} reloaded the configuration again and the method failed for that second
 * reload. A panel edit is answered as saved but not fully applied. The caller of {@code AbstractConfigEntity.reload()} does not receive the exception.
 * <p>
 * <b>Order</b> is that of {@link OnReload}. <b>Declaration.</b> Any visibility; not static; returns {@code void};
 * no parameters. Any other declaration refuses the module or plugin at startup. Unlike a listener passed to
 * {@code AbstractConfigEntity.addChangeListener}, nothing is registered, so the method cannot be registered twice
 * and stops running when the container starts to close or no longer holds the bean.
 *
 * @since 7.10.0
 */
@Documented
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface OnConfigChange {

    /**
     * The configuration classes to watch, at least one. A subclass of a named class matches too. A class that this
     * module or plugin has not registered as a configuration never matches.
     *
     * @return the watched configuration classes
     */
    Class<? extends AbstractConfigEntity>[] value();
}
