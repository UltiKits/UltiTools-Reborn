package com.ultikits.ultitools.annotations;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.scheduling.Overlap;
import com.ultikits.ultitools.scheduling.StopSignal;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.TimeUnit;

/**
 * Marks a method for automatic scheduled execution by the framework.
 * <p>
 * The annotated method must be {@code void} and take no parameters or, as of 7.10.0, a single
 * {@link StopSignal} that tells the run when to stop.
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
 * value is read in <b>seconds</b>, or in {@link #unit()}, and multiplied by 20 per second for ticks, so
 * an operator can tune the interval without a second, hand-written scheduler:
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
 *       field is not an {@code int}, {@code long}, {@code Integer}, {@code Long} or, as of 7.13.0, a
 *       {@link java.time.Duration}, or the value is below 1, {@code null} or above
 *       {@code Integer.MAX_VALUE / 20} seconds (about 3.4 years). {@code 0} does not mean "off"; use {@link #enabledKey()} for that.</li>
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
 *       Reload leaves already-dispatched work alone unless it turns the task off. Slow bodies may
 *       overlap because each trigger submits a separate worker; {@code overlap = Overlap.SKIP}
 *       prevents that. Literal repeating async tasks serialize successive executions.
 *       Neither kind may use thread-unsafe Bukkit APIs. Unload or disconnect cancels the trigger and
 *       pending workers; a body already running may finish, and a {@link StopSignal} parameter tells
 *       it to stop. Literal async tasks are unchanged.</li>
 * </ul>
 *
 * <h2>Binding a {@code Duration} setting (7.13.0)</h2>
 * A key may name a {@link java.time.Duration} entry, which the operator writes as {@code 30s} or {@code 1h30m}. It has
 * its own unit, so {@link #unit()} does not apply to it; setting a unit while every bound timing is a {@code Duration}
 * refuses the host. The range above still applies, and the length must be a whole number of seconds: {@code 1500ms} is
 * refused, not rounded.
 *
 * <h2>Turning a task on and off with a setting (7.10.0)</h2>
 * {@link #enabledKey()} names a primitive {@code boolean} entry of the same {@link #config()}, on its
 * own or together with the timing keys:
 * <pre>{@code
 * @Scheduled(config = BackupConfig.class, enabledKey = "backup.enabled", periodKey = "backup.minutes",
 *         unit = TimeUnit.MINUTES, async = true, overlap = Overlap.SKIP)
 * public void backUp(StopSignal stop) { ... }
 * }</pre>
 * <ul>
 *   <li>The setting is read at load or connect and at each reload, like the timing keys. All keys are
 *       checked even while the task is off.</li>
 *   <li>Turning it off cancels the trigger and queued async bodies. A running body finishes, and its
 *       {@link StopSignal} is set.</li>
 *   <li>Turning it on counts the delay from the reload, but never runs the task sooner than one period
 *       after its last run, so switching off and on cannot make a payout come early. A task without a
 *       period runs at most once per load, however often it is switched.</li>
 *   <li>A task with an {@code enabledKey} is config-bound even with literal timings: its trigger counts
 *       server ticks, as described under "Async bindings".</li>
 *   <li>A module using {@code enabledKey} or {@code unit} must declare at least
 *       {@code api-version: 71000}, or it is refused, because earlier releases ignore both. They ignore
 *       {@link #overlap()} too, without that check.</li>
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
 *   <li><b>Modules targeting UltiTools 7.x.</b> Declare at least {@code api-version: 700}
 *       in the module's {@code plugin.yml}, up to the running framework's API level.
 *       The binding minimum of {@code 630} dates to 6.3.0. Earlier releases silently
 *       ignore the binding and run the method once at load.</li>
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
     * {@link AbstractConfigEntity} itself, meaning unbound. {@link #enabledKey()} uses it too. See "Binding the timing to a config
     * key" above.
     *
     * @return the bound config entity class
     * @since 6.3.0
     */
    Class<? extends AbstractConfigEntity> config() default AbstractConfigEntity.class;

    /**
     * {@code @ConfigEntry} path whose value, in {@link #unit()} (at least 1), is the repeat interval. The
     * path is matched as {@code @ConfigEntry(path = ...)} declares it, or the field name when the
     * path is empty. Requires {@link #config()}; excludes {@link #period()}. Default: unbound.
     *
     * @return the bound period key
     * @since 6.3.0
     */
    String periodKey() default "";

    /**
     * {@code @ConfigEntry} path whose value, in {@link #unit()} (at least 1), is the initial delay. May
     * name the same key as {@link #periodKey()} -- a task that must not run at load, such as a
     * payout, waits one full interval first. Requires {@link #config()}; excludes {@link #delay()}.
     * Default: unbound.
     *
     * @return the bound delay key
     * @since 6.3.0
     */
    String delayKey() default "";

    /**
     * {@code @ConfigEntry} path of a primitive {@code boolean} field that turns the task on and off, at
     * load and at each reload. Requires {@link #config()}. See "Turning a task on and off with a
     * setting" above. Default: always on.
     *
     * @return the on/off key
     * @since 7.10.0
     */
    String enabledKey() default "";

    /**
     * Unit of the values that {@link #periodKey()} and {@link #delayKey()} name: {@code SECONDS},
     * {@code MINUTES}, {@code HOURS} or {@code DAYS}. It applies neither to a
     * {@link java.time.Duration} setting, which has its own unit, nor to {@link #period()} and {@link #delay()}, which
     * are always ticks; setting it without a timing key refuses the host.
     *
     * @return the unit of the bound timings
     * @since 7.10.0
     */
    TimeUnit unit() default TimeUnit.SECONDS;

    /**
     * What to do when a run is due while the previous one has not finished. Only asynchronous repeating
     * tasks can be in that state; the setting changes nothing for others. Default: {@link Overlap#ALLOW},
     * the behavior before 7.10.0.
     *
     * @return the overlap rule
     * @since 7.10.0
     */
    Overlap overlap() default Overlap.ALLOW;
}
