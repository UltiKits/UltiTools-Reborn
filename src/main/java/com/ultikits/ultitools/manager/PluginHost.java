package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.AbstractConfigEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ContextEntry;
import com.ultikits.ultitools.annotations.EnableAutoRegister;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.config.ConfigOwner;
import com.ultikits.ultitools.config.convert.ConverterRegistry;
import com.ultikits.ultitools.context.ConditionalRegistrationEvaluator;
import com.ultikits.ultitools.context.MergedAnnotationResolver;
import com.ultikits.ultitools.context.PluginCodeSource;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.text.internal.ModuleTexts;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.function.Consumer;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginBase;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/** A module or an external plugin participating in the same assembly. */
@ApiStatus.Internal
sealed interface PluginHost permits ModuleHost, ExternalHost {
    PluginManager manager();
    String name();
    String version();
    File dataFolder();
    Class<?> sourceType();
    ClassLoader classLoader();
    Object ownerToken();
    String[] scanPackages();
    Class<?>[] additionalEntities();

    default PluginCodeSource codeSource() { return PluginCodeSource.resolve(sourceType()); }

    /** Bind only the host's own class chain and its Plugin or UltiToolsPlugin API, not incidental interfaces. */
    void bindSelf(SimpleContainer context);

    default void recordHostSpecificCleanup(RegistrationLedger ledger) {
        // Only modules own conditional registration decisions and player-link handlers.
    }
    default void prepare(RegistrationLedger lifetime, RegistrationLedger activation) {
        // Only modules can replace an already loaded copy.
    }
    DataScope createDataScope(PluginCodeSource source);
    void attachDataScope(DataScope scope, RegistrationLedger lifetime);
    Runnable publishMessages(SimpleContainer context, SimpleContainer parent, PluginCodeSource source,
            RegistrationLedger lifetime);
    void beforeScan(SimpleContainer context, PluginCodeSource source, RegistrationLedger lifetime);
    void scan(SimpleContainer context, PluginCodeSource source);
    void afterScan(SimpleContainer context, RegistrationLedger ledger);
    void afterRefresh(SimpleContainer context, RegistrationLedger lifetime);
    void validateConfig(SimpleContainer context);
    default boolean activate() throws IOException { return true; }
    default void recordActivationCleanup(RegistrationLedger activation, RegistrationLedger lifetime) {
        // The framework does not run the Bukkit plugin's disable lifecycle.
    }
    void recordRegistryCleanup(RegistrationLedger ledger);
    void recordManualCleanup(SimpleContainer context, RegistrationLedger ledger, RegistrationLedger lifetime);
    default void completeActivation(RegistrationLedger lifetime) {
        // Only modules hand over registrations from an earlier copy.
    }
    void registerScheduled(TaskManager tasks, Object bean);
    void registerEventHandler(EventBus events, Class<? extends ModuleEvent> eventType,
            ModuleEventHandler annotation, Method method, Object bean);
    boolean autoRegisterCommands();
    boolean autoRegisterListeners();
    void registerCommands(CommandManager commands, RegistrationLedger ledger);
    void registerListeners(ListenerManager listeners, RegistrationLedger ledger);
    default void reportResourceRegistration() {
        // The external host reports a successful connection at the end of attachment.
    }
    default void reportAttachment() {
        // The module host keeps its resource-registration log message.
    }
}

@ApiStatus.Internal
final class ModuleHost implements PluginHost {
    private final PluginManager manager;
    private final UltiToolsPlugin plugin;
    private final Class<? extends UltiToolsPlugin> sourceType;
    private final ClassLoader classLoader;
    private boolean nameStillInUse;
    private boolean reportUnsaved = true;
    private List<AbstractConfigEntity> configEntities = List.of();
    private final ModulePermissions permissions = new ModulePermissions();
    private final Object declaredPermissions;
    /** Ends what {@link #prepare} starts. Dropped with the old copy, whose classes it refers to. */
    private Consumer<Boolean> endJsonReplacement;

