package com.ultikits.ultitools.manager;

import static com.ultikits.ultitools.manager.ManagerKeys.*;
import com.ultikits.ultitools.manager.PluginManager.ModuleMessages;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.Text;

import java.lang.reflect.Method;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.ReloadReport;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.command.CommandRuntime;
import com.ultikits.ultitools.abstracts.command.ConfigBoundCooldownState;
import com.ultikits.ultitools.abstracts.command.validation.validators.CooldownValidator;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.aop.ProxyFactory;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.utils.ReflectionUtil;
import org.jetbrains.annotations.Nullable;
import org.bukkit.event.Listener;

final class HostConfigBindings {
    private final BooleanSupplier wrongThread;
    private final Supplier<String> threadName;
    private final Supplier<Logger> logger;
    private final ModuleMessages messages;
    private final ModuleMessages reloadReason;

    HostConfigBindings(BooleanSupplier wrongThread, Supplier<String> threadName, Supplier<Logger> logger,
            ModuleMessages messages, ModuleMessages reloadReason) {
        this.wrongThread = wrongThread;
        this.threadName = threadName;
        this.logger = logger;
        this.messages = messages;
        this.reloadReason = reloadReason;
    }

    void applyReloadedConfigBindings(PluginManager manager, ConfigOwner owner, ReloadReport report) {
        if (wrongThread.getAsBoolean()) {
            logger.get().log(Level.WARNING, new Diagnostic(ErrorCode.CONFIG_OPERATION_WRONG_THREAD,
                    String.format("%s: reload was called off the main thread (%s); config-bound @Scheduled, "
                                    + "@CmdCD and @EnabledBy values were not applied. Run /ul reload from the console or in game.",
                            owner.name(), threadName.get())).render());
            report.partial(reloadReason.render(CONFIG_BINDING_OFF_THREAD));
            return;
        }
        runReloadHalf(owner, "@Scheduled", report, () -> rescheduleBoundTasks(manager, owner, report));
        runReloadHalf(owner, "@CmdCD", report, () -> refreshCooldownBindings(owner, report));
        runReloadHalf(owner, "@EnabledBy", report, () -> refreshSwitches(owner, report));
    }

    private static void refreshSwitches(ConfigOwner owner, ReloadReport report) {
        SimpleContainer context = contextOf(owner);
        if (context != null) {
            for (BaseCommandExecutor executor : baseCommandExecutors(context)) {
                if (CommandRuntime.switchOf(executor) instanceof ConfigSwitch enabled) {
                    enabled.refresh(owner, report);
                }
            }
        }
        ListenerManager listeners = UltiTools.getInstance().getListenerManager();
        if (listeners != null) {
            listeners.refreshSwitches(owner, report);
        }
    }

