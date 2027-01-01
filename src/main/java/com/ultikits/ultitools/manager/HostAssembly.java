package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Level;
import lombok.SneakyThrows;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** Owns attachment and its inverse for both kinds of host. */
@ApiStatus.Internal
final class HostAssembly {
    enum Step {
        CONTAINER, SELF_BINDINGS, HOST_SERVICES, DISCOVER_ENTITIES, RESERVE_ENTITIES, MESSAGES, AOP,
        REGISTRATION_SCOPE, BEFORE_SCAN, SCAN, AFTER_SCAN, REFRESH, VALIDATION, ACTIVATE,
        TASKS, CACHES, EVENTS, COMMANDS, LISTENERS, PLACEHOLDERS, PUBLISH
    }

    private final PluginHost host;
    private final SimpleContainer context;
    private final RegistrationLedger ledger = new RegistrationLedger();
    private final RegistrationLedger hostServices = new RegistrationLedger();
    private final RegistrationLedger activation = new RegistrationLedger();
    private final RegistrationLedger afterResources = new RegistrationLedger();
    private final RegistrationLedger lifetime = new RegistrationLedger();
    private final HostRegistrationScope registrationScope;
    private final Consumer<Step> checkpoint;
    private Runnable writeMessageReferences;
    private boolean assembled;

    HostAssembly(PluginHost host, SimpleContainer context) {
        this(host, context, step -> { /* No assembly checkpoints outside tests. */ });
    }

    HostAssembly(PluginHost host, SimpleContainer context, Consumer<Step> checkpoint) {
        this.host = host;
        this.context = context;
        this.checkpoint = checkpoint;
        this.registrationScope = new HostRegistrationScope(host, ledger);
        if (context != null) {
            // A separate JVM hook could destroy beans before Paper runs host cleanup.
            afterResources.push("close the container", context::close);
        }
    }

    PluginHost host() {
        return host;
    }

    void recordManualCleanup() {
        host.manager().recordHostServices(host.ownerToken(), hostServices);
        host.recordManualCleanup(context, ledger, lifetime);
        host.recordActivationCleanup(activation, lifetime);
    }

    boolean attach() {
        assemble();
        return activate();
    }

    boolean isAssembled() { return assembled; }

    @SneakyThrows
    void assemble() {
        try (var startup = host instanceof ExternalHost
                ? ConfigManager.beginExternalInitialization(host.ownerToken()) : null) {
            host.prepare(lifetime, activation);
            var framework = UltiTools.getInstance();
            var parent = framework.getDependenceManagers().getContext();
            context.setParent(parent);
            context.setClassLoader(host.classLoader());
            context.setDisplayName(host.name());
            checkpoint.accept(Step.CONTAINER);
            host.bindSelf(context);
            checkpoint.accept(Step.SELF_BINDINGS);
            host.manager().bindHostServices(host.ownerToken(), host.name(), context, hostServices);
            host.recordHostSpecificCleanup(ledger);
            host.recordRegistryCleanup(ledger);
            checkpoint.accept(Step.HOST_SERVICES);
            var source = host.codeSource();
            var ui = host.manager().uiManager;
            if (ui != null) ui.bindImages(host.ownerToken(), host.name(), source, context, framework);
            context.setBeanInstantiationExtensions(
                    BeanInstantiationExtensions.discover(source, host.sourceType().getClassLoader(), host.name()));
            var scope = host.createDataScope(source);
            checkpoint.accept(Step.DISCOVER_ENTITIES);
            host.manager().reserveEntityOwnership(scope, lifetime.forStep("release entity ownership"));
            host.attachDataScope(scope, lifetime);
            checkpoint.accept(Step.RESERVE_ENTITIES);
            writeMessageReferences = host.publishMessages(context, parent, source, lifetime);
            checkpoint.accept(Step.MESSAGES);
            PluginManager.wireAop(context, scope);
            DataStepRunner.run(host, scope, framework.getDataStore());
            PluginManager.openUniqueTables(scope);
            checkpoint.accept(Step.AOP);
            registrationScope.call(() -> {
                checkpoint.accept(Step.REGISTRATION_SCOPE);
                host.beforeScan(context, source, lifetime);
                checkpoint.accept(Step.BEFORE_SCAN);
                host.scan(context, source);
                checkpoint.accept(Step.SCAN);
                host.afterScan(context, lifetime);
                checkpoint.accept(Step.AFTER_SCAN);
                context.refresh();
                host.afterRefresh(context, lifetime);
                checkpoint.accept(Step.REFRESH);
                return null;
            });
            PluginManager.validateCommandExecutorContracts(context);
            host.validateConfig(context);
            BeanReloadHooks.validate(host.ownerToken(), context.getSingletonValues());
            new HostPlaceholders(host, context.getSingletonValues());
            PlayerCacheManager caches = host.manager().getPlayerCacheManager();
            if (caches != null) {
                context.getSingletonValues().forEach(caches::validateBean);
            }
            checkpoint.accept(Step.VALIDATION);
            ConfigManager.commitHostInitialization(host.ownerToken());
            assembled = true;
        } catch (Exception | Error failure) {
            unwind(failure);
            throw failure;
        }
    }

