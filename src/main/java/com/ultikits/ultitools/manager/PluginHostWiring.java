package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.playerdata.PlayerDataService;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.services.Cooldowns;
import com.ultikits.ultitools.services.OwedItems;
import com.ultikits.ultitools.services.PlayerHolds;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.services.RecipeService;
import com.ultikits.ultitools.ui.UiService;

import java.lang.invoke.MethodHandles.Lookup;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.command.CommandExecutor;
import org.jetbrains.annotations.Nullable;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.ExceptionCatch;
import com.ultikits.ultitools.annotations.Transactional;
import com.ultikits.ultitools.annotations.Unique;
import com.ultikits.ultitools.annotations.command.CmdCD;
import com.ultikits.ultitools.annotations.command.CmdMapping;
import com.ultikits.ultitools.aop.AnnotationLookupCache;
import com.ultikits.ultitools.aop.AopAdvisor;
import com.ultikits.ultitools.aop.AopProxyResolver;
import com.ultikits.ultitools.aop.ExceptionInterceptor;
import com.ultikits.ultitools.aop.TransactionInterceptor;
import com.ultikits.ultitools.commands.tabcomplete.TabCompletionManager;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.websocket.PanelResponderRegistry;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;

final class PluginHostWiring {
    private final Supplier<DataStore> dataStoreSupplier;
    private final Supplier<Logger> logger;

    PluginHostWiring(Supplier<DataStore> dataStoreSupplier, Supplier<Logger> logger) {
        this.dataStoreSupplier = dataStoreSupplier;
        this.logger = logger;
    }