    private static void rescheduleBoundTasks(PluginManager manager, ConfigOwner owner, ReloadReport report) {
        if (manager.taskManager == null) {
            return;
        }
        if (owner.key() instanceof UltiToolsPlugin module) {
            manager.taskManager.rescheduleBound(module, report);
        } else {
            manager.taskManager.rescheduleBound(owner, report);
        }
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // Per-host isolation barrier -- see applyReloadedConfigBindings.
    private void runReloadHalf(ConfigOwner owner, String what, ReloadReport report, Runnable half) {
        try {
            half.run();
        } catch (RuntimeException e) {
            Diagnostic specific = Diagnostic.findIn(e).orElse(null);
            ErrorCode code = specific == null ? ErrorCode.CONFIG_ERROR : specific.code();
            String detail = specific == null ? Diagnostic.descriptionOf(e) : specific.whatHappened();
            new Diagnostic(code, owner.name() + ": "
                    + messages.render(CONFIG_BINDING_STEP_FAILED, Arg.string("what", String.valueOf(what)),
                            Arg.string("cause", String.valueOf(detail))))
                    .log(logger.get(), Level.WARNING, e);
            String cause = detail == null ? e.getClass().getSimpleName() : detail;
            report.partial(reloadReason.render(CONFIG_BINDING_STEP_FAILED, Arg.string("what", String.valueOf(what)),
                    Arg.string("cause", String.valueOf(cause))));
        }
    }

    /** The host's container, or {@code null} when it has none. */
    static @Nullable SimpleContainer contextOf(ConfigOwner owner) {
        return switch (owner.key()) {
            case UltiToolsPlugin module -> module.getContext();
            case ExternalPluginAdapter adapter -> adapter.getContext();
            default -> null;
        };
    }

    private void refreshCooldownBindings(ConfigOwner owner, ReloadReport report) {
        SimpleContainer context = contextOf(owner);
        if (context == null) {
            return;
        }
        Set<String> reported = new HashSet<>();
        // Only this host's own executors retain binding state, not their shared validators (#531).
        for (BaseCommandExecutor executor : baseCommandExecutors(context)) {
            Map<String, Supplier<Long>> owned = ConfigBoundCooldownState.sources(executor);
            if (owned.isEmpty()) {
                continue;
            }
            Map<String, Integer> running = ConfigBoundCooldownState.seconds(executor);
            Map<String, Integer> next = new HashMap<>();
            for (Map.Entry<String, Supplier<Long>> source : owned.entrySet()) {
                refreshOne(owner, report, source.getKey(), source.getValue(), running.get(source.getKey()), next,
                        reported);
            }
            ConfigBoundCooldownState.setSeconds(executor, next);
        }
    }

    /**
     * Re-reads one bound cooldown into {@code next}: the new value when it is valid, otherwise the
     * running one with one WARNING per binding key -- also when the config's own reload failed.
     */
    private void refreshOne(ConfigOwner owner, ReloadReport report, String bindingKey, Supplier<Long> source,
                                   Integer before, Map<String, Integer> next, Set<String> reported) {
        Long seconds;
        try {
            seconds = source.get();
        } catch (ConfigBindings.ReloadFailedException failed) {
            ErrorCode code = Diagnostic.findIn(failed).map(Diagnostic::code).orElse(ErrorCode.CONFIG_LOAD_FAILED);
            keepRunning(owner, report, bindingKey, before, next, reported, failed.reportReason(), code);
            return;
        }
        if (!ConfigBindings.isValidCooldownSeconds(seconds)) {
            keepRunning(owner, report, bindingKey, before, next, reported,
                    reloadReason.render(CONFIG_BINDING_COOLDOWN_INVALID, Arg.string("value",
                            source instanceof ConfigBindings.ReloadSource bound ? bound.binding().describeValue() : String.valueOf(seconds)),
                            Arg.text("rule", Text.of(CONFIG_BINDING_COOLDOWN_RULE, Arg.number("max", Integer.MAX_VALUE)))),
                    ErrorCode.CONFIG_VALIDATION_FAILED);
            return;
        }
        int value = seconds.intValue();
        next.put(bindingKey, value);
        if (before != null && before != value && reported.add(bindingKey)) {
            logger.get().log(Level.INFO, String.format(
                    "[UltiTools-API] %s: config-bound @CmdCD %s is now %ds (was %ds); cooldowns already running keep "
                            + "their end time", owner.name(), describeBindingKey(bindingKey), value, before));
        }
    }

    void keepRunning(ConfigOwner owner, ReloadReport report, String bindingKey, Integer before,
                                    Map<String, Integer> next, Set<String> reported, String reportWhy, ErrorCode code) {
        if (before != null) {
            next.put(bindingKey, before);
        }
        if (reported.add(bindingKey)) {
            logger.get().log(Level.WARNING, new Diagnostic(code, reloadReason.render(
                    CONFIG_BINDING_COOLDOWN_NOT_UPDATED_WARNING,
                    Arg.string("module", String.valueOf(owner.name())),
                    Arg.string("binding", describeBindingKey(bindingKey)), Arg.string("reason", String.valueOf(reportWhy)),
                    Arg.number("seconds", before == null ? 0 : before))).render());
            // #595: one reason per binding key, like the warning.
            report.partial(reloadReason.render(CONFIG_BINDING_COOLDOWN_KEPT,
                    Arg.string("binding", describeBindingKey(bindingKey)), Arg.string("reason", String.valueOf(reportWhy)),
                    Arg.number("seconds", before == null ? 0 : before)));
        }
    }

    /** Renders {@code com.example.EssentialsConfig#features.wild.cooldown} as {@code EssentialsConfig key 'features.wild.cooldown'}. */
    private static String describeBindingKey(String bindingKey) {
        int hash = bindingKey.indexOf('#');
        String className = bindingKey.substring(0, hash);
        return className.substring(className.lastIndexOf('.') + 1) + " key '" + bindingKey.substring(hash + 1) + "'";
    }

    /**
     * Load-time check of a module's config-bound {@code @Scheduled}, {@code @CmdCD} and
     * {@code @EnabledBy} declarations (#531), run right after {@link PluginHostWiring#validateCommandExecutorContracts} and before
     * any Bukkit side effect, so a refusal is module-granular in exactly the same way.
     * <p>
     * Refuses the module when it uses any binding while declaring a {@code plugin.yml}
     * {@code api-version} below 630; when a binding names a config class not registered exactly
     * once for it, a key that matches no {@code @ConfigEntry} path, a field that is not an
     * {@code int}, {@code long}, {@code Integer}, {@code Long} or {@code Duration}, a key without a config class or a
     * config class without a key, or sets the annotation literal as well as the key; when a bound
     * value is out of range (a period or delay below 1 second or above the ceiling, a cooldown
     * below 0 or above {@link Integer#MAX_VALUE}, or {@code null}); when the bound config's own load
     * did not complete (for example, a failed write-back), so its values were never validated.
     * Resolves every bound {@code @CmdCD} once and, only when every executor resolved, stores its
     * value and load-time source on the executor itself -- its exact owner -- through
     * {@link ConfigBoundCooldownState}; no {@code CooldownValidator} holds any of it.
     *
     * @param plugin        the module being assembled
     * @param pluginContext its just-refreshed container
     * @throws PluginModuleException for a binding that cannot work
     * @throws com.ultikits.ultitools.exceptions.ConfigurationException for an out-of-range value
     */
    static void validateConfigBindings(UltiToolsPlugin plugin, SimpleContainer pluginContext) {
        validateConfigBindings(UltiToolsPlugin.configOwner(plugin), pluginContext);
    }

    static void validateConfigBindings(ConfigOwner owner, SimpleContainer pluginContext) {
        List<BaseCommandExecutor> executors = baseCommandExecutors(pluginContext);
        validateSwitches(owner, pluginContext);
        String firstBinding = firstBinding(pluginContext.getSingletonValues(), executors);
        if (firstBinding == null) {
            return;
        }
        if (owner.key() instanceof UltiToolsPlugin module) {
            ConfigBindings.checkApiVersionFloor(module, firstBinding);
        }
        for (Object bean : pluginContext.getSingletonValues()) {
            TaskManager.validateConfigBindings(owner, bean);
        }
        // Resolve every executor first and publish only when all of them resolved, so a module
        // refused here leaves no state behind anywhere; the state is the executor's own in any
        // case, so it never reaches a validator another executor or module shares.
        Map<BaseCommandExecutor, Map<String, Integer>> resolvedByExecutor = new IdentityHashMap<>();
        Map<BaseCommandExecutor, Map<String, Supplier<Long>>> sourcesByExecutor = new IdentityHashMap<>();
        for (BaseCommandExecutor executor : executors) {
            Map<String, Integer> resolved = new HashMap<>();
            Map<String, Supplier<Long>> sources = new HashMap<>();
            resolveCooldownBindings(owner, executor, resolved, sources);
            resolvedByExecutor.put(executor, resolved);
            sourcesByExecutor.put(executor, sources);
        }
        for (BaseCommandExecutor executor : executors) {
            ConfigBoundCooldownState.setSeconds(executor, resolvedByExecutor.get(executor));
            ConfigBoundCooldownState.setSources(executor, sourcesByExecutor.get(executor));
        }
    }

    /**
     * Load-time check of every {@code @EnabledBy}, which also installs each executor's switch. A listener's
     * switch is only checked here: {@link ListenerManager} resolves it again with the registration it
     * belongs to, so a host refused later leaves nothing behind.
     */
    private static void validateSwitches(ConfigOwner owner, SimpleContainer pluginContext) {
        for (Object bean : pluginContext.getSingletonValues()) {
            String firstUse = TaskManager.firstBoundMethod(bean, ConfigBindings::needsSwitchApi);
            boolean switched = ConfigSwitch.declaredOn(bean) != null && !pluginContext.isTestStandIn(bean);
            if (switched) {
                firstUse = ProxyFactory.unwrap(bean.getClass()).getSimpleName();
            }
            if (firstUse != null && owner.key() instanceof UltiToolsPlugin module) {
                ConfigBindings.checkSwitchApiVersionFloor(module, firstUse);
            }
            if (!switched) {
                continue;
            }
            if (!(bean instanceof BaseCommandExecutor) && !(bean instanceof Listener)) {
                throw new PluginModuleException(ErrorCode.CONFIG_ERROR, "@EnabledBy on " + firstUse
                        + " switches nothing: the class is neither a BaseCommandExecutor nor a Listener");
            }
            ConfigSwitch enabled = ConfigSwitch.of(owner, bean);
            if (bean instanceof BaseCommandExecutor executor) {
                CommandRuntime.bindSwitch(executor, enabled);
            }
        }
    }

    /** @return the first config-bound declaration in the container, for messages, or {@code null} */
    private static String firstBinding(java.util.Collection<Object> beans, List<BaseCommandExecutor> executors) {
        for (Object bean : beans) {
            String bound = TaskManager.firstBoundMethod(bean);
            if (bound != null) {
                return bound;
            }
        }
        for (BaseCommandExecutor executor : executors) {
            for (Map.Entry<String, CmdCD> declared : cooldownDeclarations(executor)) {
                if (ConfigBindings.isBound(declared.getValue())) {
                    return declared.getKey();
                }
            }
        }
        return null;
    }

    private static List<BaseCommandExecutor> baseCommandExecutors(SimpleContainer context) {
        List<BaseCommandExecutor> executors = new ArrayList<>();
        for (String beanName : context.getBeanNamesForType(BaseCommandExecutor.class)) {
            BaseCommandExecutor commandExecutor = context.getBean(beanName, BaseCommandExecutor.class);
            if (commandExecutor != null && !context.isTestStandIn(commandExecutor)) {
                executors.add(commandExecutor);
            }
        }
        return executors;
    }

    /**
     * Every {@code @CmdCD} the executor's validator can meet, each paired with a display owner for
     * messages: the class-level annotation, and for each {@code @CmdMapping} method the annotation
     * {@code CooldownValidator} itself resolves (most-derived-wins), in the same way.
     * <p>
     * A list, not a map keyed by the owner: an owner string is for messages only, and keying by it
     * let one declaration replace another whenever two owners rendered alike -- overloads sharing a
     * name (Codex round 2 on #536), then overloads whose parameter types share a simple name (round
     * 4). With no key there is nothing to collide; a binding key declared twice is resolved once by
     * the callers.
     */
    private static List<Map.Entry<String, CmdCD>> cooldownDeclarations(BaseCommandExecutor executor) {
        Class<?> executorClass = executor.getClass();
        String executorName = ProxyFactory.unwrap(executorClass).getSimpleName();
        List<Map.Entry<String, CmdCD>> declarations = new ArrayList<>();
        CmdCD classLevel = ProxyFactory.unwrap(executorClass).getAnnotation(CmdCD.class);
        if (classLevel != null) {
            declarations.add(new AbstractMap.SimpleImmutableEntry<>(executorName, classLevel));
        }
        for (Method method : ReflectionUtil.getAllMethods(executorClass)) {
            if (!method.isAnnotationPresent(CmdMapping.class)) {
                continue;
            }
            CmdCD resolved = ReflectionUtil.resolveMethodOrClassAnnotation(method, executorClass, CmdCD.class);
            if (resolved != null) {
                declarations.add(new AbstractMap.SimpleImmutableEntry<>(
                        executorName + "." + method.getName() + parameterList(method), resolved));
            }
        }
        return declarations;
    }

    /** {@code (Player, String)} -- simple parameter type names, for a readable message owner. */
    private static String parameterList(Method method) {
        StringBuilder list = new StringBuilder("(");
        Class<?>[] types = method.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            list.append(i == 0 ? "" : ", ").append(types[i].getSimpleName());
        }
        return list.append(')').toString();
    }