    ModuleHost(PluginManager manager, UltiToolsPlugin plugin, Class<? extends UltiToolsPlugin> sourceType,
            ClassLoader classLoader) {
        this(manager, plugin, sourceType, classLoader, null);
    }

    /** @param declaredPermissions the descriptor's {@code permissions} value, or null when absent */
    ModuleHost(PluginManager manager, UltiToolsPlugin plugin, Class<? extends UltiToolsPlugin> sourceType,
            ClassLoader classLoader, @Nullable Object declaredPermissions) {
        this.declaredPermissions = declaredPermissions;
        this.manager = manager;
        this.plugin = plugin;
        this.sourceType = sourceType;
        this.classLoader = classLoader;
    }

    UltiToolsPlugin plugin() { return plugin; }

    void configureDetach(boolean sharedName, boolean warnUnsaved) {
        nameStillInUse = sharedName;
        reportUnsaved = warnUnsaved;
    }
    @Override public PluginManager manager() { return manager; }
    @Override public Class<? extends UltiToolsPlugin> sourceType() { return sourceType; }
    @Override public ClassLoader classLoader() { return classLoader; }
    @Override public String name() { return plugin.getPluginName(); }
    @Override public String version() { return plugin.getVersion(); }
    @Override public File dataFolder() { return UltiTools.getInstance().getDataFolder(); }
    @Override public Object ownerToken() { return plugin; }
    @Override public String[] scanPackages() { return manager.getPluginScanPackages(sourceType); }

    @Override
    public Class<?>[] additionalEntities() {
        return PluginManager.additionalModuleEntities(sourceType);
    }

    @Override
    public void prepare(RegistrationLedger lifetime, RegistrationLedger activation) {
        // Assembly callbacks can register before registerSelf. Keep the inverses separate
        // so a failed command release cannot skip listener cleanup.
        var framework = UltiTools.getInstance();
        var listeners = framework.getListenerManager();
        var commands = framework.getCommandManager();
        if (listeners != null) activation.pushForRollback(() -> listeners.unregisterAll(plugin));
        if (commands != null) activation.pushForRollback(() -> commands.unregisterAll(plugin));
        lifetime.push("delist the module", () -> manager.delistModule(plugin));
        lifetime.push("release configuration entities", () -> PluginManager.releaseConfigEntities(plugin));
        var endReplacement = manager.moduleRegistration().beginJsonReplacement(manager, plugin);
        lifetime.pushForRollback(() -> endReplacement.accept(false));
        endJsonReplacement = endReplacement;
        lifetime.pushForRollback(() -> manager.restoreSupersededRegistrations(plugin));
        manager.releaseSupersededRegistrations(plugin);
    }

    @Override
    public void bindSelf(SimpleContainer context) {
        context.registerType(UltiToolsPlugin.class, plugin);
        plugin.setContext(context);
    }

    @Override
    public void recordHostSpecificCleanup(RegistrationLedger ledger) {
        ledger.push("clear conditional registration decisions", () -> ConditionalRegistrationEvaluator.clear(plugin));
        ledger.push("release player-link handler", () -> PluginManager.releasePlayerLinkHandler(plugin));
    }

    @Override
    public DataScope createDataScope(PluginCodeSource source) {
        var discovery = manager.scanPluginEntities(name(), sourceType, source, additionalEntities());
        return new DataScope(name(), dataFolder(), discovery.entities(), discovery.directory());
    }

    @Override
    public void attachDataScope(DataScope scope, RegistrationLedger lifetime) {
        lifetime.push("clear the data scope", () -> plugin.setDataScope(null));
        plugin.setDataScope(scope);
    }

    @Override
    public Runnable publishMessages(SimpleContainer context, SimpleContainer parent, PluginCodeSource source,
            RegistrationLedger lifetime) {
        lifetime.push("withdraw the message catalogue", plugin::rollbackMessagePublication);
        plugin.publishMessageCatalogue();
        return plugin::writeMessageReferences;
    }