    /**
     * Attaches AOP to a plugin container.
     * <p>
     * Must be called before the first bean can be created, including beans created by the component
     * scan: the resolver participates in instantiation and cannot retroactively proxy a bean.
     * <p>
     * {@code @ExceptionCatch} and {@code @Transactional} are both wired in this release, on all
     * three backends. SQLite and MySQL supply the same transaction manager to the
     * interceptor and the host's operators. Resolving the SQLite manager leaves its
     * connection pool unopened until the first database request.
     * The JSON backend is served by the per-plugin JSON transaction manager instead (02-05, D-03),
     * obtained from {@code JsonStore} when {@code getDataSource(DataScope)} throws. As of 6.3.0 it
     * stages each transaction's writes apart from committed data, isolates them with table locks,
     * and commits them atomically and durably through the plugin's journal, so the writes a
     * {@code @Transactional} method makes to several of the plugin's tables commit or roll back
     * as one unit, with the propagation rules of the JDBC backends. One difference is documented:
     * table locks belong to the thread, so a same-thread {@code REQUIRES_NEW} or
     * {@code NOT_SUPPORTED} body does not wait for the locks of its suspended caller, and when it
     * writes a key the caller has staged, the caller's later commit is the value that stays. Only
     * a {@code DataStore} that can supply neither a {@code DataSource} nor its own
     * {@code TransactionManager} still declares {@code @Transactional} unavailable.
     * <p>
     * <b>Scope limit 1 — {@code registerSingleton} objects are never proxied, but no longer
     * silently unprotected.</b> Only beans the container constructs itself (through
     * {@code registerBean} or component scanning) are ever offered to the resolver, because
     * {@link AopProxyResolver#resolve(Class)} only runs on the constructor branch of bean creation.
     * The plugin instance itself, an {@code @ContextEntry} bean (built by hand with reflection),
     * config entities, {@code @Configuration} classes, and the beans their {@code @Bean} methods
     * produce are all registered with {@code registerSingleton} instead, so none of them can ever be
     * proxied: a ByteBuddy proxy is the bean itself in this framework's design, and it cannot be
     * retrofitted onto an object the caller already constructed. Unlike the first three,
     * {@code @Configuration} classes and {@code @Bean} methods are written by application developers rather
     * than the framework. Even with AOP installed before the scan, these preconstructed
     * objects are never proxied because they reach the container through {@code registerSingleton}.
     * <p>
     * As of 6.3.0, {@code registerSingleton} refuses to assemble an instance whose class
     * carries {@code @Transactional} or {@code @ExceptionCatch} — method-level or class-level — for
     * exactly that reason: an annotation that can never take effect must fail the load rather than
     * silently do nothing (D-15). An instance that is already a generated proxy is exempt, since it
     * already honours its own annotations. {@code registerSingleton} fully assembles a new
     * instance (autowires, invokes {@code @PostConstruct}, runs the {@code BeanPostProcessor}
     * chain) regardless of {@link SimpleContainer#refresh()} state (D-14). An instance already
     * managed by this container only gains a name and is not assembled again.
     * See issue #308.
     * <p>
     * <b>Class-level scope.</b> A class-level annotation is a default for the methods the
     * annotated class declares, and for its subclasses. It does not apply to ancestors, so a bean
     * does not extend its own annotation over everything it inherits - in particular not over the
     * framework base classes it extends, where a swallowed exception would become a null that
     * resurfaces as an unrelated failure far from its cause. Inherited methods must be locally
     * redeclared to pick up a subclass's annotation. This is the rule Spring documents for a
     * class-level {@code @Transactional}. A method-level annotation is unaffected: it applies
     * wherever the method is declared.
     * <p>
     * <b>Scope limit 2 - inside that scope, some methods are skipped silently.</b> Two sets.
     * First, methods this proxy cannot both override and reach through {@code super}:
     * {@code private}, {@code static}, {@code final}, package-private ones declared in another
     * package, and the erased half of a generic override that a bridge method shadows. Second,
     * {@code equals(Object)} / {@code hashCode()} / {@code canEqual(Object)}, where swallowing an
     * exception would replace it with a silent wrong answer - Lombok emits all three onto the
     * annotated class itself, so class-level scope does not keep them out. Both skips are silent
     * by deliberate choice and leave no diagnostic. A method-level annotation is skipped only
     * when the proxy cannot reach the method at all, and never quietly: it is named in a
     * startup warning, the way Spring ignores an annotation on a method it cannot advise. The
     * one thing that still fails the load is a final class, which cannot be subclassed at all.
     * <p>
     * <b>Scope limit 3 - interface declarations.</b> Annotations on interface types and
     * methods, including default methods, do not request interception. For beans the
     * container constructs, the resolver warns about interface-only annotations on first
     * resolution, normally at startup or on first use for lazy beans. Prebuilt instances
     * passed to {@code registerSingleton}, including {@code @Bean} results, bypass this check.
     *
     * @param context the plugin container, before refresh
     * @param scope   the identity token minted for the caller, used to resolve that plugin's
     *                {@code DataSource} for the {@code @Transactional} advisor
     */
    void wireAop(SimpleContainer context, DataScope scope) {
        AopProxyResolver resolver = new AopProxyResolver();

        // One AnnotationLookupCache instance per annotation type, shared between the advisor and
        // the interceptor instead of each building its own (D-38). The two still ask different
        // questions of it - the advisor's match collapses own-and-inherited into a single presence
        // check, while the interceptor resolves own-method, then class-level, then
        // inherited-method - only the memoized class-level and inherited-method answers are shared.
        AnnotationLookupCache<ExceptionCatch> exceptionCatchCache =
                new AnnotationLookupCache<>(ExceptionCatch.class);

        // The interceptor resolves @ExceptionCatch(handler = "...") beans from THIS container.
        // Reading a global static holder instead would let the last plugin to initialise
        // overwrite every earlier plugin's handler lookup. See issue #190.
        ExceptionInterceptor exceptionInterceptor =
                new ExceptionInterceptor(Collections.emptyList(), context, exceptionCatchCache);
        resolver.addAdvisor(AopAdvisor.forAnnotation(
                ExceptionCatch.class, exceptionInterceptor, 200, exceptionCatchCache));

        wireTransactional(context, scope, resolver);

        resolver.validateAnnotationCoverage();

        context.setAopProxyResolver(resolver);
    }