    @SneakyThrows
    boolean activate() {
        try {
            if (!registrationScope.call(host::activate)) {
                var refusal = new IllegalStateException("registerSelf() returned false");
                unwind(refusal);
                if (refusal.getSuppressed().length != 0) {
                    throw refusal;
                }
                return false;
            }
            // Successful modules now own teardown through unregisterSelf(), including manual registrations.
            activation.commit();
            host.recordActivationCleanup(activation, lifetime);
            host.completeActivation(lifetime);
            checkpoint.accept(Step.ACTIVATE);
            registrationScope.call(() -> {
                registerResources();
                registerBukkit();
                return null;
            });
            Runnable releaseCompleters = registrationScope.releaseExternalCompleters();
            if (releaseCompleters != null) {
                ledger.pushForDetach("unregister tab-completion completers", releaseCompleters);
            }
            if (context != null) {
                // Released with the host services, so nobody asks for a value whose player data or tasks are gone.
                new HostPlaceholders(host, context.getSingletonValues()).register(host, hostServices);
            }
            checkpoint.accept(Step.PLACEHOLDERS);
            checkpoint.accept(Step.PUBLISH);
            if (writeMessageReferences != null) {
                writeMessageReferences.run();
            }
            host.reportAttachment();
        } catch (Exception | Error failure) {
            unwind(failure);
            throw failure;
        }
        ledger.commit();
        lifetime.commit();
        host.manager().rememberAssembly(this);
        return true;
    }

    private void registerResources() {
        if (context == null) {
            return;
        }
        var beans = context.getSingletonValues();
        var tasks = host.manager().getTaskManager();
        if (tasks != null) {
            for (Object bean : beans) {
                host.registerScheduled(tasks, bean);
            }
        }
        checkpoint.accept(Step.TASKS);
        var caches = host.manager().getPlayerCacheManager();
        if (caches != null) {
            for (Object bean : beans) {
                ledger.push("unregister player caches", () -> caches.unregisterBean(bean));
                caches.registerBean(bean);
            }
        }
        checkpoint.accept(Step.CACHES);
        EventBus events = UltiTools.getInstance().getEventBus();
        if (events != null) {
            registrationScope.call(() -> {
                for (Object bean : beans) {
                    registerModuleEventHandlers(events, bean);
                }
                return null;
            });
        }
        checkpoint.accept(Step.EVENTS);
        host.reportResourceRegistration();
    }

