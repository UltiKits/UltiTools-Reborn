package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Scheduled;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.aop.ProxyOf;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.TaskHandle;
import com.ultikits.ultitools.scheduling.Ticks;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.scheduling.internal.PaperSchedulerEngine;
import org.jetbrains.annotations.ApiStatus;

/**
 * Manages scheduled tasks for modules and connected external plugins.
 * <p>
 * Scans beans for {@link Scheduled} methods and runs them on their owner's scheduler.
 * Module registration, reload and the diagnostic task counts are main-thread confined;
 * the scheduler engine itself supports concurrent submission and retirement.
 * <p>
 * <b>Config-bound tasks (#531):</b> a {@link Scheduled} method whose period or delay is bound to
 * a module config key is scheduled from the key's value (seconds, times 20) and kept as a
 * {@link BoundTask} handle in {@link #boundTasks}, so {@link #rescheduleBound(UltiToolsPlugin)}
 * can find that one method's task again after {@code /ul reload}. A method with no binding takes
 * the literal scheduling path, with the same timing values and log line.
 *
 * @since 6.2.0
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Invokes @Scheduled methods
@ApiStatus.Internal
public class TaskManager {

    private final PaperSchedulerEngine engine;
    private final Map<Object, Scheduler> hostSchedulers = new IdentityHashMap<>();
    /** Weak identity tombstones prevent resurrection without retaining unloaded hosts. */
    private final List<WeakReference<Object>> retiredHosts = new ArrayList<>();
    /** Name lookup for legacy entry points only; no task or scheduler is keyed by name. */
    private final Map<String, Object> externalOwners = new HashMap<>();
    /** Annotation handles retained for diagnostic counts only, never for lifecycle cancellation. */
    private final Map<Scheduler, List<TaskHandle>> scheduledTasks = new IdentityHashMap<>();
    private final Map<Object, List<BoundTask>> boundTasks = new IdentityHashMap<>();
    private Scheduler coreScheduler;

    public TaskManager(JavaPlugin hostPlugin) {
        this(new PaperSchedulerEngine(hostPlugin, hostPlugin.getLogger(), PaperBackend.live(hostPlugin)));
    }

    TaskManager(PaperSchedulerEngine engine) {
        this.engine = engine;
    }

    /**
     * Returns this module instance's owner, independent of any same-name replacement.
     * Must be called on the main thread, like module registration and unload.
     *
     * @param plugin the owning module instance
     * @return the module's scheduler
     * @throws RejectedExecutionException if this module instance was already retired
     */
    public Scheduler schedulerFor(UltiToolsPlugin plugin) {
        return schedulerFor(plugin, plugin.getPluginName());
    }

    Scheduler schedulerFor(Object ownerToken, String name) {
        if (wasRetired(ownerToken)) {
            throw new RejectedExecutionException("Owner unloaded: " + name);
        }
        Scheduler existing = hostSchedulers.get(ownerToken);
        if (existing != null) {
            return existing;
        }
        Scheduler scheduler = engine.newOwner(name);
        hostSchedulers.put(ownerToken, scheduler);
        if (ownerToken instanceof ExternalPluginAdapter) {
            Object previous = externalOwners.put(name, ownerToken);
            if (previous != null && !(previous instanceof ExternalPluginAdapter)) {
                retire(previous);
            }
        }
        return scheduler;
    }

    private boolean wasRetired(Object ownerToken) {
        retiredHosts.removeIf(reference -> reference.get() == null);
        return retiredHosts.stream().anyMatch(reference -> reference.get() == ownerToken); // NOPMD - Owners use instance identity.
    }

    private void record(Scheduler scheduler, TaskHandle task) {
        scheduledTasks.computeIfAbsent(scheduler, ignored -> new ArrayList<>()).add(task);
    }

    /**
     * Scan a bean for {@link Scheduled} methods and register them on the owning scheduler.
     *
     * @param plugin the owning plugin module
     * @param bean   the bean instance to scan
     */
    public void registerScheduledMethods(UltiToolsPlugin plugin, Object bean) {
        registerScheduledMethods(plugin, plugin.getPluginName(), bean);
    }

    void registerScheduledMethods(Object ownerToken, String name, Object bean) {
        Scheduler scheduler = schedulerFor(ownerToken, name);
        UltiToolsPlugin module = ownerToken instanceof UltiToolsPlugin plugin ? plugin : null;
        scanAndSchedule(module, bean, scheduler, task -> record(scheduler, task));
    }

    /**
     * Scan a framework-owned object for {@link Scheduled} methods and register them.
     * <p>
     * The other two entry points key their tasks on a plugin module or an external plugin, and
     * both are reached by iterating a {@code SimpleContainer}'s beans. An object the framework
     * constructs directly -- {@code PlayerCacheManager}, for instance -- belongs to no container
     * and is therefore reached by neither, which is why its {@code @Scheduled} method silently
     * never ran before 6.3.0 (#384). This is the third bucket, for objects the framework owns.
     * <p>
     * Callers must not invoke this ad hoc. The set of framework-owned types whose scheduled
     * methods are registered is declared by {@code PluginManager.FRAMEWORK_SCHEDULED_OWNER_TYPES}
     * and enforced by {@code FrameworkScheduledWiringTest}; adding an object here without adding
     * its type there would reintroduce exactly the drift that guard exists to prevent.
     *
     * @param bean the framework-owned instance to scan
     * @since 6.3.0
     */
    public void registerScheduledMethodsCore(Object bean) {
        if (coreScheduler == null) {
            coreScheduler = engine.newOwner("UltiTools");
        }
        Scheduler scheduler = coreScheduler;
        scanAndSchedule(null, bean, scheduler, task -> record(scheduler, task));
    }

    /**
     * Cancel every framework-owned scheduled task.
     * <p>
     * Called from {@code PluginManager.close()}, which {@code UltiTools.onDisable()} invokes. A
     * repeating task that is not cancelled here survives a {@code /reload} and a second copy is
     * scheduled on the next enable.
     *
     * @since 6.3.0
     */
    public void cancelAllCore() {
        if (coreScheduler != null) {
            engine.retire(coreScheduler);
            scheduledTasks.remove(coreScheduler);
            coreScheduler = null;
        }
    }

    /**
     * Scan one bean for {@link Scheduled} methods and schedule each valid one, recording each
     * task in its owning bucket as soon as it is created rather than batching them into a list
     * returned at the end.
     * <p>
     * The single implementation behind all three registration entry points, which differ only in
     * which bucket ({@code recorder}) they file the resulting tasks under. Three copies of this
     * body would be three places to keep a signature check, a scheduling rule or a log line in
     * step.
     * <p>
     * <b>#410:</b> before this, tasks were accumulated in a local list and handed to the owning
     * bucket only via {@code created.addAll(...)} in the CALLER, after this method returned. If
     * scheduling a later {@link Scheduled} method threw (e.g. {@code runTaskTimer} throwing
     * because the host plugin became disabled mid-registration), every task already scheduled
     * for earlier methods in this same scan was already a live Bukkit task, but the exception
     * meant this method never returned, so {@code created} never reached any bucket -- {@code
     * cancelAll}/{@code cancelAllExternal}/{@code cancelAllCore} had no record of them and could
     * never cancel them at teardown. Calling {@code recorder} inside the loop, immediately after
     * each task is scheduled, means an exception from a later method can no longer un-record an
     * earlier one: whatever the loop reached before throwing is already exactly where it needs
     * to be for teardown to find it. This also restores the original, pre-three-bucket-split
     * behaviour of recording each task as it was scheduled, one at a time.
     *
     * <b>#531:</b> a config-bound method is handed to {@link #scheduleBound} instead and recorded
     * in {@link #boundTasks} as soon as it is scheduled, by the same #410 rule. Only a module has
     * a config registry to bind against, so a bound method reached with no {@code module} (an
     * external plugin's or a framework-owned bean) is refused.
     *
     * @param module   the owning module, or {@code null} for an external plugin or the framework
     * @param bean     the instance to scan
     * @param scheduler the instance-bound owner to submit to
     * @param recorder invoked once per successfully scheduled task, in declaration order, with
     *                 that task -- files it into this bean's owning bucket immediately
     * @throws PluginModuleException for a config-bound method with no {@code module}, or for a
     *                               binding that cannot be resolved
     * @since 6.3.0
     */
    private void scanAndSchedule(UltiToolsPlugin module, Object bean, Scheduler scheduler, Consumer<TaskHandle> recorder) {
        Class<?> targetClass = getTargetClass(bean.getClass());

        // #532: the unwrapped class and its superclasses up to Object, each overridable method
        // once, as its most derived declaration -- so a @Scheduled method an abstract base service
        // declares is scheduled, and an override is scheduled once with its own annotation (an
        // override without @Scheduled is not scheduled). Spring's ScheduledAnnotationBeanPostProcessor
        // selects over the hierarchy the same way. The three load-time checks below walk the same set.

        for (Method method : ReflectionUtil.getAllMethods(targetClass)) {
            Scheduled scheduled = method.getAnnotation(Scheduled.class);
            if (scheduled == null) {
                continue;
            }

            if (!checkSignatureOrWarn(targetClass, method)) {
                continue;
            }

            if (ConfigBindings.isBound(scheduled)) {
                if (module == null) {
                    throw bindingOutsideModule(targetClass, method);
                }
                scheduleBound(module, bean, targetClass, method, scheduled, scheduler);
                continue;
            }

            method.setAccessible(true);
            final Method targetMethod = method;

            Runnable runnable = () -> {
                try {
                    targetMethod.invoke(bean);
                } catch (Exception e) {
                    Bukkit.getLogger().log(Level.WARNING,
                            String.format("[UltiTools-API] Error executing @Scheduled method '%s.%s'",
                                    targetClass.getSimpleName(), targetMethod.getName()), e);
                }
            };
            TaskContext context = scheduled.async() ? scheduler.async() : scheduler.global();
            TaskHandle task = scheduled.period() <= 0
                    ? context.runLater(Ticks.of(scheduled.delay()), runnable)
                    : context.runRepeating(Ticks.of(scheduled.delay()), Ticks.of(scheduled.period()),
                            ignored -> runnable.run());

            // Record in the owning bucket NOW, before touching anything else -- an exception
            // from a LATER @Scheduled method's own scheduling call must not be able to un-record
            // this already-live task (#410).
            recorder.accept(task);

            // INFO, not FINE. Bukkit's default logger configuration does not print FINE, which
            // made "registered but not firing" indistinguishable from "never registered" from
            // outside the JVM -- diagnosing #384 and #382 both required attaching a bytecode
            // probe to establish something this line already knew. There are 16 @Scheduled
            // methods across the whole ecosystem, so this is a bounded amount of startup output.
            Bukkit.getLogger().log(Level.INFO,
                    String.format("[UltiTools-API] Registered @Scheduled task: %s.%s (delay=%d, period=%d, async=%s)",
                            targetClass.getSimpleName(), method.getName(),
                            scheduled.delay(), scheduled.period(), scheduled.async()));
        }
    }

    /**
     * Cancel all scheduled tasks for a plugin.
     *
     * @param plugin the plugin to cancel tasks for
     */
    public void cancelAll(UltiToolsPlugin plugin) {
        cancelAll((Object) plugin);
    }

    void cancelAll(Object ownerToken) {
        try {
            retire(ownerToken);
        } finally {
            if (ownerToken instanceof ExternalPluginAdapter adapter) {
                removeExternalOwner(adapter.getPluginName(), ownerToken);
            }
        }
    }

    private void removeExternalOwner(String name, Object ownerToken) {
        externalOwners.computeIfPresent(name, (ignored, current) -> current == ownerToken ? null : current); // NOPMD - Identity key.
    }

    private void retire(Object ownerToken) {
        // Mark the lifetime closed before completing tasks: their continuations can re-enter schedulerFor.
        if (!wasRetired(ownerToken)) {
            retiredHosts.add(new WeakReference<>(ownerToken));
        }
        Scheduler scheduler = hostSchedulers.remove(ownerToken);
        if (scheduler != null) {
            engine.retire(scheduler);
            scheduledTasks.remove(scheduler);
        }
        List<BoundTask> bound = boundTasks.remove(ownerToken);
        if (bound != null) {
            bound.forEach(handle -> handle.asyncRuns.clear());
        }
    }

    /**
     * Schedules one config-bound {@link Scheduled} method from its resolved binding and records
     * its handle in {@link #boundTasks} immediately (#410).
     *
     * @throws PluginModuleException           if the binding cannot be resolved
     * @throws com.ultikits.ultitools.exceptions.ConfigurationException if a bound value is out of range
     */
    private void scheduleBound(UltiToolsPlugin module, Object bean, Class<?> targetClass, Method method,
                               Scheduled scheduled, Scheduler scheduler) {
        BoundTask handle = BoundTask.resolveAtLoad(module, bean, targetClass, method, scheduled);
        method.setAccessible(true);
        handle.scheduler = scheduler;
        handle.armTick = Bukkit.getCurrentTick();
        handle.task = arm(handle, handle.delayTicks);
        boundTasks.computeIfAbsent(module, k -> new ArrayList<>()).add(handle);

        StringBuilder keys = new StringBuilder();
        if (handle.periodSource != null) {
            keys.append(", periodKey=").append(handle.periodSource.key).append('=')
                    .append(handle.periodTicks / ConfigBindings.TICKS_PER_SECOND).append('s');
        }
        if (handle.delaySource != null) {
            keys.append(", delayKey=").append(handle.delaySource.key).append('=')
                    .append(handle.delayTicks / ConfigBindings.TICKS_PER_SECOND).append('s');
        }
        Bukkit.getLogger().log(Level.INFO,
                String.format("[UltiTools-API] Registered config-bound @Scheduled task: %s (delay=%d, period=%d, "
                                + "async=%s, config=%s%s)",
                        handle.owner, handle.delayTicks, handle.periodTicks, scheduled.async(),
                        scheduled.config().getSimpleName(), keys));
    }

    /**
     * Schedules {@code handle}'s method with its current timing, first running after
     * {@code firstDelay} ticks. The trigger always runs on the main thread, where the reload step also
     * runs. An async binding records that observed fire before handing only its method body to an
     * async worker, one heartbeat later (#535).
     */
    private TaskHandle arm(BoundTask handle, long firstDelay) {
        Runnable runnable = () -> {
            handle.lastFireTick = Bukkit.getCurrentTick();
            handle.hasRun = true;
            if (handle.scheduled.async()) {
                dispatchAsync(handle);
            } else {
                invokeBound(handle);
            }
        };
        TaskContext context = handle.scheduler.global();
        if (handle.periodTicks <= 0) {
            return context.runLater(Ticks.of(firstDelay), runnable);
        }
        return context.runRepeating(Ticks.of(firstDelay), Ticks.of(handle.periodTicks), ignored -> runnable.run());
    }

    /** Dispatches a due body without letting worker start/completion change the trigger's phase. */
    private void dispatchAsync(BoundTask handle) {
        TaskHandle worker = handle.scheduler.async().runLater(Ticks.TICK, () -> invokeBound(handle));
        handle.asyncRuns.add(worker);
        // Register after insertion: an already finished worker immediately removes itself as well.
        worker.completion().whenComplete((value, failure) -> handle.asyncRuns.remove(worker));
    }

    private static void invokeBound(BoundTask handle) {
        try {
            handle.method.invoke(handle.bean);
        } catch (Exception e) {
            Bukkit.getLogger().log(Level.WARNING,
                    String.format("[UltiTools-API] Error executing @Scheduled method '%s'", handle.owner), e);
        }
    }

    /**
     * Applies {@code plugin}'s reloaded configuration to its config-bound {@link Scheduled}
     * tasks. Called by {@code UltiToolsPlugin.reloadSelf()}, through
     * {@code PluginManager.applyReloadedConfigBindings}, only after the configuration reload
     * succeeded.
     * <p>
     * For each bound task whose bound value changed:
     * <ul>
     *   <li>it has run before: the next run is <b>last run + new period</b>, or the next tick if
     *       that moment has already passed;</li>
     *   <li>it has not run yet: the first run is <b>arm tick + new delay</b>, or the next tick if
     *       that moment has already passed.</li>
     * </ul>
     * So a reload never runs a task early and never postpones it by restarting its clock -- a
     * 30-minute interest payment is neither paid on reload nor pushed back by repeated reloads. A
     * task whose bound values did not change is left alone. A bound value that is now out of range
     * ({@code < 1} second, {@code null}, or too large) is not applied: the running value is kept
     * and one WARNING names the module, the key, the rejected value and the value kept.
     * <p>
     * <b>Where "the last run" comes from.</b> Every bound task's trigger is sync, and its last fire
     * is observed at the moment the trigger starts -- the same thread this step runs on, so the
     * two cannot race. For an async binding, worker start and completion do not affect this stamp.
     * Reload cancels only the trigger, leaving already-dispatched work alone (#535). No server
     * dispatch time or boot-time scheduler clock is predicted.
     * <p>
     * Must run on the main thread, where {@link TaskManager}'s collections live; from any other
     * thread it throws before reading them ({@code PluginManager} checks first and logs instead).
     *
     * @param plugin the module whose configuration was just reloaded
     * @since 6.3.0
     */
    public void rescheduleBound(UltiToolsPlugin plugin) {
        rescheduleBound(plugin, new ReloadReport());
    }

    /**
     * {@link #rescheduleBound(UltiToolsPlugin)}, also recording in {@code report} one partial reason
     * per bound value kept in place of a refused one (#595), so the module's reload is not reported
     * as complete while a task kept its old timing.
     *
     * @param plugin the module whose configuration was just reloaded
     * @param report the module's reload report
     * @since 6.3.0
     */
    public void rescheduleBound(UltiToolsPlugin plugin, ReloadReport report) {
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("TaskManager.rescheduleBound must run on the main thread, where the "
                    + "task registry lives; it was called from '" + Thread.currentThread().getName() + "'");
        }
        List<BoundTask> handles = boundTasks.get(plugin);
        if (handles == null || handles.isEmpty()) {
            return;
        }
        for (BoundTask handle : handles) {
            rescheduleOne(plugin, handle, report);
        }
    }

    private void rescheduleOne(UltiToolsPlugin plugin, BoundTask handle, ReloadReport report) {
        Set<String> warnedKeys = new TreeSet<>();
        long newPeriodTicks = reloadedTicks(plugin, handle, handle.periodSource, handle.periodTicks, warnedKeys, report);
        long newDelayTicks = reloadedTicks(plugin, handle, handle.delaySource, handle.delayTicks, warnedKeys, report);
        if (newPeriodTicks == handle.periodTicks && newDelayTicks == handle.delayTicks) {
            return;
        }
        handle.periodTicks = newPeriodTicks;
        handle.delayTicks = newDelayTicks;

        int lastRun = handle.lastFireTick;
        boolean hasRun = handle.hasRun;
        if (hasRun && newPeriodTicks <= 0) {
            Bukkit.getLogger().log(Level.INFO, String.format(
                    "[UltiTools-API] %s: config-bound @Scheduled task %s already ran once; its new delay=%d "
                            + "has nothing to reschedule", plugin.getPluginName(), handle.owner, newDelayTicks));
            return;
        }
        int now = Bukkit.getCurrentTick();
        // Elapsed ticks are measured with int subtraction, which stays correct across the signed
        // wraparound of Bukkit's tick counter (Codex round 7 on #536). It is exact because every
        // interval of a bound task -- bound or literal -- is at most ConfigBindings.MAX_TICKS, below
        // Integer.MAX_VALUE, and the elapsed time never exceeds the interval it is measured against
        // (checked at load: ConfigBindings.checkShape, Codex round 10).
        long elapsed = hasRun ? now - lastRun : now - handle.armTick;
        long firstDelay = Math.max(1L, (hasRun ? newPeriodTicks : newDelayTicks) - elapsed);

        handle.task.cancel();
        handle.task = arm(handle, firstDelay);
        Bukkit.getLogger().log(Level.INFO, String.format(
                "[UltiTools-API] %s: rescheduled config-bound @Scheduled task %s after reload "
                        + "(delay=%d, period=%d, async=%s); next run in %d ticks",
                plugin.getPluginName(), handle.owner, newDelayTicks, newPeriodTicks,
                handle.scheduled.async(), firstDelay));
    }

    /**
     * @return the reloaded value of {@code source} in ticks, or {@code currentTicks} if it is
     *         unbound or its new value is out of range (then warned and reported once per key)
     */
    private static long reloadedTicks(UltiToolsPlugin plugin, BoundTask handle, ConfigBindings.Source source,
                                      long currentTicks, Set<String> warnedKeys, ReloadReport report) {
        if (source == null) {
            return currentTicks;
        }
        if (source.lastReloadFailed()) {
            if (warnedKeys.add(source.key)) {
                Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + ConfigBindings.reloadReason(
                        CONFIG_BINDING_SCHEDULED_NOT_VALIDATED_WARNING,
                        Arg.string("module", String.valueOf(plugin.getPluginName())), Arg.string("task", handle.owner),
                        Arg.string("config", source.configName()), Arg.string("config_key", source.key),
                        Arg.string("file", String.valueOf(source.entity.getConfigFilePath())),
                        Arg.number("seconds", currentTicks / ConfigBindings.TICKS_PER_SECOND)));
                report.partial(ConfigBindings.reloadReason(CONFIG_BINDING_SCHEDULED_NOT_VALIDATED,
                        Arg.string("task", handle.owner), Arg.string("file", String.valueOf(source.entity.getConfigFilePath())),
                        Arg.string("config", source.configName()), Arg.string("config_key", source.key),
                        Arg.number("seconds", currentTicks / ConfigBindings.TICKS_PER_SECOND)));
            }
            return currentTicks;
        }
        Long seconds = source.readSeconds();
        if (ConfigBindings.isValidTimerSeconds(seconds)) {
            return seconds * ConfigBindings.TICKS_PER_SECOND;
        }
        if (warnedKeys.add(source.key)) {
            Text rule = Text.of(CONFIG_BINDING_TIMER_RULE, Arg.number("max", ConfigBindings.MAX_TICK_SECONDS));
            Bukkit.getLogger().log(Level.WARNING, "[UltiTools-API] " + ConfigBindings.reloadReason(
                    CONFIG_BINDING_SCHEDULED_INVALID_WARNING,
                    Arg.string("module", String.valueOf(plugin.getPluginName())), Arg.string("task", handle.owner),
                    Arg.string("config", source.configName()), Arg.string("config_key", source.key),
                    Arg.string("value", String.valueOf(seconds)), Arg.text("rule", rule),
                    Arg.number("seconds", currentTicks / ConfigBindings.TICKS_PER_SECOND)));
            report.partial(ConfigBindings.reloadReason(CONFIG_BINDING_SCHEDULED_KEPT,
                    Arg.string("task", handle.owner), Arg.string("config", source.configName()),
                    Arg.string("config_key", source.key), Arg.string("value", String.valueOf(seconds)),
                    Arg.text("rule", rule), Arg.number("seconds", currentTicks / ConfigBindings.TICKS_PER_SECOND)));
        }
        return currentTicks;
    }

    /**
     * Load-time check of every config-bound {@link Scheduled} method on {@code bean}, over exactly
     * the methods {@link #scanAndSchedule} would schedule. Used by {@code PluginManager} before any
     * Bukkit side effect, so an invalid binding refuses the one module (#531).
     *
     * @param module the module being assembled
     * @param bean   one of its container singletons
     * @throws PluginModuleException           if a binding cannot be resolved
     * @throws com.ultikits.ultitools.exceptions.ConfigurationException if a bound value is out of range
     * @since 6.3.0
     */
    static void validateConfigBindings(UltiToolsPlugin module, Object bean) {
        Class<?> targetClass = ProxyFactory.unwrap(bean.getClass());
        for (Method method : ReflectionUtil.getAllMethods(targetClass)) {
            Scheduled scheduled = method.getAnnotation(Scheduled.class);
            if (scheduled != null && isSchedulableSignature(method) && ConfigBindings.isBound(scheduled)) {
                BoundTask.resolveAtLoad(module, bean, targetClass, method, scheduled);
            }
        }
    }

    /**
     * @param bean a container singleton
     * @return {@code Class.method} of the first config-bound {@link Scheduled} method that
     *         {@link #scanAndSchedule} would schedule, or {@code null}
     * @since 6.3.0
     */
    static String firstBoundMethod(Object bean) {
        Class<?> targetClass = ProxyFactory.unwrap(bean.getClass());
        for (Method method : ReflectionUtil.getAllMethods(targetClass)) {
            Scheduled scheduled = method.getAnnotation(Scheduled.class);
            if (scheduled != null && isSchedulableSignature(method) && ConfigBindings.isBound(scheduled)) {
                return targetClass.getSimpleName() + "." + method.getName();
            }
        }
        return null;
    }

    /**
     * Refuses any config-bound {@link Scheduled} method on {@code bean} -- for a container with no
     * module config registry (an external plugin's).
     *
     * @param bean one of the container's singletons
     * @throws PluginModuleException naming the first bound method found
     * @since 6.3.0
     */
    static void refuseConfigBindings(Object bean) {
        Class<?> targetClass = ProxyFactory.unwrap(bean.getClass());
        for (Method method : ReflectionUtil.getAllMethods(targetClass)) {
            Scheduled scheduled = method.getAnnotation(Scheduled.class);
            if (scheduled != null && isSchedulableSignature(method) && ConfigBindings.isBound(scheduled)) {
                throw bindingOutsideModule(targetClass, method);
            }
        }
    }

    /**
     * The two signature rules {@link #scanAndSchedule} skips a method for, each logging the same
     * WARNING it always has.
     *
     * @return {@code true} if {@code method} takes no parameters and returns void
     */
    private static boolean checkSignatureOrWarn(Class<?> targetClass, Method method) {
        if (method.getParameterCount() != 0) {
            Bukkit.getLogger().log(Level.WARNING,
                    String.format("[UltiTools-API] @Scheduled method '%s.%s' must have no parameters. Skipping.",
                            targetClass.getSimpleName(), method.getName()));
            return false;
        }
        if (method.getReturnType() != void.class && method.getReturnType() != Void.class) {
            Bukkit.getLogger().log(Level.WARNING,
                    String.format("[UltiTools-API] @Scheduled method '%s.%s' must return void. Skipping.",
                            targetClass.getSimpleName(), method.getName()));
            return false;
        }
        return true;
    }

    /** The two signature rules {@link #scanAndSchedule} skips a method for, without its logging. */
    private static boolean isSchedulableSignature(Method method) {
        return method.getParameterCount() == 0
                && (method.getReturnType() == void.class || method.getReturnType() == Void.class);
    }

    private static PluginModuleException bindingOutsideModule(Class<?> targetClass, Method method) {
        return new PluginModuleException(ErrorCode.CONFIG_ERROR, String.format(
                "Invalid config binding on %s.%s: a config-bound @Scheduled is supported only in an UltiTools "
                        + "module; external plugins and framework-owned objects have no module config registry",
                targetClass.getSimpleName(), method.getName()));
    }

    /**
     * Per-method record of one config-bound {@link Scheduled} task: what to invoke, where its
     * bound values come from, its current timing in ticks, when it was armed and last ran, and
     * its current global-context trigger. Timing is mutated only on the main thread. Async workers
     * access only immutable invocation fields and the concurrent outstanding-work set.
     */
    static final class BoundTask {
        final Object bean;
        final Method method;
        final Scheduled scheduled;
        final String owner;
        final ConfigBindings.Source periodSource;
        final ConfigBindings.Source delaySource;
        /** Outstanding async bodies, removed on completion and cancelled on module unload. */
        final Set<TaskHandle> asyncRuns = ConcurrentHashMap.newKeySet();
        long periodTicks;
        long delayTicks;
        /** Tick the task was first armed at load; the anchor for "arm tick + new delay". */
        int armTick;
        /**
         * Whether the task has run at least once. Kept apart from {@link #lastFireTick} because
         * every {@code int} is a real tick -- {@code Integer.MIN_VALUE} included, right after the
         * counter wraps -- so no tick value can double as "never ran" (Codex round 8 on #536).
         */
        boolean hasRun;
        /** Observed start of the last run, stamped on the main thread; meaningful only when {@link #hasRun}. */
        int lastFireTick;
        TaskHandle task;
        Scheduler scheduler;

        private BoundTask(Object bean, Method method, Scheduled scheduled, String owner,
                          ConfigBindings.Source periodSource, ConfigBindings.Source delaySource,
                          long periodTicks, long delayTicks) {
            this.bean = bean;
            this.method = method;
            this.scheduled = scheduled;
            this.owner = owner;
            this.periodSource = periodSource;
            this.delaySource = delaySource;
            this.periodTicks = periodTicks;
            this.delayTicks = delayTicks;
        }

        /**
         * Resolves and range-checks a bound method at load. An unbound element keeps its literal.
         */
        static BoundTask resolveAtLoad(UltiToolsPlugin module, Object bean, Class<?> targetClass, Method method,
                                       Scheduled scheduled) {
            String owner = targetClass.getSimpleName() + "." + method.getName();
            ConfigBindings.checkShape(owner, scheduled);
            ConfigBindings.Source period = scheduled.periodKey().isEmpty() ? null
                    : ConfigBindings.resolve(module, owner, scheduled.config(), scheduled.periodKey());
            ConfigBindings.Source delay = scheduled.delayKey().isEmpty() ? null
                    : ConfigBindings.resolve(module, owner, scheduled.config(), scheduled.delayKey());
            long periodTicks = period == null ? scheduled.period() : ticksAtLoad(module, owner, period);
            long delayTicks = delay == null ? scheduled.delay() : ticksAtLoad(module, owner, delay);
            return new BoundTask(bean, method, scheduled, owner, period, delay, periodTicks, delayTicks);
        }

        private static long ticksAtLoad(UltiToolsPlugin module, String owner, ConfigBindings.Source source) {
            Long seconds = source.readSeconds();
            if (!ConfigBindings.isValidTimerSeconds(seconds)) {
                throw ConfigBindings.invalidValueAtLoad(module, owner, source, seconds, ConfigBindings.TIMER_RULE);
            }
            source.enforceOnPanelWrites(ConfigBindings.TIMER_RULE, ConfigBindings::isValidTimerSeconds);
            return seconds * ConfigBindings.TICKS_PER_SECOND;
        }
    }


    /**
     * Get the original class, unwrapping proxies generated by {@link ProxyFactory}.
     * <p>
     * Delegates entirely to {@link ProxyFactory#unwrap(Class)} - proxy identity is owned by that
     * class, not derived here. A proxy of a proxy already carries a {@link ProxyOf} marker naming
     * the original target, so this needs no hierarchy walk and no {@code Object.class} fallback:
     * {@code unwrap} returns a non-proxy argument unchanged, which is the same answer the removed
     * fallback was approximating for the common case.
     */
    private Class<?> getTargetClass(Class<?> clazz) {
        return ProxyFactory.unwrap(clazz);
    }

    /**
     * Scan a bean for {@link Scheduled} methods and register them for an external plugin.
     * Tasks registered without an active connection are retired when a same-name plugin
     * begins connecting, even if that connection later fails.
     *
     * @param pluginName the name used to find the current external connection
     * @param bean       the bean instance to scan
     * @throws RejectedExecutionException if the current connection's scheduler has been retired
     * @since 6.2.2
     */
    public void registerScheduledMethodsExternal(String pluginName, Object bean) {
        Object ownerToken = externalOwners.computeIfAbsent(pluginName, ignored -> new Object());
        registerScheduledMethods(ownerToken, pluginName, bean);
    }

    /**
     * Cancel all scheduled tasks for an external plugin.
     * For a live connection this also retires the injected scheduler; further registrations by
     * name are rejected until that connection ends.
     *
     * @param pluginName the external plugin name
     * @since 6.2.2
     */
    public void cancelAllExternal(String pluginName) {
        Object ownerToken = externalOwners.get(pluginName);
        if (ownerToken != null) {
            if (!(ownerToken instanceof ExternalPluginAdapter)) {
                externalOwners.remove(pluginName);
            }
            retire(ownerToken);
        }
    }

    /**
     * Get the number of registered tasks for a plugin (for testing).
     */
    int getTaskCount(UltiToolsPlugin plugin) {
        List<BoundTask> bound = boundTasks.get(plugin);
        return taskCount(hostSchedulers.get(plugin)) + (bound == null ? 0 : bound.size());
    }

    /**
     * Get the number of registered framework-owned tasks (for testing).
     *
     * @since 6.3.0
     */
    int getCoreTaskCount() {
        return taskCount(coreScheduler);
    }

    /**
     * Get the number of registered tasks for an external plugin (for testing).
     */
    int getExternalTaskCount(String pluginName) {
        return taskCount(hostSchedulers.get(externalOwners.get(pluginName)));
    }

    private int taskCount(Scheduler scheduler) {
        List<TaskHandle> tasks = scheduledTasks.get(scheduler);
        return tasks == null ? 0 : tasks.size();
    }
}
