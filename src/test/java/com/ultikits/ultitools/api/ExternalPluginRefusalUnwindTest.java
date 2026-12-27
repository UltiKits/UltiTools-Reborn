package com.ultikits.ultitools.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.TimeUnit;

import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockbukkit.mockbukkit.MockBukkit;

import com.ultikits.testfixtures.configbinding531external.ConnectorPluginFixtureBoundCooldown;
import com.ultikits.testfixtures.externalscan.ScanLifecyclePlugin;
import com.ultikits.testfixtures.externalunwind.UnwindOwnedEntity;
import com.ultikits.testfixtures.startproblems.StartProblemModules;
import com.ultikits.testfixtures.unique.BlockList;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.testfixtures.wr01contractgap.broken.ConnectorPluginFixtureBroken;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.ModuleEventHandler;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.events.ModuleEvent;
import com.ultikits.ultitools.manager.PlayerCacheManager;
import com.ultikits.ultitools.manager.TaskManager;
import com.ultikits.ultitools.manager.TaskManagerTestAccess;
import com.ultikits.ultitools.exceptions.PluginModuleException;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.manager.CommandManager;
import com.ultikits.ultitools.manager.ConfigManager;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DependenceManagers;
import com.ultikits.ultitools.manager.ListenerManager;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.manager.StartProblem;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.TestHelper;

/**
 * #537: an external plugin refused after its container was refreshed -- by the command-executor
 * contract check or by the config-binding refusal (#531) -- leaves no folder scope, entity
 * ownership, data scope or context behind, so a corrected connection of the same plugin in the
 * same process succeeds with exactly one scope: its own.
 * <p>
 * The corrected connection is the same {@link JavaPlugin} (same name, same data folder) whose
 * adapter scans the package of the passing fixture instead -- what a plugin author's fixed
 * build looks like to the framework.
 */
