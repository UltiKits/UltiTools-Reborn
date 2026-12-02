package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.ModuleEvent;
import java.lang.reflect.Method;
import java.util.function.Consumer;
import java.util.logging.Level;
import lombok.SneakyThrows;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.ApiStatus;

/** Owns the order of both module and external plugin registration. */
@ApiStatus.Internal
final class HostAssembly {
    enum Step {
        CONTAINER, SELF_BINDINGS, HOST_SERVICES, DISCOVER_ENTITIES, RESERVE_ENTITIES, MESSAGES, AOP,
        REGISTRATION_SCOPE, BEFORE_SCAN, SCAN, AFTER_SCAN, REFRESH, VALIDATION, ACTIVATE,
        TASKS, CACHES, EVENTS, COMMANDS, LISTENERS, PUBLISH
    }

    private final PluginHost host;
    private final SimpleContainer context;
    private final RegistrationLedger ledger = new RegistrationLedger();
    private final RegistrationLedger moduleServices = new RegistrationLedger();
    private final RegistrationLedger afterResources = new RegistrationLedger();
    private final RegistrationLedger lifetime = new RegistrationLedger();
    private final HostRegistrationScope registrationScope;
    private final Consumer<Step> checkpoint;
    private Runnable writeMessageReferences;
    private boolean assembled;

    HostAssembly(PluginHost host, SimpleContainer context) {
        this(host, context, step -> {});
    }

    HostAssembly(PluginHost host, SimpleContainer context, Consumer<Step> checkpoint) {
        this.host = host;
        this.context = context;
        this.checkpoint = checkpoint;
        this.registrationScope = new HostRegistrationScope(host, ledger);
        if (context != null) {
            afterResources.push(context::close);
        }
    }

    void resumeModuleAssembly() {
        var module = (ModuleHost) host;
        lifetime.push(() -> PluginManager.releaseConfigEntities(module.plugin()));
        lifetime.push(() -> host.manager().restoreSupersededRegistrations(module.plugin()));
        lifetime.push(module.plugin()::rollbackMessagePublication);
        host.manager().recordModuleServices(module.plugin(), moduleServices);
        ledger.push(() -> PluginManager.releasePlayerLinkHandler(module.plugin()));
        recordLegacyModuleRegistrations(module);
    }

    boolean attach() {
        assemble();
        return activate();
    }

    boolean isAssembled() { return assembled; }

    @SneakyThrows
    void assemble() {
        try {
            host.prepare(lifetime);
            var framework = UltiTools.getInstance();
            var parent = framework.getDependenceManagers().getContext();
            context.setParent(parent);
            context.setClassLoader(host.classLoader());
            context.setDisplayName(host.name());
            context.registerShutdownHook();
            checkpoint.accept(Step.CONTAINER);
            host.bindSelf(context);
            checkpoint.accept(Step.SELF_BINDINGS);
            host.bindHostServices(context, moduleServices, ledger);
            checkpoint.accept(Step.HOST_SERVICES);
            var source = host.codeSource();
            var scope = host.createDataScope(source);
            checkpoint.accept(Step.DISCOVER_ENTITIES);
            host.manager().reserveEntityOwnership(scope, lifetime);
            host.attachDataScope(scope, lifetime);
            checkpoint.accept(Step.RESERVE_ENTITIES);
            writeMessageReferences = host.publishMessages(context, parent, source, lifetime);
            checkpoint.accept(Step.MESSAGES);
            PluginManager.wireAop(context, scope);
            checkpoint.accept(Step.AOP);
            registrationScope.call(() -> {
                checkpoint.accept(Step.REGISTRATION_SCOPE);
                host.beforeScan(context);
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
            PlayerCacheManager caches = host.manager().getPlayerCacheManager();
            if (caches != null) {
                context.getSingletonValues().forEach(caches::validateBean);
            }
            checkpoint.accept(Step.VALIDATION);
            assembled = true;
        } catch (Exception | Error failure) {
            unwind(failure);
            throw failure;
        }
    }

    private void recordLegacyModuleRegistrations(ModuleHost module) {
        var framework = UltiTools.getInstance();
        var events = framework.getEventBus();
        var responders = framework.getPanelResponderRegistry();
        ledger.push(() -> TabCompletionManager.getInstance().unregisterByOwnerInstance(module.plugin()));
        if (events != null) {
            ledger.push(() -> events.unregisterByOwnerInstance(module.plugin()));
        }
        if (responders != null) {
            ledger.push(() -> responders.unregisterByOwnerInstance(module.plugin()));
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
            host.recordActivationCleanup(moduleServices, afterResources, lifetime);
            host.completeActivation(lifetime);
            checkpoint.accept(Step.ACTIVATE);
            registrationScope.call(() -> {
                registerResources();
                registerBukkit();
                return null;
            });
            host.publishRegistration(registrationScope.releaseExternalCompleters(), ledger);
            checkpoint.accept(Step.PUBLISH);
            if (writeMessageReferences != null) {
                writeMessageReferences.run();
            }
            host.reportAttachment();
            return true;
        } catch (Exception | Error failure) {
            unwind(failure);
            throw failure;
        }
    }

    void registerResources() {
        if (context == null) {
            return;
        }
        var beans = context.getSingletonValues();
        var tasks = host.manager().getTaskManager();
        if (tasks != null) {
            host.recordScheduledCleanup(tasks, ledger);
            for (Object bean : beans) {
                host.registerScheduled(tasks, bean);
            }
        }
        checkpoint.accept(Step.TASKS);
        var caches = host.manager().getPlayerCacheManager();
        if (caches != null) {
            for (Object bean : beans) {
                ledger.push(() -> caches.unregisterBean(bean));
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
        for (Method method : bean.getClass().getMethods()) {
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

    void registerBukkit() {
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
        moduleServices.unwind(failure);
        ledger.unwind(failure);
        afterResources.unwind(failure);
        lifetime.unwind(failure);
    }
}