    /**
     * Resolves every bound {@code @CmdCD} of {@code executor} once, at load: shape, key, field,
     * and range (an out-of-range value refuses the module).
     *
     * @param resolved receives seconds keyed by {@link CooldownValidator#bindingKey(CmdCD)}
     * @param sources  receives the load-time value source for each binding key
     */
    private static void resolveCooldownBindings(ConfigOwner configOwner, BaseCommandExecutor executor,
                                                Map<String, Integer> resolved, Map<String, Supplier<Long>> sources) {
        for (Map.Entry<String, CmdCD> declared : cooldownDeclarations(executor)) {
            CmdCD cmdCD = declared.getValue();
            if (!ConfigBindings.isBound(cmdCD)) {
                continue;
            }
            String owner = declared.getKey();
            ConfigBindings.checkShape(owner, cmdCD);
            String bindingKey = CooldownValidator.bindingKey(cmdCD);
            if (resolved.containsKey(bindingKey)) {
                continue;
            }
            ConfigBindings.Source source = ConfigBindings.resolve(configOwner, owner, cmdCD.config(), cmdCD.key());
            Long seconds = source.readSeconds();
            if (!ConfigBindings.isValidCooldownSeconds(seconds)) {
                throw ConfigBindings.invalidValueAtLoad(configOwner, owner, source, ConfigBindings.COOLDOWN_RULE);
            }
            source.enforceOnPanelWrites(ConfigBindings.COOLDOWN_RULE, ConfigBindings::isValidCooldownSeconds);
            resolved.put(bindingKey, seconds.intValue());
            sources.put(bindingKey, source.reloadSource());
        }
    }
}
