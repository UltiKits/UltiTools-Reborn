package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.io.FileWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockExpEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.EventListener;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.context.AutowireFactory;
import com.ultikits.ultitools.context.SimpleContainer;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * ListenerManager 测试
 */
@DisplayName("ListenerManager 测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Test requires reflection for mocking internal state
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class ListenerManagerTest {

    private ListenerManager listenerManager;
    private UltiToolsPlugin mockPlugin;

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        MockBukkit.mock();
        MockBukkit.createMockPlugin();

        // Mock logger
        Logger mockLogger = mock(Logger.class);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getLogger()).thenReturn(mockLogger);
        });

        // Mock plugin
        mockPlugin = mock(UltiToolsPlugin.class);
        when(mockPlugin.getPluginName()).thenReturn("TestPlugin");

        listenerManager = new ListenerManager();
    }

    @AfterEach
    void tearDown() {
        com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
    }

    /**
     * Registers {@code instance} for {@code plugin} through the surviving
     * {@code register(UltiToolsPlugin, Class)} entry point, stubbing {@code plugin.getContext()}
     * to hand back {@code instance} for {@code listenerClass}. Plan 07-14 (GEN-04) removed the
     * public {@code register(UltiToolsPlugin, Listener)} overload these tests used to call
     * directly on an already-constructed instance; this helper drives the same underlying
     * tracking behaviour (map population, dedup, per-plugin isolation) through the class-based
     * path so that coverage is preserved rather than dropped.
     */
    private <T extends Listener> void registerViaClass(UltiToolsPlugin plugin, Class<T> listenerClass, T instance) {
        SimpleContainer mockContext = mock(SimpleContainer.class);
        when(plugin.getContext()).thenReturn(mockContext);
        when(mockContext.getBean(listenerClass)).thenReturn(instance);
        listenerManager.register(plugin, listenerClass);
    }

    /**
     * 测试用监听器 - 有 @EventListener 注解
     */
    @EventListener
    static class TestListener implements Listener {
    }

    /**
     * 测试用监听器 - manualRegister = true
     */
    @EventListener(manualRegister = true)
    static class ManualRegisterListener implements Listener {
    }

    /**
     * 没有注解的监听器
     */
    static class NoAnnotationListener implements Listener {
    }

    @Nested
    @DisplayName("register(plugin, class) 的监听器跟踪行为测试 (GEN-04：register(plugin, listener) 已移除)")
    class RegisterWithListenerTests {

        @Test
        @DisplayName("应该将监听器添加到 map")
        void shouldAddListenerToMap() throws Exception {
            // Arrange
            TestListener listener = new TestListener();

            // Act
            registerViaClass(mockPlugin, TestListener.class, listener);

            // Assert
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            assertThat(map).containsKey(mockPlugin);
            assertThat(map.get(mockPlugin)).contains(listener);
        }

        @Test
        @DisplayName("应该支持注册多个不同监听器")
        void shouldSupportMultipleListeners() throws Exception {
            // Arrange
            TestListener listener1 = new TestListener();
            NoAnnotationListener listener2 = new NoAnnotationListener();

            // Act
            registerViaClass(mockPlugin, TestListener.class, listener1);
            registerViaClass(mockPlugin, NoAnnotationListener.class, listener2);

            // Assert
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            assertThat(map.get(mockPlugin)).hasSize(2);
        }
    }

    @Nested
    @DisplayName("register(plugin, class) 测试")
    class RegisterWithClassTests {

        @Test
        @DisplayName("应该从 context 获取 bean 并注册")
        void shouldGetBeanFromContextAndRegister() throws Exception {
            // Arrange
            SimpleContainer mockContext = mock(SimpleContainer.class);
            when(mockPlugin.getContext()).thenReturn(mockContext);
            
            TestListener listener = new TestListener();
            when(mockContext.getBean(TestListener.class)).thenReturn(listener);

            // Act
            listenerManager.register(mockPlugin, TestListener.class);

            // Assert
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            assertThat(map).containsKey(mockPlugin);
        }
    }

    @Nested
    @DisplayName("unregister 测试")
    class UnregisterTests {

        @Test
        @DisplayName("应该成功注销监听器")
        void shouldUnregisterListener() {
            // Arrange
            TestListener listener = new TestListener();
            registerViaClass(mockPlugin, TestListener.class, listener);

            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> listenerManager.unregister(listener));
        }

        @Test
        @DisplayName("注销未注册的监听器不应该抛出异常")
        void shouldNotThrowForUnregisteredListener() {
            // Arrange
            TestListener listener = new TestListener();

            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> listenerManager.unregister(listener));
        }
    }

    @Nested
    @DisplayName("unregisterAll 测试")
    class UnregisterAllTests {

        @Test
        @DisplayName("未注册的插件不应该抛出异常")
        void shouldNotThrowForUnregisteredPlugin() {
            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> listenerManager.unregisterAll(mockPlugin));
        }

        @Test
        @DisplayName("应该注销所有监听器")
        void shouldUnregisterAllListeners() throws Exception {
            // Arrange
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            TestListener listener1 = new TestListener();
            NoAnnotationListener listener2 = new NoAnnotationListener();

            List<Listener> listeners = new ArrayList<>();
            listeners.add(listener1);
            listeners.add(listener2);
            map.put(mockPlugin, listeners);

            // Act
            listenerManager.unregisterAll(mockPlugin);

            // 不应该抛出异常 - test passes if we reach here
            assertThat(true).isTrue();
        }

        @Test
        @DisplayName("listeners 为 null 时应该提前返回")
        void shouldReturnEarlyWhenListenersIsNull() throws Exception {
            // Arrange
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            map.put(mockPlugin, null);

            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> listenerManager.unregisterAll(mockPlugin));
        }
    }

    @Nested
    @DisplayName("registerAll(plugin) 测试")
    class RegisterAllNoPackageTests {

        @Test
        @DisplayName("应该跳过 manualRegister=true 的监听器")
        void shouldSkipManualRegisterListeners() throws Exception {
            // Arrange
            SimpleContainer mockContext = mock(SimpleContainer.class);
            when(mockPlugin.getContext()).thenReturn(mockContext);
            when(mockContext.getBeanNamesForType(Listener.class))
                .thenReturn(new String[]{"manualListener"});
            
            ManualRegisterListener manualListener = new ManualRegisterListener();
            when(mockContext.getBean("manualListener", Listener.class)).thenReturn(manualListener);

            // Act
            listenerManager.registerAll(mockPlugin);

            // Assert - manualRegister=true 的监听器应该被跳过
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            // 不应该添加任何监听器
            assertThat(map.get(mockPlugin)).isNull();
        }

        @Test
        @DisplayName("应该注册 manualRegister=false 的监听器")
        void shouldRegisterNonManualListeners() throws Exception {
            // Arrange
            SimpleContainer mockContext = mock(SimpleContainer.class);
            when(mockPlugin.getContext()).thenReturn(mockContext);
            when(mockContext.getBeanNamesForType(Listener.class))
                .thenReturn(new String[]{"testListener"});
            
            TestListener testListener = new TestListener();
            when(mockContext.getBean("testListener", Listener.class)).thenReturn(testListener);

            // Act
            listenerManager.registerAll(mockPlugin);

            // Assert
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            assertThat(map.get(mockPlugin)).contains(testListener);
        }
    }

    static class CountingListener implements Listener {
        int hits;
        @EventHandler public void count(BlockExpEvent event) { hits++; }
    }

    @EventListener
    static class ScannedCountingListener extends CountingListener {}

    static class EqualListener extends CountingListener {
        @Override public boolean equals(Object other) { return other instanceof EqualListener; }
        @Override public int hashCode() { return 1; }
    }

    @Nested
    class LiveRegistration {
        final List<String> warnings = new ArrayList<>();
        final Handler capture = new Handler() {
            @Override public void publish(LogRecord record) {
                if (Level.WARNING.equals(record.getLevel())) warnings.add(record.getMessage());
            }
            @Override public void flush() {
                // Warnings are recorded immediately.
            }
            @Override public void close() {
                // The in-memory capture owns no resources.
            }
        };

        @BeforeEach
        void enableHandlers() {
            var loader = MockBukkit.createMockPlugin().getPluginLoader();
            when(UltiTools.getInstance().getPluginLoader()).thenReturn(loader);
            Bukkit.getLogger().addHandler(capture);
        }

        @AfterEach
        void releaseHandlers() {
            Bukkit.getLogger().removeHandler(capture);
            listenerManager.unregisterAll(mockPlugin);
        }

        @Test
        void registeringAListenerAgainHandlesAnEventOnceAndWarnsOnce() throws Exception {
            var listener = new CountingListener();
            for (int i = 0; i < 3; i++) registerViaClass(mockPlugin, CountingListener.class, listener);
            fireBlockEvent();
            assertThat(listener.hits).isOne();
            assertThat(warnings).singleElement().asString()
                    .contains("TestPlugin", CountingListener.class.getName(), "manualRegister = true");
        }

        @Test
        void manualPlusAutomaticRegistrationHandlesAnEventOnce() throws Exception {
            var listener = new ScannedCountingListener();
            registerViaClass(mockPlugin, ScannedCountingListener.class, listener);
            when(mockPlugin.getContext()).thenReturn(contextFor(listener));
            listenerManager.registerAll(mockPlugin);
            fireBlockEvent();
            assertThat(listener.hits).isOne();
            assertThat(warnings).hasSize(1);
        }

        @Test
        void directBukkitRegistrationAndScanningStillHandleAnEventTwice() throws Exception {
            var listener = new ScannedCountingListener();
            Bukkit.getPluginManager().registerEvents(listener, UltiTools.getInstance());
            when(mockPlugin.getContext()).thenReturn(contextFor(listener));
            listenerManager.registerAll(mockPlugin);
            fireBlockEvent();
            assertThat(listener.hits).isEqualTo(2);
            assertThat(warnings).isEmpty();
        }

        @Test
        void bothOwnersCanRegisterAgainAfterUnregisterWithoutWarning() throws Exception {
            var other = mock(UltiToolsPlugin.class);
            var listener = new CountingListener();
            registerViaClass(mockPlugin, CountingListener.class, listener);
            registerViaClass(other, CountingListener.class, listener);
            listenerManager.unregister(listener);
            registerViaClass(mockPlugin, CountingListener.class, listener);
            registerViaClass(other, CountingListener.class, listener);
            fireBlockEvent();
            assertThat(listener.hits).isOne();
            assertThat(warnings).isEmpty();
            listenerManager.unregisterAll(other);
        }

        private SimpleContainer contextFor(Listener listener) {
            var context = new SimpleContainer();
            context.registerSingleton("counter", listener);
            return context;
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void aSharedListenerOutlivesItsFirstOwner(boolean external) throws Exception {
            var listener = new ScannedCountingListener();
            registerViaClass(mockPlugin, ScannedCountingListener.class, listener);
            Runnable unload;
            if (external) {
                var adapter = mock(ExternalPluginAdapter.class);
                when(adapter.getContext()).thenReturn(contextFor(listener));
                listenerManager.registerAllExternal(adapter);
                unload = () -> listenerManager.unregisterExternalOwner(adapter);
            } else {
                var other = mock(UltiToolsPlugin.class);
                registerViaClass(other, ScannedCountingListener.class, listener);
                unload = () -> listenerManager.unregisterAll(other);
            }
            fireBlockEvent();
            assertThat(listener.hits).isOne();
            assertThat(warnings).isEmpty();
            listenerManager.unregisterAll(mockPlugin);
            fireBlockEvent();
            assertThat(listener.hits).isEqualTo(2);
            unload.run();
            fireBlockEvent();
            assertThat(listener.hits).isEqualTo(2);
        }

        @Test
        void equalButDistinctListenersAreBothRegistered() throws Exception {
            var first = new EqualListener();
            var second = new EqualListener();
            registerViaClass(mockPlugin, EqualListener.class, first);
            registerViaClass(mockPlugin, EqualListener.class, second);
            fireBlockEvent();
            assertThat(first.hits).isOne();
            assertThat(second.hits).isOne();
            assertThat(warnings).isEmpty();
        }

        @Test
        void unloadingForgetsTheReportedListener() {
            var listener = new CountingListener();
            for (int cycle = 0; cycle < 2; cycle++) {
                registerViaClass(mockPlugin, CountingListener.class, listener);
                registerViaClass(mockPlugin, CountingListener.class, listener);
                listenerManager.unregisterAll(mockPlugin);
            }
            assertThat(warnings).hasSize(2);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void sharedListenerCanBeRegisteredAfterExplicitRemoval(boolean bothAlreadyOwnIt) throws Exception {
            var second = mock(UltiToolsPlugin.class);
            var listener = new CountingListener();
            registerViaClass(mockPlugin, CountingListener.class, listener);
            if (bothAlreadyOwnIt) registerViaClass(second, CountingListener.class, listener);
            fireBlockEvent();
            assertThat(listener.hits).isOne();
            if (bothAlreadyOwnIt) HandlerList.unregisterAll(listener);
            else listenerManager.unregister(listener);
            fireBlockEvent();
            assertThat(listener.hits).isOne();
            registerViaClass(second, CountingListener.class, listener);
            fireBlockEvent();
            assertThat(listener.hits).isEqualTo(2);
            assertThat(warnings).isEmpty();
            listenerManager.unregisterAll(second);
            listenerManager.unregisterAll(mockPlugin);
        }
    }

    private static void fireBlockEvent() throws Exception {
        var event = new BlockExpEvent(mock(Block.class), 1);
        for (var entry : event.getHandlers().getRegisteredListeners()) entry.callEvent(event);
    }

    @Nested
    @DisplayName("listenerListMap 字段测试")
    class ListenerListMapFieldTests {

        @Test
        @DisplayName("应该是 final")
        void shouldBeFinal() throws Exception {
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            assertThat(java.lang.reflect.Modifier.isFinal(mapField.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("应该是 private")
        void shouldBePrivate() throws Exception {
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            assertThat(java.lang.reflect.Modifier.isPrivate(mapField.getModifiers())).isTrue();
        }
    }

    @Nested
    @DisplayName("computeIfAbsent 行为测试")
    class ComputeIfAbsentTests {

        @Test
        @DisplayName("首次注册应该创建新列表")
        void firstRegistrationShouldCreateNewList() throws Exception {
            // Arrange
            TestListener listener = new TestListener();

            // Act
            registerViaClass(mockPlugin, TestListener.class, listener);

            // Assert
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            assertThat(map.get(mockPlugin)).isNotNull();
            assertThat(map.get(mockPlugin)).isInstanceOf(ArrayList.class);
        }

        @Test
        @DisplayName("多个插件应该有独立的列表")
        void multiplePluginsShouldHaveIndependentLists() throws Exception {
            // Arrange
            UltiToolsPlugin plugin2 = mock(UltiToolsPlugin.class);
            TestListener listener1 = new TestListener();
            NoAnnotationListener listener2 = new NoAnnotationListener();

            // Act
            registerViaClass(mockPlugin, TestListener.class, listener1);
            registerViaClass(plugin2, NoAnnotationListener.class, listener2);

            // Assert
            Field mapField = ListenerManager.class.getDeclaredField("listenerListMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UltiToolsPlugin, List<Listener>> map = (Map<UltiToolsPlugin, List<Listener>>) mapField.get(listenerManager);

            assertThat(map.get(mockPlugin)).containsExactly(listener1);
            assertThat(map.get(plugin2)).containsExactly(listener2);
        }
    }

    /**
     * Binds an already-registered instance under a second name through the protected
     * {@code addSingleton}, exactly as {@code ComponentScanner.processBeanMethod} binds the alias
     * names of a {@code @Bean(name = {primary, alias})} product.
     */
    static class AliasingContainer extends SimpleContainer {
        void bindAlias(String alias, Object instance) {
            addSingleton(alias, instance);
        }
    }

    /**
     * C50, registration half: {@code registerAll} enumerates bean <em>names</em>, so one listener
     * bound under two names reached Bukkit's {@code registerEvents} twice, and every handler on it
     * then fired twice per event.
     */
    @Nested
    @DisplayName("C50: registerAll registers an aliased listener instance once")
    class AliasedInstanceRegistrationTests {

        private PluginManager bukkitPluginManager;

        private void runWithBukkitPluginManager(Runnable action) {
            bukkitPluginManager = mock(PluginManager.class);
            Server server = mock(Server.class);
            when(server.getPluginManager()).thenReturn(bukkitPluginManager);
            try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
                bukkit.when(Bukkit::getServer).thenReturn(server);
                action.run();
            }
        }

        private ExternalPluginAdapter externalAdapter(SimpleContainer context) {
            ExternalPluginAdapter adapter = mock(ExternalPluginAdapter.class);
            when(adapter.getContext()).thenReturn(context);
            when(adapter.getPluginName()).thenReturn("ExternalPlugin");
            return adapter;
        }

        @Test
        @DisplayName("module registerAll: one listener under two names reaches registerEvents once")
        void aliasedListenerRegisteredOnceForModule() {
            TestListener listener = new TestListener();
            AliasingContainer context = new AliasingContainer();
            context.registerSingleton("aliasedListener", listener);
            context.bindAlias("aliasedListenerAlias", listener);
            when(mockPlugin.getContext()).thenReturn(context);

            runWithBukkitPluginManager(() -> listenerManager.registerAll(mockPlugin));

            verify(bukkitPluginManager, times(1)).registerEvents(same(listener), any(Plugin.class));
        }

        @Test
        @DisplayName("external registerAllExternal: one listener under two names reaches registerEvents once")
        void aliasedListenerRegisteredOnceForExternalPlugin() throws Exception {
            TestListener listener = new TestListener();
            AliasingContainer context = new AliasingContainer();
            context.registerSingleton("aliasedListener", listener);
            context.bindAlias("aliasedListenerAlias", listener);
            ExternalPluginAdapter adapter = externalAdapter(context);

            runWithBukkitPluginManager(() -> listenerManager.registerAllExternal(adapter));

            verify(bukkitPluginManager, times(1)).registerEvents(same(listener), any(Plugin.class));
            Field mapField = ListenerManager.class.getDeclaredField("externalListenerMap");
            mapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<ExternalPluginAdapter, List<Listener>> map =
                    (Map<ExternalPluginAdapter, List<Listener>>) mapField.get(listenerManager);
            assertThat(map.get(adapter))
                    .as("the external tracking list must hold the instance once, so unload releases it once")
                    .containsExactly(listener);
        }

        @Test
        @DisplayName("two distinct listener instances under two names are both registered")
        void distinctListenersAreBothRegistered() {
            TestListener first = new TestListener();
            TestListener second = new TestListener();
            ManualRegisterListener manual = new ManualRegisterListener();
            AliasingContainer context = new AliasingContainer();
            context.registerSingleton("firstListener", first);
            context.registerSingleton("secondListener", second);
            context.registerSingleton("manualListener", manual);
            when(mockPlugin.getContext()).thenReturn(context);

            runWithBukkitPluginManager(() -> listenerManager.registerAll(mockPlugin));

            verify(bukkitPluginManager, times(1)).registerEvents(same(first), any(Plugin.class));
            verify(bukkitPluginManager, times(1)).registerEvents(same(second), any(Plugin.class));
            verify(bukkitPluginManager, never()).registerEvents(same(manual), any(Plugin.class));
        }
    }
}