@DisplayName("#537: a refused external registration unwinds what it registered")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // reads PluginManager's private registries; resets UltiTools.ultiTools
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class ExternalPluginRefusalUnwindTest {

    private static final String PASSING_PACKAGE = "com.ultikits.testfixtures.wr01contractgap.ok";

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() throws Exception {
        Field instanceField = UltiTools.class.getDeclaredField("ultiTools");
        instanceField.setAccessible(true);
        instanceField.set(null, null);
        MockBukkitHelper.safeUnmock();
    }

    private PluginManager newPluginManager() {
        SimpleContainer parentContext = new SimpleContainer();
        parentContext.refresh();
        DependenceManagers dependenceManagers = mock(DependenceManagers.class);
        when(dependenceManagers.getContext()).thenReturn(parentContext);
        TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getDependenceManagers()).thenReturn(dependenceManagers);
            // A mock: the corrected connection reaches Bukkit command registration, which needs a
            // real CommandMap MockBukkit does not expose to CommandManager (the pre-existing NPE
            // ExternalPluginAdapterTest documents). Every refusal happens before that step.
            when(ultiTools.getCommandManager()).thenReturn(mock(CommandManager.class));
            when(ultiTools.getListenerManager()).thenReturn(new ListenerManager());
            when(ultiTools.getDataStore()).thenReturn(mock(DataStore.class, CALLS_REAL_METHODS));
            PluginDescriptionFile description = mock(PluginDescriptionFile.class);
            when(description.getName()).thenReturn("UltiTools");
            when(ultiTools.getDescription()).thenReturn(description);
        });
        return new PluginManager();
    }

    @SuppressWarnings("unchecked")
    private static <V> Map<Object, V> registry(PluginManager pluginManager, String field) throws Exception {
        Field registry = PluginManager.class.getDeclaredField(field);
        registry.setAccessible(true);
        return (Map<Object, V>) registry.get(pluginManager);
    }

    private static long scopesHeldBy(PluginManager pluginManager, String pluginName) throws Exception {
        Map<Object, List<DataScope>> scopes = registry(pluginManager, "externalScopesByFolder");
        return scopes.values().stream().flatMap(List::stream)
                .filter(scope -> scope.getPluginName().equals(pluginName)).count();
    }

    private static long ownershipRecordsOf(PluginManager pluginManager, String pluginName) throws Exception {
        Map<Object, ?> ownership = registry(pluginManager, "entityOwnership");
        return ownership.keySet().stream().map(Class.class::cast).map(pluginManager::findOwningPlugin)
                .filter(pluginName::equals).count();
    }

    private void assertRefusalLeftNothingAndCorrectedConnectionSucceeds(PluginManager pluginManager,
            JavaPlugin plugin, ExternalPluginAdapter refused) throws Exception {
        Throwable thrown = catchThrowable(() -> pluginManager.registerExternal(refused));
        assertThat(thrown).isInstanceOf(PluginModuleException.class);

        String name = plugin.getName();
        assertThat(pluginManager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
        assertThat(scopesHeldBy(pluginManager, name)).isZero();
        assertThat(ownershipRecordsOf(pluginManager, name)).isZero();
        assertThat(refused.getDataScope()).isNull();
        assertThat(refused.getContext()).isNull();

        ExternalPluginAdapter corrected = spy(new ExternalPluginAdapter(plugin));
        doReturn(PASSING_PACKAGE).when(corrected).getScanPackage();
        pluginManager.registerExternal(corrected);

        assertThat(scopesHeldBy(pluginManager, name)).isEqualTo(1);
        assertThat(pluginManager.findScopeForDataFolder(plugin.getDataFolder())).isSameAs(corrected.getDataScope());
        assertThat(ownershipRecordsOf(pluginManager, name))
                .isEqualTo(corrected.getDataScope().getOwnedEntities().size());
        assertThat(corrected.getContext()).isNotNull();
        assertThat(corrected.getDataScope().getVersion()).isEqualTo(plugin.getPluginMeta().getVersion()).isNotNull();
    }

    @Test
    void scanRefusalClosesWhileScopedAndAllowsSameInstanceToReconnect() {
        PluginManager manager = newPluginManager();
        when(UltiTools.getInstance().getPluginManager()).thenReturn(manager);
        var plugin = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var attempt = new AtomicReference<ExternalPluginAdapter>();
        var operators = new ArrayList<DataOperator<ScanLifecyclePlugin.Visit>>();
        var store = spy(new SQLiteDataStore());
        when(UltiTools.getInstance().getDataStore()).thenReturn(store);
        // A store is called while the advisor is being installed. The public operator lookup,
        // including one from a scan-time bean or a closing bean, must already see the same scope.
        doAnswer(call -> {
            operators.add(UltiToolsAPI.getDataOperator(plugin, ScanLifecyclePlugin.Visit.class));
            return call.callRealMethod();
        }).when(store).transactionManagerFor(any());
        plugin.duringScan = () -> {
            attempt.set(UltiToolsAPI.getAdapter(plugin));
            operators.add(UltiToolsAPI.getDataOperator(plugin, ScanLifecyclePlugin.Visit.class));
            throw new IllegalStateException("refused during configuration initialization");
        };
        plugin.duringDestroy = () -> operators.add(UltiToolsAPI.getDataOperator(plugin, ScanLifecyclePlugin.Visit.class));
        try {
            var refusal = catchThrowable(() -> UltiToolsAPI.connect(plugin));
            assertThat(refusal).isInstanceOf(IllegalStateException.class)
                    .hasRootCauseMessage("refused during configuration initialization");
            assertThat(operators).hasSize(3).allMatch(operator -> operator != null && operator == operators.getFirst());
            assertThat(plugin.componentsCreated).isOne();
            assertThat(plugin.componentsDestroyed).isOne();
            assertThat(attempt.get().getContext()).isNull();
            assertThat(attempt.get().getDataScope()).isNull();
            assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
            assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
            assertThat(manager.findOwningPlugin(ScanLifecyclePlugin.Visit.class)).isNull();

            plugin.duringScan = () -> {};
            plugin.duringDestroy = () -> {};
            UltiToolsAPI.connect(plugin);
            assertThat(UltiToolsAPI.isConnected(plugin)).isTrue();
            assertThat(manager.findScopeForDataFolder(plugin.getDataFolder())).isSameAs(UltiToolsAPI.getAdapter(plugin).getDataScope());
            assertThat(manager.findOwningPlugin(ScanLifecyclePlugin.Visit.class)).isEqualTo(plugin.getName());
        } finally {
            UltiToolsAPI.disconnect(plugin);
            store.destroyAllOperators();
        }
    }

    @ParameterizedTest
    @ValueSource(classes = {IllegalStateException.class, AssertionError.class})
    void aFailedConnectionIsListedUntilThePluginConnects(Class<? extends Throwable> type) {
        PluginManager manager = newPluginManager();
        when(UltiTools.getInstance().getPluginManager()).thenReturn(manager);
        var plugin = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        Throwable failure = type == AssertionError.class ? new AssertionError("no arena") : new IllegalStateException("no arena");
        plugin.duringScan = () -> ExternalPluginRefusalUnwindTest.<RuntimeException>sneakyThrow(failure);

        var thrown = catchThrowable(() -> UltiToolsAPI.connect(plugin));

        assertThat(thrown).isNotNull();
        assertThat(manager.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.isExternal()).isTrue();
            assertThat(problem.getName()).isEqualTo(plugin.getName());
            assertThat(problem.getVersion()).isEqualTo(plugin.getPluginMeta().getVersion());
            assertThat(problem.getFile()).isNull();
            assertThat(problem.getReason()).startsWith("[ULTI-").contains("no arena");
        });

        plugin.duringScan = () -> {};
        UltiToolsAPI.connect(plugin);
        try {
            assertThat(manager.getStartProblems()).isEmpty();
            UltiToolsAPI.connect(plugin);
            assertThat(manager.getStartProblems()).as("a repeated connect is not a failure").isEmpty();
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
    }

    @Test
    void aPluginWhoseMetadataCannotBeReadIsListedToo() {
        PluginManager manager = newPluginManager();
        when(UltiTools.getInstance().getPluginManager()).thenReturn(manager);
        var plugin = mock(JavaPlugin.class);
        var failure = new IllegalStateException("metadata unavailable");
        when(plugin.getName()).thenReturn("MyMarket");
        when(plugin.getDescription()).thenThrow(failure);

        assertThatThrownBy(() -> UltiToolsAPI.connect(plugin)).isSameAs(failure);

        assertThat(manager.getStartProblems()).singleElement().satisfies(problem -> {
            assertThat(problem.isExternal()).isTrue();
            assertThat(problem.getName()).isEqualTo("MyMarket");
            assertThat(problem.getReason()).contains("metadata unavailable");
        });
    }

    @Test
    void anUnreadableExceptionReachesTheCallerOfConnectUnchanged() {
        PluginManager manager = newPluginManager();
        when(UltiTools.getInstance().getPluginManager()).thenReturn(manager);
        var failure = new StartProblemModules.Unreadable();
        var plugin = mock(JavaPlugin.class);
        when(plugin.getName()).thenReturn("MyMarket");
        when(plugin.getDescription()).thenThrow(failure);

        assertThat(thrownBy(() -> UltiToolsAPI.connect(plugin))).isSameAs(failure);
        assertThat(manager.getStartProblems()).extracting(StartProblem::getName).containsExactly("MyMarket");

        var nameless = mock(JavaPlugin.class);
        when(nameless.getName()).thenThrow(failure);
        assertThat(thrownBy(() -> UltiToolsAPI.connect(nameless))).isSameAs(failure);

        var adapter = mock(ExternalPluginAdapter.class);
        when(adapter.getPluginName()).thenReturn("MyTowns");
        when(adapter.getScanPackage()).thenThrow(failure);
        when(adapter.getJavaPlugin()).thenThrow(failure);
        assertThat(thrownBy(() -> manager.registerExternal(adapter))).isSameAs(failure);
        assertThat(manager.getStartProblems()).extracting(StartProblem::getName).containsExactly("MyMarket", "MyTowns");
    }

    /** AssertJ describes what it catches, which this exception does not allow. */
    private static Throwable thrownBy(Runnable action) {
        try {
            action.run();
            return null;
        } catch (RuntimeException thrown) {
            return thrown;
        }
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void sneakyThrow(Throwable failure) throws T {
        throw (T) failure;
    }

    @Test
    void repeatedUniqueRowsRefuseTheConnectionUntilTheyAreRepaired() throws Exception {
        PluginManager manager = newPluginManager();
        when(UltiTools.getInstance().getPluginManager()).thenReturn(manager);
        var plugin = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var store = new SQLiteDataStore();
        when(UltiTools.getInstance().getDataStore()).thenReturn(store);
        Files.createDirectories(plugin.getDataFolder().toPath());
        String url = "jdbc:sqlite:" + new File(plugin.getDataFolder(), "data.db");
        try (var connection = DriverManager.getConnection(url); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE unique_block (id VARCHAR(255) PRIMARY KEY, player_uuid VARCHAR(255), "
                    + "blocked_uuid VARCHAR(255), ticket VARCHAR(255), note VARCHAR(255))");
            statement.execute("INSERT INTO unique_block (id, player_uuid, blocked_uuid) "
                    + "VALUES ('r1', 'alex', 'sam'), ('r2', 'alex', 'sam')");
        }
        try {
            // The plugin has not touched the table yet: connecting alone finds the rows.
            assertThatThrownBy(() -> UltiToolsAPI.connect(plugin, BlockList.Block.class))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("[alex, sam] in rows [r1, r2]");
            assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
            assertThat(scopesHeldBy(manager, plugin.getName())).isZero();

            try (var connection = DriverManager.getConnection(url); var statement = connection.createStatement()) {
                assertThat(statement.executeUpdate("DELETE FROM unique_block WHERE id = 'r2'")).isOne();
            }
            UltiToolsAPI.connect(plugin, BlockList.Block.class);
            var blocks = new BlockList(UltiToolsAPI.getDataOperator(plugin, BlockList.Block.class));
            assertThat(blocks.block("alex", "sam")).isFalse();
            assertThat(blocks.block("sam", "alex")).isTrue();
        } finally {
            UltiToolsAPI.disconnect(plugin);
            store.destroyAllOperators();
        }
    }

    @ParameterizedTest
    @EnumSource(Conflict.class)
    void conflictBeforeScanPreservesTheLivePluginAndCreatesNoComponents(Conflict conflict) {
        PluginManager manager = newPluginManager();
        var first = MockBukkit.loadSimple(ConnectorPluginFixtureBroken.class);
        var live = spy(new ExternalPluginAdapter(first));
        doReturn(PASSING_PACKAGE).when(live).getScanPackage();
        manager.registerExternal(live, new Class<?>[]{UnwindOwnedEntity.class});
        var plugin = MockBukkit.loadSimple(ScanLifecyclePlugin.class);
        var refused = spy(new ExternalPluginAdapter(plugin));
        Class<?>[] additional = conflict == Conflict.ENTITY ? new Class<?>[]{UnwindOwnedEntity.class} : new Class<?>[0];
        if (conflict == Conflict.FOLDER) {
            doReturn(first.getDataFolder()).when(refused).getDataFolder();
        }
        try {
            var failure = catchThrowable(() -> manager.registerExternal(refused, additional));
            assertThat(failure).isInstanceOf(PluginModuleException.class).hasMessageContaining(first.getName())
                    .hasMessageContaining(conflict == Conflict.FOLDER ? "already registered" : "confirmed to belong");
            assertThat(plugin.componentsCreated).isZero();
            assertThat(refused.getContext()).isNull();
            assertThat(refused.getDataScope()).isNull();
            assertThat(manager.findScopeForDataFolder(first.getDataFolder())).isSameAs(live.getDataScope());
            assertThat(manager.findOwningPlugin(UnwindOwnedEntity.class)).isEqualTo(first.getName());
            assertThat(manager.findOwningPlugin(ScanLifecyclePlugin.Visit.class)).isNull();
        } finally {
            manager.unregisterExternal(live);
        }
    }

    enum Conflict { ENTITY, FOLDER }

    enum RegistrationStage {
        TASKS, CACHE, EVENTS, COMMANDS, LISTENERS
    }

    public static class RegistrationEvent extends ModuleEvent {}

    public static class EventBean {
        private int deliveries;

        @ModuleEventHandler
        public void onEvent(RegistrationEvent event) {
            deliveries++;
        }
    }

    @ParameterizedTest
    @EnumSource(RegistrationStage.class)
    @DisplayName("#567: a failure in any Bukkit-facing stage unwinds attempted registrations and allows reconnect")
    void lateFailureUnwindsAndReconnects(RegistrationStage stage) throws Exception {
        PluginManager pluginManager = newPluginManager();
        TaskManager tasks = TaskManagerTestAccess.mockWithHostScheduler();
        PlayerCacheManager cache = mock(PlayerCacheManager.class);
        EventBus events = spy(new EventBus());
        CommandManager commands = UltiTools.getInstance().getCommandManager();
        ListenerManager listeners = mock(ListenerManager.class);
        when(UltiTools.getInstance().getEventBus()).thenReturn(events);
        when(UltiTools.getInstance().getListenerManager()).thenReturn(listeners);
        Field taskField = PluginManager.class.getDeclaredField("taskManager");
        taskField.setAccessible(true);
        taskField.set(pluginManager, tasks);
        Field cacheField = PluginManager.class.getDeclaredField("playerCacheManager");
        cacheField.setAccessible(true);
        cacheField.set(pluginManager, cache);
        ConnectorPluginFixtureBroken plugin = MockBukkit.loadSimple(ConnectorPluginFixtureBroken.class);
        String name = plugin.getName();
        EventBean eventBean = new EventBean();
        ExternalPluginAdapter adapter = adapterWithEventBean(plugin, eventBean);
        IllegalStateException failure = new IllegalStateException("injected " + stage);
        switch (stage) {
            case TASKS:
                TaskManagerTestAccess.failHostRegistration(tasks, adapter, failure);
                break;
            case CACHE:
                doThrow(failure).when(cache).registerBean(any());
                break;
            case EVENTS:
                doThrow(failure).when(events).register(any(), any(), anyBoolean(), eq(name), any(), any());
                break;
            case COMMANDS:
                doThrow(failure).when(commands).registerAllExternal(adapter);
                break;
            case LISTENERS:
                doThrow(failure).when(listeners).registerAllExternal(adapter);
                break;
            default:
                throw new AssertionError(stage);
        }

        Throwable thrown = catchThrowable(() -> pluginManager.registerExternal(adapter,
                new Class<?>[]{UnwindOwnedEntity.class}));

        assertThat(thrown).isSameAs(failure);
        assertThat(pluginManager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
        assertThat(ownershipRecordsOf(pluginManager, name)).isZero();
        assertThat(adapter.getContext()).isNull();
        assertThat(adapter.getDataScope()).isNull();
        assertThat(pluginManager.getConnectedExternalScanPackages()).doesNotContainKey(name);
        TaskManagerTestAccess.verifyHostRetirement(tasks, adapter);
        if (stage.ordinal() >= RegistrationStage.CACHE.ordinal()) {
            verify(cache, org.mockito.Mockito.atLeastOnce()).unregisterBean(any());
        }
        events.publish(new RegistrationEvent());
        assertThat(eventBean.deliveries).isZero();
        if (stage.ordinal() >= RegistrationStage.COMMANDS.ordinal()) {
            verify(commands).unregisterExternalOwner(adapter);
        }
        if (stage == RegistrationStage.LISTENERS) {
            verify(listeners).unregisterExternalOwner(adapter);
        }
        reset(cache, events, commands, listeners);
        taskField.set(pluginManager, TaskManagerTestAccess.mockWithHostScheduler());
        ExternalPluginAdapter replacement = adapterWithEventBean(plugin, eventBean);
        pluginManager.registerExternal(replacement, new Class<?>[]{UnwindOwnedEntity.class});
        assertThat(pluginManager.findScopeForDataFolder(plugin.getDataFolder())).isSameAs(replacement.getDataScope());
        assertThat(pluginManager.findOwningPlugin(UnwindOwnedEntity.class)).isEqualTo(name);
        assertThat(pluginManager.getConnectedExternalScanPackages()).containsKey(name);
        events.publish(new RegistrationEvent());
        assertThat(eventBean.deliveries).isEqualTo(1);
        pluginManager.unregisterExternal(replacement);
        events.shutdown();
    }

    private static ExternalPluginAdapter adapterWithEventBean(JavaPlugin plugin, EventBean eventBean) {
        ExternalPluginAdapter adapter = spy(new ExternalPluginAdapter(plugin));
        doReturn(PASSING_PACKAGE).when(adapter).getScanPackage();
        doAnswer(call -> {
            call.callRealMethod();
            SimpleContainer context = call.getArgument(0);
            if (context != null) {
                context.registerSingleton("failureInjectionEventBean", eventBean);
            }
            return null;
        }).when(adapter).setContext(any());
        return adapter;
    }

    @Test
    @DisplayName("#567: cleanup failure does not replace the registration failure or skip scope unwind")
    void cleanupFailureIsSuppressedAndScopeStillUnwinds() throws Exception {
        PluginManager pluginManager = newPluginManager();
        TaskManager tasks = TaskManagerTestAccess.mockWithHostScheduler();
        Field taskField = PluginManager.class.getDeclaredField("taskManager");
        taskField.setAccessible(true);
        taskField.set(pluginManager, tasks);
        ConnectorPluginFixtureBroken plugin = MockBukkit.loadSimple(ConnectorPluginFixtureBroken.class);
        ExternalPluginAdapter adapter = spy(new ExternalPluginAdapter(plugin));
        doReturn(PASSING_PACKAGE).when(adapter).getScanPackage();
        IllegalStateException failure = new IllegalStateException("injected scheduling failure");
        IllegalStateException cleanupFailure = new IllegalStateException("injected cancellation failure");
        TaskManagerTestAccess.failHostRegistration(tasks, adapter, failure);
        TaskManagerTestAccess.onHostRetirement(tasks, adapter, call -> { throw cleanupFailure; });

        Throwable thrown = catchThrowable(() -> pluginManager.registerExternal(adapter,
                new Class<?>[]{UnwindOwnedEntity.class}));

        assertThat(thrown).isSameAs(failure);
        assertThat(thrown.getSuppressed()).containsExactly(cleanupFailure);
        assertThat(pluginManager.findScopeForDataFolder(plugin.getDataFolder())).isNull();
        assertThat(ownershipRecordsOf(pluginManager, plugin.getName())).isZero();
        assertThat(adapter.getContext()).isNull();
        assertThat(adapter.getDataScope()).isNull();
    }

    @Test
    @DisplayName("refused by the command-executor contract check: nothing left behind, the corrected connection succeeds")
    void contractRefusalUnwindsAndCorrectedConnectionSucceeds() throws Exception {
        PluginManager pluginManager = newPluginManager();
        ConnectorPluginFixtureBroken plugin = MockBukkit.loadSimple(ConnectorPluginFixtureBroken.class);

        assertRefusalLeftNothingAndCorrectedConnectionSucceeds(pluginManager, plugin, new ExternalPluginAdapter(plugin));
    }

    @Test
    @DisplayName("missing cooldown configuration: nothing left behind, the corrected connection succeeds")
    void missingCooldownConfigUnwindsAndCorrectedConnectionSucceeds() throws Exception {
        PluginManager pluginManager = newPluginManager();
        when(UltiTools.getInstance().getConfigManager()).thenReturn(new ConfigManager());
        ConnectorPluginFixtureBoundCooldown plugin = MockBukkit.loadSimple(ConnectorPluginFixtureBoundCooldown.class);

        assertRefusalLeftNothingAndCorrectedConnectionSucceeds(pluginManager, plugin, new ExternalPluginAdapter(plugin));
    }

    @Test
    @DisplayName("a refused UltiToolsAPI.connect leaves no scope and no connected adapter")
    void refusedConnectLeavesNoScope() throws Exception {
        PluginManager pluginManager = newPluginManager();
        when(UltiTools.getInstance().getPluginManager()).thenReturn(pluginManager);
        ConnectorPluginFixtureBroken plugin = MockBukkit.loadSimple(ConnectorPluginFixtureBroken.class);

        Throwable thrown = catchThrowable(() -> UltiToolsAPI.connect(plugin));

        assertThat(thrown).isInstanceOf(IllegalStateException.class);
        assertThat(UltiToolsAPI.isConnected(plugin)).isFalse();
        assertThat(scopesHeldBy(pluginManager, plugin.getName())).isZero();
    }

    @Test
    @DisplayName("a refused second registration of a connected plugin leaves the live registration's ownership and scope")
    void refusedSecondRegistrationKeepsTheLiveRegistration() throws Exception {
        PluginManager pluginManager = newPluginManager();
        ConnectorPluginFixtureBroken plugin = MockBukkit.loadSimple(ConnectorPluginFixtureBroken.class);
        Class<?>[] owned = {UnwindOwnedEntity.class};
        ExternalPluginAdapter live = spy(new ExternalPluginAdapter(plugin));
        doReturn(PASSING_PACKAGE).when(live).getScanPackage();
        pluginManager.registerExternal(live, owned);
        DataScope liveScope = pluginManager.findScopeForDataFolder(plugin.getDataFolder());

        Throwable thrown = catchThrowable(() -> pluginManager.registerExternal(new ExternalPluginAdapter(plugin), owned));

        assertThat(thrown).isInstanceOf(PluginModuleException.class);
        assertThat(pluginManager.findOwningPlugin(UnwindOwnedEntity.class)).isEqualTo(plugin.getName());
        assertThat(pluginManager.findScopeForDataFolder(plugin.getDataFolder())).isSameAs(liveScope);
        assertThat(live.getContext()).isNotNull();
    }
}

