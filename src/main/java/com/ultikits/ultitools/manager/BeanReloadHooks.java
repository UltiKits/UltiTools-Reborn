package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.RELOAD_HOOK_FAILED;

import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.annotations.OnConfigChange;
import com.ultikits.ultitools.annotations.OnReload;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.jetbrains.annotations.ApiStatus;

/**
 * Runs the {@link OnReload} and {@link OnConfigChange} methods of one host's beans.
 * <p>
 * The methods are looked up on the container's live singletons at each run. Nothing is registered or cached, so
 * there is nothing to release when a host is unloaded or replaced.
 */
@ApiStatus.Internal
public final class BeanReloadHooks {
    private static final Logger LOGGER = Logger.getLogger(BeanReloadHooks.class.getName());
    /** The reload running on this thread, if any. */
    private static final ThreadLocal<ActiveReload> ACTIVE = new ThreadLocal<>();
    /** The hook calls on this thread's stack, innermost first. */
    private static final ThreadLocal<Deque<Call>> RUNNING = ThreadLocal.withInitial(ArrayDeque::new);

    private record Call(Object bean, Method method) { }

    /** A reload that collects failures in one report, and the configurations reloaded until its config hooks run. */
    private static final class ActiveReload {
        private final Object ownerKey;
        private final ReloadReport report;
        private final Set<Class<?>> reloaded = new HashSet<>();
        private boolean deferring = true;

        private ActiveReload(Object ownerKey, ReloadReport report) {
            this.ownerKey = ownerKey;
            this.report = report;
        }
    }

    /** An operation that reloads configurations. */
    @FunctionalInterface
    public interface ConfigReload<E extends Exception> {
        void run() throws E;
    }

    private BeanReloadHooks() {
        // Static dispatch.
    }

    /** Refuses a host with a bean that declares a hook the framework could not call. */
    static void validate(Object ownerKey, Collection<Object> beans) {
        for (Object bean : beans) {
            if (!isMainClass(ownerKey, bean)) {
                validate(bean);
            }
        }
    }

    /** A module's main class is one of its container's singletons, but it is not a bean that hooks run on. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // The owner token is the main-class instance itself.
    private static boolean isMainClass(Object ownerKey, Object bean) {
        return bean == ownerKey;
    }

    static void validate(Object bean) {
        for (Method method : hooks(bean, OnReload.class)) {
            requireReloadHook(method);
        }
        for (Method method : hooks(bean, OnConfigChange.class)) {
            requireConfigHook(method);
        }
    }

    /** The enclosing host reload will log the configuration report for this owner. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Owner tokens are compared by identity.
    static boolean isDeferringFor(ConfigOwner owner) {
        ActiveReload active = ACTIVE.get();
        return active != null && active.deferring && active.ownerKey == owner.key();
    }

    /** Called by a configuration after a successful reload. Runs its hooks now, or leaves them to the enclosing reload. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Owner tokens are compared by identity.
    public static void configReloaded(ConfigOwner owner, AbstractConfigEntity config) {
        ActiveReload active = ACTIVE.get();
        if (active == null || active.ownerKey != owner.key()) {
            runConfigHooks(owner, Set.of(config.getClass()), new ReloadReport());
        } else if (active.deferring) {
            active.reloaded.add(config.getClass());
        } else {
            runConfigHooks(owner, Set.of(config.getClass()), active.report);
        }
    }

    /**
     * Runs {@code reload}, then each config hook of the owner's configurations that it reloaded, once. The hooks also
     * run when {@code reload} throws: the configurations reloaded before the failure already have their new values.
     * Runs {@code afterwards} last, unless {@code reload} threw. A configuration that a hook or {@code afterwards}
     * reloads again runs its hooks at once, and their failures go to the same report.
     */
    public static <E extends Exception> void runDeferringConfigHooks(ConfigOwner owner, ReloadReport report,
            ConfigReload<E> reload, Runnable afterwards) throws E {
        ActiveReload enclosing = ACTIVE.get();
        ActiveReload current = new ActiveReload(owner.key(), report);
        ACTIVE.set(current);
        try {
            try {
                reload.run();
            } finally {
                current.deferring = false;
                runConfigHooks(owner, current.reloaded, report);
            }
            afterwards.run();
        } finally {
            if (enclosing == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(enclosing);
            }
        }
    }

    private static void runConfigHooks(ConfigOwner owner, Set<Class<?>> reloaded, ReloadReport report) {
        if (reloaded.isEmpty()) {
            return;
        }
        run(owner, OnConfigChange.class, report, (bean, method) -> {
            requireConfigHook(method);
            if (watches(method, reloaded)) {
                method.setAccessible(true); // NOPMD - hooks may have any visibility
                method.invoke(bean);
            }
        });
    }