    /**
     * Opens every table of this host that declares {@link Unique}. Stored rows that already break the
     * constraint then stop the host while it loads, not when its code first uses the table.
     *
     * @param scope the identity token minted for the host
     */
    @SuppressWarnings("unchecked") // Every data entity uses String ids.
    void openUniqueTables(DataScope scope) {
        for (Class<?> entity : scope.getOwnedEntities()) {
            if (entity.getDeclaredAnnotationsByType(Unique.class).length > 0 && BaseDataEntity.class.isAssignableFrom(entity)) {
                dataStoreSupplier.get().getOperator(scope, (Class<? extends BaseDataEntity<String>>) entity);
            }
        }
    }

    /**
     * Builds and registers the {@code @Transactional} advisor for one plugin container. For a
     * backend whose {@code DataStore} exposes a JDBC {@code DataSource} (SQLite, MySQL), the
     * advisor is bound to a {@link DataSourceTransactionManager} -- resolved via {@link
     * #resolveJdbcTransactionManager}, which for these two shipped backends is the SAME instance
     * the store itself wires onto the {@code DataOperator}s it hands out (02-09, T-02-TAM-11), not
     * an independent second one. For the JSON backend, it is bound to the per-plugin
     * {@code JsonTransactionManager} instead (02-05, D-03), obtained from the store itself, which
     * stages writes per transaction, isolates them with table locks, and commits them atomically
     * and durably through a journal. A {@code DataStore} that can supply neither still declares
     * the annotation unavailable, naming the configured backend.
     *
     * @param context  the plugin container, before refresh
     * @param scope    the identity token used to resolve the plugin's {@code DataSource}
     * @param resolver the resolver {@code wireAop} is assembling
     */
    private void wireTransactional(SimpleContainer context, DataScope scope, AopProxyResolver resolver) {
        DataStore dataStore = dataStoreSupplier.get();
        JdbcTransactionManager transactionManager;
        try {
            transactionManager = resolveJdbcTransactionManager(dataStore, scope);
        } catch (UnsupportedOperationException e) {
            // Branch on the store's own capability, not on a string comparison of
            // datasource.type (D-04's split already removed backend-name knowledge from this
            // bootstrap; an instanceof check here is the smallest re-introduction of that
            // knowledge that still avoids it living inside JsonStore's own construction logic --
            // see 02-05's SUMMARY for why an interface method on DataStore was out of this plan's
            // scope). A store that is neither JDBC-capable nor JsonStore keeps the pre-6.3.0
            // refusal, naming itself so a third-party DataStore gets an honest answer instead of
            // an NPE.
            if (dataStore instanceof JsonStore) {
                wireJsonTransactional(context, scope, resolver, (JsonStore) dataStore);
                return;
            }
            resolver.addUnavailableAnnotation(Transactional.class,
                    "@Transactional needs a TransactionManager. The configured datasource.type ("
                            + dataStore.getStoreType() + ") does not expose a DataSource or a "
                            + "TransactionManager of its own. Until then use "
                            + "DataOperator.transaction(Callable) explicitly.");
            return;
        }

        // Same reasoning as the shared exceptionCatchCache above (D-38): one AnnotationLookupCache
        // instance per plugin container, constructor-injected into the interceptor, never static.
        AnnotationLookupCache<Transactional> transactionalCache =
                new AnnotationLookupCache<>(Transactional.class);

        // One DataSourceTransactionManager per plugin container (D-01/D-02, FOUND-04), so two
        // plugin containers can never share transaction state. Typed as JdbcTransactionManager
        // here (02-04, D-04) even though the interceptor's own constructor still takes the base
        // TransactionManager type - the local's type is what documents that this advisor is bound
        // to a JDBC-backed manager, not a future JSON one. Registered into the container under
        // the base TransactionManager type so DataOperator/service beans that need to join the
        // active transaction (e.g. via setTransactionManager) can resolve it regardless of
        // backend.
        //
        // resolveJdbcTransactionManager (02-09, T-02-TAM-11) resolves the SAME instance
        // SQLiteDataStore/MysqlDataStore wire onto the operators they hand out for this scope's
        // own database file/identity, instead of constructing an independent second manager here
        // - a @Transactional method calling insertAll must open exactly one transaction, not two.
        context.registerType(TransactionManager.class, transactionManager);

        TransactionInterceptor transactionInterceptor = new TransactionInterceptor(transactionManager);
        // Order 100: below ExceptionCatch's 200 (lower value = higher priority, applied outermost),
        // matching the documented interceptor order Transaction -> Exception -> target, and the
        // "Transaction advisors typically use order 100" convention AopAdvisor#getOrder already
        // documents.
        resolver.addAdvisor(AopAdvisor.forAnnotation(
                Transactional.class, transactionInterceptor, 100, transactionalCache));
    }