    @Override
    public void beforeScan(SimpleContainer context, PluginCodeSource source, RegistrationLedger lifetime) {
        var configManager = UltiTools.getInstance().getConfigManager();
        var configMap = configManager == null ? null : configManager.getAllConfigEntities(plugin);
        configEntities = configMap == null ? List.of() : List.copyOf(configMap.values());
        ConfigManager.extractUnboundConfigs(plugin, configEntities);
        ConfigManager.bindConfigTypes(context, configEntities);
    }

    @Override
    public void scan(SimpleContainer context, PluginCodeSource source) {
        context.scanModuleComponentsFromSource(sourceType, manager.testBoot(), source, scanPackages());
    }

    @Override
    public void afterScan(SimpleContainer context, RegistrationLedger ledger) {
        ConfigManager.bindNamedConfigs(context, configEntities);
        context.getBeanFactory().registerSingleton(sourceType.getSimpleName(), plugin);
        manager.setPluginStaticInstance(sourceType, plugin, ledger);
    }

    @Override
    public void afterRefresh(SimpleContainer context, RegistrationLedger lifetime) {
        ContextEntry entry = sourceType.getAnnotation(ContextEntry.class);
        if (entry == null) {
            return;
        }
        Class<?> type = entry.value();
        try {
            context.getBeanFactory().registerSingleton(type.getSimpleName(), type.getDeclaredConstructor().newInstance());
        } catch (Exception failure) {
            Bukkit.getLogger().log(Level.WARNING, Diagnostic.fromFailure(ErrorCode.BEAN_CONTEXT_ENTRY_CREATION_FAILED,
                    "Module '" + name() + "' could not create @ContextEntry " + type.getName(), failure).render());
        }
        context.getAutowireCapableBeanFactory().autowireBean(plugin);
    }

    @Override public void validateConfig(SimpleContainer context) { PluginManager.validateConfigBindings(plugin, context); }

    @Override
    public boolean activate() throws IOException {
        return plugin.registerSelf();
    }

    @Override
    public void recordActivationCleanup(RegistrationLedger activation, RegistrationLedger lifetime) {
        activation.push("unregister the module", plugin::unregisterSelf);
        lifetime.push("report unsaved configuration", () -> {
            ConfigManager configs = UltiTools.getInstance().getConfigManager();
            if (reportUnsaved && configs != null) {
                configs.saveForShutdown(plugin);
            }
        });
    }

    @Override
    public void recordRegistryCleanup(RegistrationLedger ledger) {
        manager.recordModuleRegistryCleanup(plugin, () -> nameStillInUse, ledger);
    }

    @Override
    public void recordManualCleanup(SimpleContainer context, RegistrationLedger ledger, RegistrationLedger lifetime) {
        lifetime.push("delist the module", () -> manager.delistModule(plugin));
        lifetime.push("release configuration entities", () -> PluginManager.releaseConfigEntities(plugin));
        manager.recordCacheCleanup(context, ledger);
        recordHostSpecificCleanup(ledger);
        recordRegistryCleanup(ledger);
    }

    @Override
    public void completeActivation(RegistrationLedger lifetime) {
        manager.discardSupersededRegistrations(plugin);
        manager.unregisterSupersededVersions(plugin);
        endJsonReplacement.accept(true);
        endJsonReplacement = null;
        manager.listModule(plugin);
        // After registerSelf(), so a module that registers the same nodes in code keeps its own definitions,
        // and after a superseded copy has withdrawn its nodes.
        lifetime.push("unregister permission nodes", permissions::unregister);
        permissions.register(name(), declaredPermissions);
    }

    @Override public void registerScheduled(TaskManager tasks, Object bean) { tasks.registerScheduledMethods(plugin, bean); }

    @Override
    public void registerEventHandler(EventBus events, Class<? extends ModuleEvent> type,
            ModuleEventHandler annotation, Method method, Object bean) {
        events.register(type, annotation.priority(), annotation.ignoreCancelled(), name(), plugin, method, bean);
    }