    static void runReloadHooks(ConfigOwner owner, ReloadReport report) {
        run(owner, OnReload.class, report, (bean, method) -> {
            requireReloadHook(method);
            method.setAccessible(true); // NOPMD - hooks may have any visibility
            if (method.getParameterCount() == 0) {
                method.invoke(bean);
            } else {
                method.invoke(bean, report);
            }
        });
    }

    @FunctionalInterface
    private interface HookCall {
        void invoke(Object bean, Method method) throws ReflectiveOperationException;
    }

    private static void run(ConfigOwner owner, Class<? extends Annotation> type, ReloadReport report, HookCall call) {
        SimpleContainer context = HostConfigBindings.contextOf(owner);
        if (context == null) {
            return;
        }
        for (Object bean : context.singletonsInCreationOrder()) {
            if (isMainClass(owner.key(), bean)) {
                continue;
            }
            for (Method method : hooks(bean, type)) {
                if (!isRunning(bean, method)) {
                    runOne(owner, bean, method, report, call);
                }
            }
        }
    }

    /** Whether this thread is inside this very hook, which then reloaded something that would call it again. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // A bean may override equals.
    private static boolean isRunning(Object bean, Method method) {
        return RUNNING.get().stream().anyMatch(call -> call.bean() == bean && call.method().equals(method));
    }

    private static void runOne(ConfigOwner owner, Object bean, Method method, ReloadReport report, HookCall call) {
        Deque<Call> running = RUNNING.get();
        running.push(new Call(bean, method));
        try {
            call.invoke(bean, method);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            // Endless recursion in one hook leaves the stack usable again here, unlike other JVM errors.
            if (cause instanceof VirtualMachineError fatal && !(cause instanceof StackOverflowError)) {
                throw fatal;
            }
            reportFailure(owner, bean, method, cause, report);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            reportFailure(owner, bean, method, failure, report);
        } finally {
            running.pop();
            if (running.isEmpty()) {
                RUNNING.remove();
            }
        }
    }

    private static void reportFailure(ConfigOwner owner, Object bean, Method method, Throwable failure,
            ReloadReport report) {
        String hook = ProxyFactory.unwrap(bean.getClass()).getSimpleName() + "#" + method.getName();
        String detail = Diagnostic.descriptionOf(failure);
        String reason = FrameworkMessages.plain(RELOAD_HOOK_FAILED, Arg.string("hook", hook),
                Arg.string("error", detail == null ? failure.getClass().getName() : detail));
        LOGGER.log(Level.WARNING, failure, () -> owner.name() + ": " + reason);
        if (!report.getPartialReasons().contains(reason)) {
            report.partial(reason);
        }
    }

    private static boolean watches(Method method, Set<Class<?>> reloaded) {
        for (Class<?> watched : method.getAnnotation(OnConfigChange.class).value()) {
            if (reloaded.stream().anyMatch(watched::isAssignableFrom)) {
                return true;
            }
        }
        return false;
    }

    private static List<Method> hooks(Object bean, Class<? extends Annotation> type) {
        return List.of(ReflectionUtil.getMethods(bean.getClass(), method -> method.isAnnotationPresent(type)));
    }

    private static void requireReloadHook(Method method) {
        require(method, OnReload.class, parameters -> parameters.isEmpty()
                || parameters.equals(List.of(ReloadReport.class)), "no parameter or one ReloadReport");
    }

    private static void requireConfigHook(Method method) {
        require(method, OnConfigChange.class, List::isEmpty, "no parameters");
        if (method.getAnnotation(OnConfigChange.class).value().length == 0) {
            throw new PluginModuleException(ErrorCode.INVALID_ARGUMENT, "@OnConfigChange method '" + method.getName()
                    + "' on " + method.getDeclaringClass().getName() + " names no configuration class");
        }
    }

    private static void require(Method method, Class<? extends Annotation> type,
            Predicate<List<Class<?>>> parameters, String allowed) {
        if (Modifier.isStatic(method.getModifiers()) || method.getReturnType() != void.class
                || !parameters.test(List.of(method.getParameterTypes()))) {
            throw new PluginModuleException(ErrorCode.INVALID_ARGUMENT, "@" + type.getSimpleName() + " method '"
                    + method.getName() + "' on " + method.getDeclaringClass().getName()
                    + " must be a non-static void method with " + allowed);
        }
    }
}
