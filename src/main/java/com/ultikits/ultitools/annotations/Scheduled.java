package com.ultikits.ultitools.annotations;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method for automatic scheduled execution by the framework.
 * <p>
 * The annotated method must be {@code void} and take no parameters.
 * It must be inside a {@code @Service} or other managed bean.
 * {@link com.ultikits.ultitools.manager.TaskManager} runs tasks on the owning host's scheduler;
 * tasks end when the module unloads or the external plugin disconnects. It walks the class hierarchy when scanning for
 * {@code @Scheduled} methods, so an annotated method is still found on a ByteBuddy AOP proxy of
 * the declaring bean, and a method declared on a superclass of the bean -- an abstract base
 * service -- is scheduled too (as of 6.3.0, #532; before, only the bean class's own declared
 * methods were scanned). An overridden method is scheduled once, with the most derived
 * declaration's annotation; an override that does not carry {@code @Scheduled} itself is not
 * scheduled, because Java does not inherit annotations on methods.
 *
 * <p>Usage example:
 * <pre>{@code
 * @Service
 * public class InterestService {
 *     @Scheduled(period = 36000, async = true)  // Every 30 minutes, async
 *     public void distributeInterest() {
 *         // Framework calls this automatically
 *     }
 * }
 * }</pre>
 * {@code async = true} runs the method body off the main thread. For config-bound timings, a
 * synchronous trigger observes each fire before dispatching the async body; see the binding
 * contract below (#535). Literal async tasks retain their direct async scheduling behavior.
 * As of 7.0, literal async delays and periods are wall-clock durations (50 ms per tick),
 * not server tick time.
 *
 * <h2>Binding the timing to a config key (6.3.0)</h2>
 * Instead of a literal, {@link #periodKey()} and {@link #delayKey()} can name a
 * {@code @ConfigEntry} path on the host's own config entity, given by {@link #config()}. The
 * value is read in <b>seconds</b> and multiplied by 20 for ticks, so an operator can tune the
 * interval without a second, hand-written scheduler:
 * <pre>{@code
 * @Scheduled(config = EconomyConfig.class, periodKey = "interest.interval", delayKey = "interest.interval")
 * public void distributeInterest() { ... }
 * }</pre>
 * <ul>
 *   <li><b>The default lives only in the config field</b> ({@code private int interestInterval = 1800;}).
 *       Leave the literal it replaces unset: {@code period} with {@code periodKey}, {@code delay}
 *       with {@code delayKey}. Setting both refuses the host at load or connect.</li>
 *   <li><b>Checked at load or connect.</b> Only the declaring host is refused, naming the key and the value, when the
 *       config class is not registered exactly once for that host (a directory
 *       {@code @ConfigEntity} cannot be bound), the key matches no {@code @ConfigEntry} path, the
 *       field is not an {@code int}, {@code long}, {@code Integer} or {@code Long}, or the value is
 *       below 1 second, {@code null} or above {@code Integer.MAX_VALUE / 20} seconds (about 3.4
 *       years). {@code 0} does not mean "off".</li>
 *   <li><b>Inherited methods included.</b> The binding is found on the same methods as an
 *       unbound {@code @Scheduled}: the bean class (after unwrapping an AOP proxy) and its
 *       superclasses, each overridden method once (#532). A bound method inherited from an
 *       abstract base is scheduled and checked at load like one the bean class declares.</li>
 *   <li><b>Applied at {@code /ul reload}</b>, keeping the task's place in its cycle: the next run
 *       is the last run plus the new period (before the first run: the arm time plus the new
 *       delay), or the next tick if that moment has already passed. A reload never runs the task
 *       early and never postpones it by restarting its clock; a task whose value did not change is
 *       not touched. An invalid value on reload is not applied -- the running value is kept, a
 *       WARNING names the key, and the reload is reported as partial, naming the key, the refused
 *       value and the value kept, so {@code /ul reload} does not reply plain success (#595). A
 *       panel edit takes effect at the next {@code /ul reload}. The
 *       reload step runs on the main thread only.</li>
 *   <li><b>Panel edits are range-checked.</b> A panel write that sets a bound key outside this
 *       range (for example {@code 0}) is refused like a {@code @Range} violation, and nothing is
 *       written.</li>
 *   <li><b>No {@code @Range} on a bound field.</b> The binding's range above is the field's range.
 *       A module {@code @Range} on the same field would make an out-of-range reload throw from the
 *       config reload itself, which aborts the rest of that module's reload (issue #509) instead of
 *       keeping the running value.</li>
 *   <li><b>Async bindings.</b> With {@code async = true}, a synchronous trigger records each fire
 *       on the main thread, then submits the method body to the async scheduler with a 50 ms
 *       wall-clock delay (one nominal tick, #535). The body starts about 50 ms after the trigger,
 *       or later under load; the period and reload phase are measured between triggers, not between
 *       worker starts or completions.
 *       Reload leaves already-dispatched work alone. Slow bodies may overlap, as with literal async
 *       tasks, and must not use thread-unsafe Bukkit APIs. Unload or disconnect cancels the trigger and
 *       pending workers; a body already running may finish. Literal async tasks are unchanged.</li>
 * </ul>
 *
 * <p>In UltiTools 6.2.x, a module must pass the API version check first. For each method
 * the scheduler discovers in a module or external plugin, it ignores the binding elements
 * and uses the literal or default values of {@link #delay()} and {@link #period()}.
 * For example, a task with
 * {@code delayKey = "start.delay"} and {@code period = 1200} uses the default delay of
 * zero and repeats every 1,200 ticks. In the {@code distributeInterest()} example above,
 * both timings are bound, so the task uses the defaults ({@code delay = 0} and
 * {@code period = -1}) and runs once.
 *
 * <h3>Version requirements for the {@code distributeInterest()} example</h3>
 * <ul>
 *   <li><b>External plugins (7.2.0).</b> Bind to a configuration entity registered by
 *       {@code UltiToolsAPI.connect(this)}. {@code UltiToolsAPI.reload(this)} refreshes the binding just
 *       like {@code /ul reload}. The module API level does not apply to external plugins.</li>
 *   <li><b>Declare {@code api-version: 630}</b> in the module's {@code plugin.yml}. An older
 *       framework does not know these elements and silently ignores them -- the method would then
 *       run once at load instead of on the configured interval -- so the floor is what makes it
 *       refuse the module instead. 6.3.0 itself refuses a module that uses a binding while
 *       declaring a lower {@code api-version}, so the mistake shows up where it is made.</li>
 * </ul>
 * A method with no binding behaves exactly as before 6.3.0.
 *
 * @since 6.2.0
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Scheduled {
    /**
     * Initial delay in ticks before first execution. Default: 0. On the main thread a delay of 0
     * runs on the next tick at the earliest. Leave unset when {@link #delayKey()} is set.
     *
     * @return delay in ticks
     */
    long delay() default 0;

    /**
     * Repeat interval in ticks. Zero or a negative value runs once after the delay. Default: -1.
     * Leave unset when {@link #periodKey()} is set.
     *
     * @return period in ticks
     */
    long period() default -1;

    /**
     * Run the method body on an async thread instead of the main server thread. Default: false.
     * For a config-bound task, the trigger remains synchronous and the async body is submitted
     * with a one-tick delay; literal async tasks use the scheduler directly.
     *
     * @return true if async
     */
    boolean async() default false;

    /**
     * Config entity class whose {@code @ConfigEntry} keys {@link #periodKey()} and
     * {@link #delayKey()} name. It must be registered exactly once for the host, and the value
     * is read from that same instance, which {@code /ul reload} reloads in place. Default:
     * {@link AbstractConfigEntity} itself, meaning unbound. See "Binding the timing to a config
     * key" above.
     *
     * @return the bound config entity class
     * @since 6.3.0
     */
    Class<? extends AbstractConfigEntity> config() default AbstractConfigEntity.class;

    /**
     * {@code @ConfigEntry} path whose value, in seconds (at least 1), is the repeat interval. The
     * path is matched as {@code @ConfigEntry(path = ...)} declares it, or the field name when the
     * path is empty. Requires {@link #config()}; excludes {@link #period()}. Default: unbound.
     *
     * @return the bound period key
     * @since 6.3.0
     */
    String periodKey() default "";

    /**
     * {@code @ConfigEntry} path whose value, in seconds (at least 1), is the initial delay. May
     * name the same key as {@link #periodKey()} -- a task that must not run at load, such as a
     * payout, waits one full interval first. Requires {@link #config()}; excludes {@link #delay()}.
     * Default: unbound.
     *
     * @return the bound delay key
     * @since 6.3.0
     */
    String delayKey() default "";
}
