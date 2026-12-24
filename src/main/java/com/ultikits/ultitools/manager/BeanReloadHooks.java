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
    /** The operation on this thread that runs the config hooks itself once it is done, if any. */
    private static final ThreadLocal<Deferral> DEFERRED = new ThreadLocal<>();

    private record Deferral(Object ownerKey, Set<Class<?>> reloaded) { }

    /** An operation that reloads configurations. */
    @FunctionalInterface
    public interface ConfigReload<E extends Exception> {
        void run() throws E;
    }

    private BeanReloadHooks() {
        // Static dispatch.
    }

    /** Refuses a bean that declares a hook the framework could not call. */
    static void validate(Object bean) {
        for (Method method : hooks(bean, OnReload.class)) {
            requireReloadHook(method);
        }
        for (Method method : hooks(bean, OnConfigChange.class)) {
            requireConfigHook(method);
        }
    }

    /** Called by a configuration after a successful reload. Runs its hooks now, or leaves them to the enclosing reload. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Owner tokens are compared by identity.
    public static void configReloaded(ConfigOwner owner, AbstractConfigEntity config) {
        Deferral deferral = DEFERRED.get();
        if (deferral != null && deferral.ownerKey() == owner.key()) {
            deferral.reloaded().add(config.getClass());
        } else {
            runConfigHooks(owner, Set.of(config.getClass()), new ReloadReport());
        }
    }

    /**
     * Runs {@code reload}, then each config hook of the owner's configurations that it reloaded, once. The hooks also
     * run when {@code reload} throws: the configurations reloaded before the failure already have their new values.
     */
    public static <E extends Exception> void runDeferringConfigHooks(ConfigOwner owner, ReloadReport report,
            ConfigReload<E> reload) throws E {
        Deferral enclosing = DEFERRED.get();
        Deferral current = new Deferral(owner.key(), new HashSet<>());
        DEFERRED.set(current);
        try {
            reload.run();
        } finally {
            if (enclosing == null) {
                DEFERRED.remove();
            } else {
                DEFERRED.set(enclosing);
            }
            runConfigHooks(owner, current.reloaded(), report);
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
            for (Method method : hooks(bean, type)) {
                try {
                    call.invoke(bean, method);
                } catch (InvocationTargetException failure) {
                    if (failure.getCause() instanceof VirtualMachineError fatal) {
                        throw fatal;
                    }
                    reportFailure(owner, bean, method, failure.getCause(), report);
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    reportFailure(owner, bean, method, failure, report);
                }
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
        report.partial(reason);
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