    private void registerModuleEventHandlers(EventBus events, Object bean) {
        Class<?> type = bean.getClass();
        var declarations = ReflectionUtil.getAllMethods(type);
        if (!(bean instanceof Listener) && MergedAnnotationResolver.isPresent(type, EventListener.class)
                && declarations.stream().anyMatch(method -> method.isAnnotationPresent(EventHandler.class))) {
            Bukkit.getLogger().warning("[UltiTools-API] Invalid @EventListener: " + type.getName()
                    + " in " + host.name() + " must implement org.bukkit.event.Listener");
        }
        Method[] publicMethods = type.getMethods();
        for (Method method : declarations) {
            if (!Modifier.isPublic(method.getModifiers()) && method.isAnnotationPresent(ModuleEventHandler.class)
                    && Arrays.stream(publicMethods).noneMatch(candidate -> candidate.isBridge()
                            && candidate.getName().equals(method.getName())
                            && Arrays.equals(candidate.getParameterTypes(), method.getParameterTypes()))) {
                Bukkit.getLogger().warning("[UltiTools-API] Invalid @ModuleEventHandler: " + method.getDeclaringClass().getName()
                        + "#" + method.getName() + " in " + host.name() + " must be public");
            }
        }
        for (Method method : publicMethods) {
            ModuleEventHandler annotation = method.getAnnotation(ModuleEventHandler.class);
            if (annotation == null) {
                continue;
            }
            var parameters = method.getParameterTypes();
            if (parameters.length != 1 || !ModuleEvent.class.isAssignableFrom(parameters[0])) {
                Bukkit.getLogger().log(Level.WARNING, String.format(
                        "[UltiTools-API] Invalid @ModuleEventHandler: %s#%s — must have exactly 1 ModuleEvent parameter",
                        bean.getClass().getName(), method.getName()));
                continue;
            }
            host.registerEventHandler(events, parameters[0].asSubclass(ModuleEvent.class), annotation, method, bean);
        }
    }

    private void registerBukkit() {
        var framework = UltiTools.getInstance();
        if (host.autoRegisterCommands()) {
            host.registerCommands(framework.getCommandManager(), ledger);
        }
        checkpoint.accept(Step.COMMANDS);
        if (host.autoRegisterListeners()) {
            host.registerListeners(framework.getListenerManager(), ledger);
        }
        checkpoint.accept(Step.LISTENERS);
    }

    /** Release registrations, then destroy beans while their data and messages are still available. */
    private void unwind(Throwable failure) {
        CommandRuntime.withUnloadBudget(() -> {
            unwindSteps(failure);
            return null;
        });
    }

    private void unwindSteps(Throwable failure) {
        // Module callbacks can publish commands as soon as the container is bound.
        if (host instanceof ModuleHost) {
            RegistrationLedger.attempt(failure, this::drainCommands);
        }
        hostServices.unwind(failure);
        ledger.unwind(failure);
        activation.unwind(failure);
        afterResources.unwind(failure);
        lifetime.unwind(failure);
    }

    private void drainCommands() {
        if (context != null) {
            CommandRuntime.awaitAsyncCommands(context.getSingletonValues());
        }
    }

    /** Reports the failed steps and returns only the failure that callers may propagate. */
    @Nullable Throwable detach(String logName) {
        return CommandRuntime.withUnloadBudget(() -> detachSteps(logName));
    }

    @SuppressWarnings("PMD.CompareObjectsWithEquals")
    private @Nullable Throwable detachSteps(String logName) {
        Throwable summary = new IllegalStateException("Host teardown had failures");
        List<String> failedSteps = new ArrayList<>();
        if (RegistrationLedger.attempt(summary, this::drainCommands) != null) {
            failedSteps.add("wait for async commands");
        }
        hostServices.unwind(summary, failedSteps);
        ledger.unwind(summary, failedSteps);
        Throwable hookFailure = activation.unwind(summary, failedSteps);
        Throwable closeFailure = afterResources.unwind(summary, failedSteps);
        lifetime.unwind(summary, failedSteps);

        Throwable[] failures = summary.getSuppressed();
        if (failures.length == 0) {
            return null;
        }
        Throwable primary = host instanceof ExternalHost ? failures[0] : hookFailure != null ? hookFailure : closeFailure;
        if (primary != null) {
            for (Throwable failure : failures) {
                if (failure != primary) {
                    primary.addSuppressed(failure);
                }
            }
        }
        PluginManager.logPluginUnregistrationFailure(logName + " (" + String.join(", ", failedSteps) + ")",
                primary == null ? summary : primary);
        return primary;
    }
}