    /**
     * Resolves the {@link JdbcTransactionManager} {@link #wireTransactional} should bind the AOP
     * interceptor to, for a JDBC-capable {@code dataStore} (02-09, T-02-TAM-11).
     * <p>
     * For the two backends this framework ships, {@code dataStore} itself owns a per-identity
     * registry of these managers -- {@code SQLiteDataStore.transactionManagerFor(DataScope)} /
     * {@code MysqlDataStore.transactionManagerFor(DataScope)} -- and every {@code getOperator}
     * call on that same store resolves a manager through the identical registry before handing an
     * operator to its caller. Calling that method here, instead of constructing a fresh
     * {@code new DataSourceTransactionManager(dataSource)}, is what makes the two paths converge
     * on one shared instance: a {@code @Transactional} method that calls {@code
     * DataOperator.insertAll} joins the same transaction the interceptor already opened, rather
     * than opening an independent second one on its own connection (a defect worse than no
     * transaction at all, because it looks correct).
     * <p>
     * A third-party {@code DataStore} that supplies a JDBC {@code DataSource} but is neither of
     * the two concrete types this framework ships has no such registry to share -- this method
     * falls back to a manager scoped only to the AOP interceptor, exactly {@code
     * wireTransactional}'s pre-6.3.0 behavior. A {@code DataOperator} that store hands out
     * separately (if any) would not join this manager's transactions; there is no seam on the
     * {@code DataStore} interface (out of this plan's file scope) to close that gap generically.
     *
     * @param dataStore  the configured store for this host
     * @param scope      the identity token used to resolve the manager
     * @return the {@link JdbcTransactionManager} to bind the interceptor to
     */
    private static JdbcTransactionManager resolveJdbcTransactionManager(
            DataStore dataStore, DataScope scope) {
        // Resolving the SQLite pool eagerly would create a database even for an unused host.
        if (dataStore instanceof SQLiteDataStore sqlite) {
            return sqlite.transactionManagerFor(scope);
        }
        if (dataStore instanceof MysqlDataStore mysql) {
            return mysql.transactionManagerFor(scope);
        }
        return new DataSourceTransactionManager(dataStore.getDataSource(scope));
    }