    @Override
    public boolean autoRegisterCommands() {
        EnableAutoRegister auto = MergedAnnotationResolver.find(sourceType, EnableAutoRegister.class);
        return auto != null && auto.cmdExecutor();
    }

    @Override
    public boolean autoRegisterListeners() {
        EnableAutoRegister auto = MergedAnnotationResolver.find(sourceType, EnableAutoRegister.class);
        return auto != null && auto.eventListener();
    }

    /** Module activation already records unregisterSelf(), which releases commands and listeners. */
    @Override public void registerCommands(CommandManager commands, RegistrationLedger ledger) {
        commands.registerAll(plugin);
    }

    @Override public void registerListeners(ListenerManager listeners, RegistrationLedger ledger) {
        listeners.registerAll(plugin);
    }

    @Override
    public void reportResourceRegistration() {
        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] " + name() + " loaded! Version: " + version() + ".");
    }
}

@ApiStatus.Internal
final class ExternalHost implements PluginHost {
    private final PluginManager manager;
    private final ExternalPluginAdapter adapter;
    private final Class<?>[] additionalEntities;
    private ModuleTexts configTexts;
    private ConfigOwner configOwner;
    private List<AbstractConfigEntity> configEntities = List.of();

    ExternalHost(PluginManager manager, ExternalPluginAdapter adapter, Class<?>[] additionalEntities) {
        this.manager = manager;
        this.adapter = adapter;
        this.additionalEntities = additionalEntities;
    }

    ExternalPluginAdapter adapter() { return adapter; }
    @Override public PluginManager manager() { return manager; }
    @Override public Class<?>[] additionalEntities() { return additionalEntities; }
    @Override public String name() { return adapter.getPluginName(); }
    @Override public String version() { return adapter.getVersion(); }
    @Override public File dataFolder() { return adapter.getDataFolder(); }
    @Override public Class<?> sourceType() { return adapter.getJavaPlugin().getClass(); }
    @Override public ClassLoader classLoader() { return adapter.getPluginClassLoader(); }
    @Override public ExternalPluginAdapter ownerToken() { return adapter; }
    @Override public String[] scanPackages() { return new String[]{adapter.getScanPackage()}; }

    @Override
    public void bindSelf(SimpleContainer context) {
        JavaPlugin plugin = adapter.getJavaPlugin();
        for (Class<?> type = sourceType(); PluginBase.class.isAssignableFrom(type); type = type.getSuperclass()) {
            bindType(context, type, plugin);
        }
        context.registerType(Plugin.class, plugin);
    }

    private static <T> void bindType(SimpleContainer context, Class<T> type, JavaPlugin plugin) {
        context.registerType(type, type.cast(plugin));
    }

    @Override
    public DataScope createDataScope(PluginCodeSource source) {
        return manager.createExternalDataScope(adapter, additionalEntities, classLoader(), source);
    }

    @Override
    public void attachDataScope(DataScope scope, RegistrationLedger lifetime) {
        manager.registerExternalScope(dataFolder(), scope, lifetime);
        lifetime.push("clear the data scope", () -> adapter.setDataScope(null));
        adapter.setDataScope(scope);
    }

    @Override
    public Runnable publishMessages(SimpleContainer context, SimpleContainer parent, PluginCodeSource source,
            RegistrationLedger lifetime) {
        var catalogue = manager.registerExternalMessages(adapter, context, parent, source, lifetime,
                texts -> configTexts = texts);
        return catalogue == null ? null : catalogue::writeReferences;
    }

    @Override
    public void beforeScan(SimpleContainer context, PluginCodeSource source, RegistrationLedger lifetime) {
        var owner = ConfigOwner.forExternal(ownerToken(), configTexts, source);
        configOwner = owner;
        lifetime.push("clear conditional registration decisions", context.bindConditionalConfigOwner(owner));
        var configs = UltiTools.getInstance().getConfigManager();
        if (configs != null && !adapter.getScanPackage().isEmpty()) {
            lifetime.push("release configuration discovery", () -> ConverterRegistry.releaseForOwner(owner));
            lifetime.push("release configuration entities", () -> configs.unregisterAllForOwner(owner));
            lifetime.pushForDetach("report unsaved configuration", () -> configs.reportUnsavedForOwner(owner));
            configEntities = configs.registerAllForOwner(owner, scanPackages(), classLoader());
            ConfigManager.bindConfigTypes(context, configEntities);
        }
    }