    /**
     * Builds and registers the {@code @Transactional} advisor for a plugin container backed by
     * the JSON store, once {@link #wireTransactional} has determined {@code dataStore} cannot
     * supply a JDBC {@code DataSource} but is a {@link JsonStore} (02-05, D-03).
     * <p>
     * The advisor is bound to the store's {@link JsonTransactionManager} for this plugin, the JSON
     * transaction engine: it stages a transaction's writes per operator, locks each table the
     * transaction writes against other writers until it ends, and, at a commit that changed
     * something, forces one journal record to disk before it makes every staged write visible at
     * once. The same manager serves every operator the store hands out for the plugin, so a
     * {@code @Transactional} method's writes to several of the plugin's tables form one
     * transaction.
     *
     * @param context   the plugin container, before refresh
     * @param scope     the identity token used to resolve the manager
     * @param resolver  the resolver {@code wireAop} is assembling
     * @param jsonStore the JSON store to obtain the per-identity manager from
     */
    private static void wireJsonTransactional(SimpleContainer context, DataScope scope,
            AopProxyResolver resolver, JsonStore jsonStore) {
        // Same reasoning as the shared exceptionCatchCache above (D-38): one AnnotationLookupCache
        // instance per plugin container, constructor-injected into the interceptor, never static.
        AnnotationLookupCache<Transactional> transactionalCache =
                new AnnotationLookupCache<>(Transactional.class);

        // jsonStore.transactionManagerFor(scope) shares one JsonTransactionManager instance with
        // every SimpleJsonDataOperator that store hands out for this identity (JsonStore binds it
        // at getOperator() time), so a single @Transactional method's writes across several of
        // this plugin's entities are governed by the same transaction (D-03).
        TransactionManager transactionManager = jsonStore.transactionManagerFor(scope);
        context.registerType(TransactionManager.class, transactionManager);

        TransactionInterceptor transactionInterceptor = new TransactionInterceptor(transactionManager);
        // Same order as the JDBC path above -- the interceptor does not know or care which
        // backend built the manager it was given.
        resolver.addAdvisor(AopAdvisor.forAnnotation(
                Transactional.class, transactionInterceptor, 100, transactionalCache));
    }

    static void bindHostServices(PluginManager manager, Object ownerToken, String name, SimpleContainer context, RegistrationLedger ledger) {
        manager.recordHostServices(ownerToken, ledger);
        if (manager.taskManager != null) {
            Scheduler scheduler = manager.taskManager.schedulerFor(ownerToken, name);
            context.registerType(Scheduler.class, scheduler);
            context.registerType(PlayerDataService.class, manager.playerData.serviceFor(ownerToken, scheduler));
        }
        if (manager.uiManager != null) {
            context.registerType(UiService.class, manager.uiManager.serviceFor(ownerToken, name,
                    manager.playerHolds.seenBy(PlayerHoldManager.ownerId(ownerToken, name))));
        }
        PlayerCacheManager caches = manager.playerCacheManager;
        if (caches != null) {
            HostCooldowns cooldowns = new HostCooldowns();
            ledger.push("release cooldowns", () -> caches.unregisterBean(cooldowns));
            caches.registerBean(cooldowns);
            context.registerType(Cooldowns.class, cooldowns);
        }
        if (manager.recipeManager != null) {
            context.registerType(RecipeService.class, manager.recipeManager.serviceFor(ownerToken, name));
        }
        // Not lazy: the undo step needs it, and it opens no table before the first toggle is registered.
        var toggles = manager.playerToggles.serviceFor(ownerToken instanceof UltiToolsPlugin, name);
        ledger.push("withdraw player toggles", toggles::withdraw);
        context.registerType(PlayerToggles.class, toggles);
        PlayerHoldManager.Owned holds = manager.playerHolds.serviceFor(ownerToken, name);
        ledger.push("give back what was taken from players", holds::unload);
        context.registerType(PlayerHolds.class, holds);
        // Lazy: a server where nobody injects the service gets no table.
        context.registerTypeSupplier(OwedItems.class,
                () -> manager.owedItems.serviceFor(ownerToken instanceof UltiToolsPlugin, name));
    }

    static void recordHostServices(PluginManager manager, Object ownerToken, RegistrationLedger ledger) {
        if (manager.recipeManager != null) {
            ledger.push("remove recipes", () -> manager.recipeManager.unload(ownerToken));
        }
        if (manager.taskManager != null) {
            ledger.push("finish storing player data", () -> manager.playerData.unload(ownerToken));
            // Unwinds before the line above: a task that will not run can be answered with a change, such as a refund.
            ledger.push("cancel scheduled tasks", () -> manager.taskManager.cancelAll(ownerToken));
            // Unwinds before the line above: until here changes are stored on the host's own tasks.
            ledger.push("store player data without tasks", () -> manager.playerData.beginUnload(ownerToken));
            // Unwinds before the line above: an accepted ordered task can still change player data.
            ledger.push("finish ordered tasks", () -> manager.taskManager.finishOrderedTasks(ownerToken));
        }
        if (manager.uiManager != null) {
            ledger.push("end UI sessions", () -> manager.uiManager.unload(ownerToken));
        }
    }