    @Override
    public void scan(SimpleContainer context, PluginCodeSource source) {
        String[] packages = scanPackages();
        if (!packages[0].isEmpty()) {
            context.scanExternalComponentsFromSource(source, classLoader(), packages[0]);
        }
    }

    @Override
    public void afterScan(SimpleContainer context, RegistrationLedger ledger) {
        ConfigManager.bindNamedConfigs(context, configEntities);
    }

    @Override
    public void afterRefresh(SimpleContainer context, RegistrationLedger lifetime) {
        lifetime.push("clear the context", () -> adapter.setContext(null));
        adapter.setContext(context);
    }

    @Override public void validateConfig(SimpleContainer context) { PluginManager.validateConfigBindings(configOwner, context); }

    @Override
    public void registerScheduled(TaskManager tasks, Object bean) {
        tasks.registerScheduledMethods(configOwner, bean);
    }

    @Override
    public void registerEventHandler(EventBus events, Class<? extends ModuleEvent> type,
            ModuleEventHandler annotation, Method method, Object bean) {
        events.register(type, annotation.priority(), annotation.ignoreCancelled(), name(), method, bean);
    }

    @Override public boolean autoRegisterCommands() { return true; }
    @Override public boolean autoRegisterListeners() { return true; }
    @Override public void registerCommands(CommandManager commands, RegistrationLedger ledger) {
        recordCommandCleanup(commands, ledger);
        commands.registerAllExternal(adapter);
    }

    @Override public void registerListeners(ListenerManager listeners, RegistrationLedger ledger) {
        recordListenerCleanup(listeners, ledger);
        listeners.registerAllExternal(adapter);
    }

    private void recordCommandCleanup(CommandManager commands, RegistrationLedger ledger) {
        if (commands != null) {
            ledger.push("unregister commands", () -> commands.unregisterExternalOwner(adapter));
        }
    }

    private void recordListenerCleanup(ListenerManager listeners, RegistrationLedger ledger) {
        if (listeners != null) {
            ledger.push("unregister listeners", () -> listeners.unregisterExternalOwner(adapter));
        }
    }

    @Override
    public void recordRegistryCleanup(RegistrationLedger ledger) {
        var framework = UltiTools.getInstance();
        if (framework == null) {
            return;
        }
        var events = framework.getEventBus();
        var responders = framework.getPanelResponderRegistry();
        if (events != null) {
            ledger.pushForDetach("unregister EventBus handlers", () -> events.unregisterByOwnerInstance(adapter));
        }
        if (responders != null) {
            ledger.pushForDetach("unregister panel responders", () -> responders.unregisterAll(name()));
        }
        ledger.push("release player-link handler", () -> PluginManager.releasePlayerLinkHandler(adapter));
    }

    @Override
    public void recordManualCleanup(SimpleContainer context, RegistrationLedger ledger, RegistrationLedger lifetime) {
        lifetime.push("withdraw the message catalogue", adapter::withdrawMessages);
        lifetime.push("clear the context", () -> adapter.setContext(null));
        manager.recordCacheCleanup(context, ledger);
        recordRegistryCleanup(ledger);
        var framework = UltiTools.getInstance();
        if (framework != null) {
            recordCommandCleanup(framework.getCommandManager(), ledger);
            recordListenerCleanup(framework.getListenerManager(), ledger);
        }
    }

    @Override
    public void reportAttachment() {
        Bukkit.getLogger().log(Level.INFO, "[UltiTools-API] External plugin registered: " + name() + " v" + version());
    }
}