    static boolean recordScopedRegistration(Lookup registry, BiFunction<String, Object, Runnable> registration,
            @Nullable Consumer<Object> clearExternalCompleters) {
        Class<?> caller = registry.lookupClass();
        boolean registryCaller = caller == TabCompletionManager.class || caller == EventBus.class
                || caller == PanelResponderRegistry.class;
        if (!registryCaller || (registry.lookupModes() & Lookup.ORIGINAL) == 0
                || (clearExternalCompleters != null && caller != TabCompletionManager.class)) {
            throw new IllegalArgumentException("Host registration requires an original framework registry lookup");
        }
        return HostRegistrationScope.record("undo scoped " + caller.getSimpleName() + " registration",
                registration, clearExternalCompleters);
    }

    /**
     * Rejects a module or external plugin whose {@link BaseCommandExecutor} bean declares {@code @CmdCD} or
     * {@code @UsageLimit} -- on a {@code @CmdMapping} method or on the executor class itself --
     * while its OWN validator chain (the exact dispatch chain, not a freshly built default one)
     * holds no instance of the corresponding validator type (SILENT-11 / D-01 half 2, D-04).
     * Every {@link BaseCommandExecutor} bean in {@code pluginContext} is discovered directly;
     * discovery does not require the legacy Bukkit {@link CommandExecutor} interface.
     * <p>
     * This is a STRUCTURAL check only -- it asks whether the required validator TYPE is present
     * in the chain, never whether a given invocation would actually be blocked. No opt-out exists
     * (D-04): a cooldown or usage limit without its validator is an error in the executor.
     * During module loading, only the offending module is refused; other modules can still load.
     *
     * @param pluginContext the just-assembled, just-{@code refresh()}ed container to scan for
     *                       {@link BaseCommandExecutor} beans
     * @throws PluginModuleException fail-closed (D-01, D-04), naming the offending class and,
     *                                when known, the offending mapping method
     */
    static void validateCommandExecutorContracts(SimpleContainer pluginContext) {
        for (String beanName : pluginContext.getBeanNamesForType(BaseCommandExecutor.class)) {
            BaseCommandExecutor commandExecutor = pluginContext.getBean(beanName, BaseCommandExecutor.class);
            if (commandExecutor != null && !pluginContext.isTestStandIn(commandExecutor)) {
                CommandContractValidator.validateCommandExecutorContract(commandExecutor);
            }
        }
    }

    /**
     * Set the static instance field on a plugin class before @PostConstruct runs.
     * Most modules follow the pattern: private static XxxPlugin instance;
     * This enables @PostConstruct methods to call Xxx.getInstance().getDataOperator() etc.
     *
     * @param pluginClass the plugin class
     * @param plugin      the plugin instance
     */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Injects a plugin's private static instance field
    void setPluginStaticInstance(Class<? extends UltiToolsPlugin> pluginClass, UltiToolsPlugin plugin,
            RegistrationLedger ledger) {
        try {
            java.lang.reflect.Field instanceField = pluginClass.getDeclaredField("instance");
            if (Modifier.isStatic(instanceField.getModifiers())) {
                instanceField.setAccessible(true); // NOPMD - required for plugin instance injection
                Object previous = instanceField.get(null);
                instanceField.set(null, plugin);
                ledger.push("clear the static module instance", () -> PluginManager.restoreStaticInstance(instanceField, plugin, previous),
                        () -> PluginManager.restoreStaticInstance(instanceField, plugin, null));
            }
        } catch (NoSuchFieldException ignored) {
        } catch (Exception failure) {
            logger.get().log(Level.FINE,
                    "[UltiTools-API] Could not pre-set static instance for " + pluginClass.getName());
        }
    }
}
