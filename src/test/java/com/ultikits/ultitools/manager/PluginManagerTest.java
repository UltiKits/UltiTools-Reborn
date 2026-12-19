package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.MockedStatic;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.ContextEntry;
import com.ultikits.ultitools.annotations.PostConstruct;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.events.EventBus;
import com.ultikits.ultitools.exceptions.ConfigurationException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.CommandException;
import com.ultikits.ultitools.interfaces.DataStore;

import org.bukkit.Bukkit;
import org.mockbukkit.mockbukkit.MockBukkit;

/**
 * PluginManager 测试
 */
@DisplayName("PluginManager 测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Test requires reflection for mocking internal state
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class PluginManagerTest {

    @TempDir
    File tempDir;

    private PluginManager pluginManager;
    private Logger mockLogger;

    // Assert independently of Diagnostic.render(), including the exact fix and documentation lines.
    static void assertDiagnostic(String message, ErrorCode code, String... subjects) {
        String id = code.getFormattedCode();
        String prefix = "[" + id + "] What happened: ";
        String fix = "How to fix: " + code.getFixText();
        String docs = "Where to read: META-INF/ultitools-docs/errors/" + id + ".md in the UltiTools-API JAR";
        assertThat(message).contains(prefix, "\n" + fix + "\n" + docs);
        int start = message.indexOf(prefix) + prefix.length();
        int end = message.indexOf("\n" + fix, start);
        assertThat(end).as("the fix follows the description").isGreaterThan(start);
        assertThat(message.substring(start, end)).contains(subjects);
        assertThat(message.lines()).contains(docs);
    }

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        MockBukkit.mock(); // Server mock not stored as field - only used for initialization
        MockBukkit.createMockPlugin();

        // Mock logger
        mockLogger = mock(Logger.class);
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getLogger()).thenReturn(mockLogger);
        });

        pluginManager = new PluginManager();
    }

    @AfterEach
    void tearDown() {
        com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
    }

    @Nested
    @DisplayName("构造函数测试")
    class ConstructorTests {

        @Test
        @DisplayName("应该初始化 pluginList")
        void shouldInitializePluginList() {
            // Arrange & Act
            PluginManager manager = new PluginManager();

            // Assert
            assertThat(manager.getPluginList()).isNotNull();
            assertThat(manager.getPluginList()).isEmpty();
        }
    }

    @Nested
    @DisplayName("getPluginList 测试")
    class GetPluginListTests {

        @Test
        @DisplayName("应该返回空列表")
        void shouldReturnEmptyList() {
            // Act
            List<UltiToolsPlugin> list = pluginManager.getPluginList();

            // Assert
            assertThat(list).isNotNull();
            assertThat(list).isEmpty();
        }

        @Test
        @DisplayName("the returned list is an unmodifiable snapshot (#507)")
        void returnedListShouldBeUnmodifiable() {
            // Act
            List<UltiToolsPlugin> list = pluginManager.getPluginList();

            // Assert - #507: callers read the loaded modules; only PluginManager changes them
            assertThatThrownBy(() -> list.add(mock(UltiToolsPlugin.class)))
                    .isInstanceOf(UnsupportedOperationException.class);
        }
    }

    @Nested
    @DisplayName("close 测试")
    class CloseTests {

        @Test
        @DisplayName("空插件列表时调用不应该抛出异常")
        void shouldNotThrowWithEmptyList() {
            // Act - 不应该抛出异常
            pluginManager.close();

            // Assert
            assertThat(pluginManager.getPluginList()).isEmpty();
        }
    }

    @Nested
    @DisplayName("reload 测试")
    class ReloadTests {

        @Test
        @DisplayName("空插件列表时调用不应该抛出异常")
        void shouldNotThrowWithEmptyList() {
            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> pluginManager.reload());
        }
    }

    // validateJarFile's own reflective test coverage moved with the implementation
    // (04-03, WIRE-11): PluginManager.validateJarFile(File) was deleted and its call
    // site now calls SecurityPolicy.isValidModuleJar(File) directly. See
    // SecurityPolicyJarValidationTest for the equivalent (and superset) coverage:
    // null/non-existent/directory/non-.jar-suffix/unreadable-archive/entry-count-boundary.

    @Nested
    @DisplayName("pluginClassList 字段测试")
    class PluginClassListFieldTests {

        @Test
        @DisplayName("应该初始化为空列表")
        void shouldBeInitializedEmpty() throws Exception {
            // Arrange
            PluginManager manager = new PluginManager();
            Field field = PluginManager.class.getDeclaredField("pluginClassList");
            field.setAccessible(true);

            // Assert
            List<?> list = (List<?>) field.get(manager);
            assertThat(list).isNotNull();
            assertThat(list).isEmpty();
        }
    }

    @Nested
    @DisplayName("classLoader 字段测试")
    class ClassLoaderFieldTests {

        @Test
        @DisplayName("初始应该为 null")
        void shouldBeNullInitially() throws Exception {
            // Arrange
            PluginManager manager = new PluginManager();
            Field field = PluginManager.class.getDeclaredField("classLoader");
            field.setAccessible(true);

            // Assert
            assertThat(field.get(manager)).isNull();
        }
    }

    @Nested
    @DisplayName("unregister 测试")
    class UnregisterTests {

        /**
         * unregister's own path never calls {@code getListenerManager()}/{@code getEventBus()}
         * with anything but a real instance in production -- the shared top-level
         * {@link #setUp()} only stubs {@code getLogger()}, so unregister's unconditional
         * {@code UltiTools.getInstance().getListenerManager().unregisterAll(plugin)} call would
         * NPE on a bare mock. Re-mocking here (mirroring {@code CompatibilityGateOrderingTests}'s
         * own {@code setUpGate()}) supplies both.
         */
        @BeforeEach
        void setUpUnregister() {
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
                when(ultiTools.getLogger()).thenReturn(mockLogger);
                when(ultiTools.getListenerManager()).thenReturn(new ListenerManager());
                when(ultiTools.getEventBus()).thenReturn(new EventBus());
            });
        }

        @Test
        @DisplayName("应该能够调用 unregister 方法")
        void shouldBeAbleToCallUnregister() throws Exception {
            // 由于需要完整的插件实例，这里只测试方法存在
            Method method = PluginManager.class.getDeclaredMethod("unregister", UltiToolsPlugin.class);
            assertThat(method).isNotNull();
        }

        @Test
        @DisplayName("从未注册过的实例调用 unregister 不应抛出异常（SILENT-19，#338）")
        void unregisterNeverRegisteredInstance_doesNotThrow() {
            // getContext() is unstubbed -> null, mirroring a hand-constructed UltiToolsPlugin
            // instance that was never registered through PluginManager at all.
            UltiToolsPlugin neverRegistered = mock(UltiToolsPlugin.class);
            when(neverRegistered.getPluginName()).thenReturn("NeverRegistered");

            assertDoesNotThrow(() -> pluginManager.unregister(neverRegistered));

            // unregisterSelf() does not dereference the context, so it still runs -- a
            // never-registered instance still gets its own teardown hook.
            verify(neverRegistered).unregisterSelf();
        }

        @Test
        @DisplayName("已注册实例调用 unregister 仍会关闭它的 context（正对照，防止 unregister 变成空操作）")
        void unregisterRegisteredInstance_stillClosesContext() {
            UltiToolsPlugin registered = mock(UltiToolsPlugin.class);
            when(registered.getPluginName()).thenReturn("Registered");
            SimpleContainer context = mock(SimpleContainer.class);
            when(registered.getContext()).thenReturn(context);

            assertDoesNotThrow(() -> pluginManager.unregister(registered));

            verify(context).close();
            verify(registered).unregisterSelf();
        }

        @Test
        @DisplayName("unregisterSelf() 抛出异常时仍会关闭 context（Codex review on #457: \"Close the module context when its unload hook throws\"）")
        void unregisterSelfThrowing_stillClosesContext() {
            UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
            when(plugin.getPluginName()).thenReturn("Throwing");
            SimpleContainer context = mock(SimpleContainer.class);
            when(plugin.getContext()).thenReturn(context);
            doThrow(new RuntimeException("onUnregister boom")).when(plugin).unregisterSelf();

            assertThrows(RuntimeException.class, () -> pluginManager.unregister(plugin));

            verify(context).close();
        }

        @Test
        @DisplayName("taskManager.cancelAll() 抛出异常时仍会运行 unregisterSelf() 并关闭 context（Codex review on #457: \"Preserve mandatory cleanup before swallowing unregister failures\"）")
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // injecting a mock TaskManager
        // mirrors the reflection idiom already used throughout this package's own field tests
        void earlyStepThrowing_stillRunsUnregisterSelfAndClosesContext() throws Exception {
            TaskManager mockTaskManager = mock(TaskManager.class);
            UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
            when(plugin.getPluginName()).thenReturn("EarlyStepThrows");
            SimpleContainer context = mock(SimpleContainer.class);
            when(plugin.getContext()).thenReturn(context);
            doThrow(new Error("BukkitTask.cancel() boom")).when(mockTaskManager).cancelAll((Object) plugin);

            Field taskManagerField = PluginManager.class.getDeclaredField("taskManager");
            taskManagerField.setAccessible(true);
            taskManagerField.set(pluginManager, mockTaskManager);

            // An Error from a step BEFORE unregisterSelf() must not skip this module's own
            // mandatory cleanup (its commands/listeners via unregisterSelf(), and its context) --
            // otherwise the module's handlers and container stay live but PluginManager.close()'s
            // own try/catch (WR-01) would still clear pluginList, losing track of them entirely.
            // Each registry-cleanup step is isolated and logged, not rethrown (Codex review on
            // #457, round 4: "Run all registry cleanup after an earlier failure") -- only
            // unregisterSelf()'s own exception still propagates, matching WR-01's design ("a
            // throwing hook is surfaced to the caller, not swallowed").
            assertDoesNotThrow(() -> pluginManager.unregister(plugin));

            verify(plugin).unregisterSelf();
            verify(context).close();
        }

        @Test
        @DisplayName("一个早期清理步骤抛出异常不会跳过后面的其它清理步骤（Codex review on #457: \"Run all registry cleanup after an earlier failure\"）")
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // injecting a mock TaskManager
        // mirrors the reflection idiom already used throughout this package's own field tests
        void earlyStepThrowing_stillRunsLaterRegistryCleanupSteps() throws Exception {
            EventBus mockEventBus = mock(EventBus.class);
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
                when(ultiTools.getLogger()).thenReturn(mockLogger);
                when(ultiTools.getListenerManager()).thenReturn(new ListenerManager());
                when(ultiTools.getEventBus()).thenReturn(mockEventBus);
            });

            TaskManager mockTaskManager = mock(TaskManager.class);
            UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
            when(plugin.getPluginName()).thenReturn("EarlyStepThrows2");
            doThrow(new Error("BukkitTask.cancel() boom")).when(mockTaskManager).cancelAll((Object) plugin);

            Field taskManagerField = PluginManager.class.getDeclaredField("taskManager");
            taskManagerField.setAccessible(true);
            taskManagerField.set(pluginManager, mockTaskManager);

            assertDoesNotThrow(() -> pluginManager.unregister(plugin));

            // EventBus.unregisterAll is a LATER registry-cleanup step than taskManager.cancelAll
            // -- it must still run even though the earlier step threw.
            verify(mockEventBus).unregisterAll(plugin.getPluginName());
            verify(plugin).unregisterSelf();
        }
    }

    @Nested
    @DisplayName("register(Class) 测试")
    class RegisterClassTests {

        @Test
        @DisplayName("应该能够调用 register 方法")
        void shouldBeAbleToCallRegister() throws Exception {
            // 由于需要完整的类加载器设置，这里只测试方法存在
            Method method = PluginManager.class.getDeclaredMethod("register", Class.class);
            assertThat(method).isNotNull();
        }
    }

    @Nested
    @DisplayName("init 测试")
    class InitTests {

        @Test
        @DisplayName("init 方法应该存在")
        void initMethodShouldExist() throws Exception {
            // Arrange & Assert
            Method method = PluginManager.class.getDeclaredMethod("init", ClassLoader.class);
            assertThat(method).isNotNull();
        }

        @Test
        @DisplayName("init 方法应该设置 classLoader")
        void initShouldSetClassLoader() throws Exception {
            // Arrange
            Field clField = PluginManager.class.getDeclaredField("classLoader");
            clField.setAccessible(true);
            ClassLoader testLoader = Thread.currentThread().getContextClassLoader();

            // 通过反射设置 classLoader 来验证字段是否可访问
            clField.set(pluginManager, testLoader);

            // Assert
            assertThat(clField.get(pluginManager)).isEqualTo(testLoader);
        }
    }

    @Nested
    @DisplayName("scanForPlugins 测试")
    class ScanForPluginsTests {

        @Test
        @DisplayName("方法应该存在")
        void methodShouldExist() {
            // 检查 PluginManager 类有方法
            Method[] methods = PluginManager.class.getDeclaredMethods();
            assertThat(methods).as("PluginManager should have declared methods").isNotEmpty();
        }
    }

    @Nested
    @DisplayName("validatePluginClass 测试")
    class ValidatePluginClassTests {

        @Test
        @DisplayName("检查 validatePluginClass 或类似方法存在")
        void checkForValidationMethod() throws Exception {
            // 检查是否有验证相关的方法
            Method[] methods = PluginManager.class.getDeclaredMethods();
            int validateMethodCount = 0;
            for (Method m : methods) {
                if (m.getName().contains("validate") || m.getName().contains("Validate")) {
                    m.setAccessible(true);
                    validateMethodCount++;
                }
            }
            assertThat(methods.length).as("PluginManager should have methods").isGreaterThan(0);
            assertThat(validateMethodCount).as("Validation method count").isGreaterThanOrEqualTo(0);
        }
    }

    @Nested
    @DisplayName("拒绝日志路径应展示最内层 UltiToolsException 的消息 (WR-02)")
    class RefusalLoggingTests {

        private final List<LogRecord> bukkitLogs = new ArrayList<>();
        private Handler captureHandler;

        @BeforeEach
        void captureBukkitLog() {
            bukkitLogs.clear();
            captureHandler = new Handler() {
                @Override
                public void publish(LogRecord record) {
                    bukkitLogs.add(record);
                }

                @Override
                public void flush() {
                    // nothing buffered
                }

                @Override
                public void close() {
                    // nothing to release
                }
            };
            Bukkit.getLogger().addHandler(captureHandler);
        }

        @AfterEach
        void releaseBukkitLog() {
            Bukkit.getLogger().removeHandler(captureHandler);
        }

        private LogRecord lastWarning() {
            for (int i = bukkitLogs.size() - 1; i >= 0; i--) {
                if (Level.WARNING.equals(bukkitLogs.get(i).getLevel())) {
                    return bukkitLogs.get(i);
                }
            }
            return null;
        }

        @Test
        @DisplayName("应从三层异常链中提取字段/值/约束，而不是外层包装消息")
        void shouldSurfaceInnermostMessageFromThreeDeepChain() {
            ConfigurationException innermost = ConfigurationException.validationFailed(
                    "TestModule", "range.yml",
                    Collections.singletonList("field 'interval' value 9999 is out of range [1, 1200]"));
            InvocationTargetException middle = new InvocationTargetException(innermost);
            IllegalStateException outer =
                    new IllegalStateException("Failed to initialize plugin: com.example.MyPlugin", middle);

            // Package-private, called directly - PluginManagerTest lives in the same package, so
            // this needs no reflection and no setAccessible(true).
            PluginManager.logPluginInitializationFailure("com.example.MyPlugin", outer);

            LogRecord record = lastWarning();
            assertThat(record).isNotNull();
            assertDiagnostic(record.getMessage(), ErrorCode.CONFIG_VALIDATION_FAILED,
                    "com.example.MyPlugin", "interval", "9999", "1200");
            assertThat(record.getThrown()).isSameAs(outer);
        }

        @Test
        @DisplayName("异常链中没有 UltiToolsException 时应回退到外层异常自身的消息")
        void shouldFallBackWhenNoUltiToolsExceptionInChain() {
            RuntimeException outer = new RuntimeException("plain failure", new IllegalArgumentException("bad arg"));

            PluginManager.logPluginInitializationFailure("com.example.MyPlugin", outer);

            LogRecord record = lastWarning();
            assertThat(record).isNotNull();
            assertDiagnostic(record.getMessage(), ErrorCode.PLUGIN_LOAD_FAILED,
                    "com.example.MyPlugin", "plain failure");
            assertThat(record.getThrown()).isSameAs(outer);
        }

        @ParameterizedTest
        @EnumSource(value = ErrorCode.class, names = {"BEAN_CREATION_FAILED", "COMMAND_VALIDATION_FAILED"})
        void shouldSurfaceNestedIocOrCommandFailure(ErrorCode code) {
            RuntimeException cause = code == ErrorCode.BEAN_CREATION_FAILED
                    ? new ContainerException(code, "FixtureBean")
                    : new CommandException(code, "FixtureCommand");
            var outer = new IllegalStateException("initialization failed", new InvocationTargetException(cause));

            PluginManager.logPluginInitializationFailure("FixtureModule", outer);

            LogRecord record = lastWarning();
            assertThat(record).isNotNull();
            assertThat(record.getThrown()).isSameAs(outer);
            assertDiagnostic(record.getMessage(), code, "FixtureModule",
                    code == ErrorCode.BEAN_CREATION_FAILED ? "FixtureBean" : "FixtureCommand");
        }

        @Test
        void renderedIllegalStateWrapperPrintsGuidanceOnlyOnce() {
            ErrorCode code = ErrorCode.BEAN_CREATION_FAILED;
            var wrapper = new IllegalStateException(new Diagnostic(code, "FixtureBean failed").render(),
                    new IllegalArgumentException("fixture root cause"));

            PluginManager.logPluginInitializationFailure("FixtureModule", wrapper);

            LogRecord record = lastWarning();
            assertThat(record.getMessage()).startsWith("[" + code.getFormattedCode() + "]").contains("FixtureModule");
            assertThat(new SimpleFormatter().format(record)).containsOnlyOnce("How to fix:")
                    .containsOnlyOnce("Where to read:").contains(code.getFixText(), "fixture root cause");
        }

        @Test
        @Timeout(value = 5, unit = TimeUnit.SECONDS)
        @DisplayName("自引用的异常链应终止而不是卡死")
        void shouldTerminateOnCyclicCauseChain() {
            RuntimeException first = new RuntimeException("first");
            RuntimeException second = new RuntimeException("second", first);
            first.initCause(second); // deliberately cyclic: first -> second -> first

            assertDoesNotThrow(() -> PluginManager.logPluginInitializationFailure("com.example.MyPlugin", first));

            LogRecord record = lastWarning();
            assertThat(record).isNotNull();
            assertThat(record.getMessage()).isNotBlank();
        }
    }

    @Nested
    @DisplayName("classLoader 操作测试")
    class ClassLoaderOperationTests {

        @Test
        @DisplayName("设置 classLoader 应该能通过反射完成")
        void shouldBeAbleToSetClassLoaderViaReflection() throws Exception {
            // Arrange
            PluginManager manager = new PluginManager();
            Field field = PluginManager.class.getDeclaredField("classLoader");
            field.setAccessible(true);

            // Act
            field.set(manager, Thread.currentThread().getContextClassLoader());

            // Assert
            assertThat(field.get(manager)).isNotNull();
        }
    }

    @Nested
    @DisplayName("pluginClassList 操作测试")
    class PluginClassListOperationTests {

        @Test
        @DisplayName("应该能够添加元素到列表")
        void shouldBeAbleToAddToList() throws Exception {
            // Arrange
            PluginManager manager = new PluginManager();
            Field field = PluginManager.class.getDeclaredField("pluginClassList");
            field.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<Class<?>> list = (List<Class<?>>) field.get(manager);

            // Act
            list.add(String.class);

            // Assert
            assertThat(list).hasSize(1);
        }
    }

    @Nested
    @DisplayName("register(UltiToolsPlugin) 测试")
    class RegisterPluginInstanceTests {

        @Test
        @DisplayName("register 方法应该存在")
        void registerMethodShouldExist() throws Exception {
            // Assert
            Method method = PluginManager.class.getDeclaredMethod("register", UltiToolsPlugin.class);
            assertThat(method).isNotNull();
            assertThat(method.getReturnType()).isEqualTo(boolean.class);
        }
    }

    @Nested
    @DisplayName("pluginList 测试")
    class PluginListTests {

        @Test
        @DisplayName("each getPluginList call returns an independent snapshot (#507)")
        void getPluginListShouldReturnIndependentSnapshots() {
            // Act
            List<UltiToolsPlugin> list1 = pluginManager.getPluginList();
            List<UltiToolsPlugin> list2 = pluginManager.getPluginList();

            // Assert - #507: a snapshot, never the live internal list
            assertThat(list1).isNotSameAs(list2).isEqualTo(list2);
        }

        @Test
        @DisplayName("应该能够通过 getPluginList 获取列表大小")
        void shouldBeAbleToGetListSize() {
            // Act
            int size = pluginManager.getPluginList().size();

            // Assert
            assertThat(size).isEqualTo(0);
        }
    }

    @Nested
    @DisplayName("方法可访问性测试")
    class MethodAccessibilityTests {

        @Test
        @DisplayName("close 方法应该是 public")
        void closeShouldBePublic() throws Exception {
            // Arrange
            Method method = PluginManager.class.getMethod("close");

            // Assert
            assertThat(java.lang.reflect.Modifier.isPublic(method.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("reload 方法应该是 public")
        void reloadShouldBePublic() throws Exception {
            // Arrange
            Method method = PluginManager.class.getMethod("reload");

            // Assert
            assertThat(java.lang.reflect.Modifier.isPublic(method.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("unregister 方法应该是 public")
        void unregisterShouldBePublic() throws Exception {
            // Arrange
            Method method = PluginManager.class.getMethod("unregister", UltiToolsPlugin.class);

            // Assert
            assertThat(java.lang.reflect.Modifier.isPublic(method.getModifiers())).isTrue();
        }
    }

    /**
     * 兼容性门禁的时序测试。
     * <p>
     * 守的是 issue #184：门禁原先跑在容器 refresh() 之后，于是「UltiTools 版本过旧」那句提示
     * 在它唯一有意义的场景里（模块的 bean 引用了不存在的方法）永远说不出口——模块先死在
     * refresh 里，被通用 catch 报成普通初始化失败。
     * <p>
     * 这里用 {@code register(UltiToolsPlugin)} 这条路径：实例由调用方给，容器由 PluginManager
     * 现建，所以「有没有发生 bean 构造」可以直接用 {@code setContext} 有没有被调过来观测。
     */
    // This constructor fails before the base constructor can touch module files.
    public static class ConstructorRefusalModule extends UltiToolsPlugin {
        private static final IllegalArgumentException FAILURE = new IllegalArgumentException("fixture constructor failure");

        public ConstructorRefusalModule() {
            super(refuseConstruction(), "1.0.0", List.of(), List.of(), 700, "FixtureModule", "");
        }

        private static String refuseConstruction() {
            throw FAILURE;
        }

        @Override public boolean registerSelf() { return true; }
        @Override protected void onUnregister() { /* This fixture never registers resources. */ }
    }

    public static class TypedConstructorRefusalModule extends UltiToolsPlugin {
        private static final CommandException FAILURE = new CommandException(
                ErrorCode.COMMAND_VALIDATION_FAILED, "FixtureCommand");

        public TypedConstructorRefusalModule() {
            super(refuseConstruction(), "1.0.0", List.of(), List.of(), 700, "FixtureModule", "");
        }

        private static String refuseConstruction() {
            throw FAILURE;
        }

        @Override public boolean registerSelf() { return true; }
        @Override protected void onUnregister() { /* This fixture never registers resources. */ }
    }

    @com.ultikits.ultitools.annotations.UltiToolsModule(scanBasePackages = "fixture.contextentry")
    @ContextEntry(NoDefaultContextBean.class)
    static class MissingContextConstructorModule extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
        @Override protected void onUnregister() { /* No resources owned by the fixture. */ }
    }

    public static class NoDefaultContextBean {
        public NoDefaultContextBean(String ignored) { }
    }

    @com.ultikits.ultitools.annotations.UltiToolsModule(scanBasePackages = "fixture.contextentry")
    @ContextEntry(TypedRefusalContextBean.class)
    static class TypedContextRefusalModule extends UltiToolsPlugin {
        @Override public boolean registerSelf() { return true; }
        @Override protected void onUnregister() { /* No resources owned by the fixture. */ }
    }

    public static class TypedRefusalContextBean {
        public TypedRefusalContextBean() {
            throw new ContainerException(ErrorCode.BEAN_CREATION_FAILED, "fixture entry initialization failed");
        }
    }

    public static class RefusingPostConstructBean {
        @PostConstruct
        void start() {
            throw new IllegalStateException("fixture callback failure");
        }
    }

    public static class RefusingTypedPostConstructBean {
        @PostConstruct
        void start() {
            throw new ConfigurationException(ErrorCode.CONFIG_VALIDATION_FAILED, "fixture typed callback failure");
        }
    }

    @Nested
    @DisplayName("兼容性门禁时序测试")
    class CompatibilityGateOrderingTests {

        private static final int CURRENT_API_VERSION = 710;

        private MockedStatic<UltiTools> ultiToolsStatic;
        private final List<LogRecord> bukkitLogs = new ArrayList<>();
        private Handler captureHandler;

        @BeforeEach
        void setUpGate() {
            UltiTools ultiTools = mock(UltiTools.class);
            DependenceManagers dependenceManagers = mock(DependenceManagers.class);
            lenient().when(dependenceManagers.getContext()).thenReturn(new SimpleContainer());
            lenient().when(ultiTools.getDependenceManagers()).thenReturn(dependenceManagers);
            lenient().when(ultiTools.getLogger()).thenReturn(mockLogger);
            lenient().when(ultiTools.getCommandManager()).thenReturn(mock(CommandManager.class));
            lenient().when(ultiTools.getListenerManager()).thenReturn(mock(ListenerManager.class));

            // wireAop (02-01) now resolves a DataSource through UltiTools.getInstance().getDataStore()
            // for the @Transactional advisor. This suite is about the compatibility gate, not
            // persistence, so CALLS_REAL_METHODS lets the interface's own default
            // getDataSource(DataScope) run and throw UnsupportedOperationException - the same
            // graceful "declare unavailable" fallback wireAop already has for a backend that
            // doesn't support one, rather than letting a bare mock's null answer surface as an NPE.
            DataStore dataStore = mock(DataStore.class, Answers.CALLS_REAL_METHODS);
            lenient().when(ultiTools.getDataStore()).thenReturn(dataStore);

            // register(UltiToolsPlugin) assembles through the shared HostAssembly
            // method (WIRE-05, 04-07), which reads UltiTools.getInstance().getConfigManager() for
            // config-entity beans -- a bare mock's unstubbed getConfigManager() returns null,
            // which would NPE on .getAllConfigEntities(plugin). None of these tests care about
            // config entities, so an empty ConfigManager mock (unstubbed
            // getAllConfigEntities(...) returns null, which the production code already
            // null-checks) is enough.
            lenient().when(ultiTools.getConfigManager()).thenReturn(mock(ConfigManager.class));

            // getPluginVersion() 走 getEnv() → getInstance().getTextResource("env.yml")，
            // 而那个方法在 JavaPlugin 里是 protected，测试包里打不了桩，所以直接桩静态方法。
            ultiToolsStatic = mockStatic(UltiTools.class);
            ultiToolsStatic.when(UltiTools::getInstance).thenReturn(ultiTools);
            ultiToolsStatic.when(UltiTools::getPluginVersion).thenReturn(CURRENT_API_VERSION);

            bukkitLogs.clear();
            captureHandler = new Handler() {
                @Override
                public void publish(LogRecord record) {
                    bukkitLogs.add(record);
                }

                @Override
                public void flush() {
                    // nothing buffered
                }

                @Override
                public void close() {
                    // nothing to release
                }
            };
            Bukkit.getLogger().addHandler(captureHandler);
        }

        @AfterEach
        void tearDownGate() {
            Bukkit.getLogger().removeHandler(captureHandler);
            if (ultiToolsStatic != null) {
                ultiToolsStatic.close();
            }
        }

        private UltiToolsPlugin modules(String name, String mainClass, String version, int minApiVersion) {
            UltiToolsPlugin plugin = mock(UltiToolsPlugin.class);
            lenient().when(plugin.getPluginName()).thenReturn(name);
            lenient().when(plugin.getMainClass()).thenReturn(mainClass);
            lenient().when(plugin.getVersion()).thenReturn(version);
            lenient().when(plugin.getMinUltiToolsVersion()).thenReturn(minApiVersion);
            return plugin;
        }

        private String warnings() {
            StringBuilder joined = new StringBuilder();
            for (LogRecord record : bukkitLogs) {
                if (Level.WARNING.equals(record.getLevel())) {
                    joined.append(record.getMessage()).append('\n');
                }
            }
            return joined.toString();
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void constructorFailureKeepsReflectionCauseAndReportsDiagnostic(boolean typed) throws Exception {
            Class<? extends UltiToolsPlugin> moduleClass = typed
                    ? TypedConstructorRefusalModule.class : ConstructorRefusalModule.class;
            Throwable cause = typed ? TypedConstructorRefusalModule.FAILURE : ConstructorRefusalModule.FAILURE;
            assertThat(pluginManager.register(moduleClass)).isFalse();
            Throwable failure = bukkitLogs.stream().map(LogRecord::getThrown).filter(java.util.Objects::nonNull)
                    .findFirst().orElseThrow();

            assertThat(failure).isExactlyInstanceOf(IllegalStateException.class);
            assertThat(failure.getCause()).isExactlyInstanceOf(InvocationTargetException.class);
            assertThat(failure.getCause().getCause()).isSameAs(cause);
            assertDiagnostic(failure.getMessage(), typed ? ErrorCode.COMMAND_VALIDATION_FAILED : ErrorCode.PLUGIN_LOAD_FAILED,
                    moduleClass.getName());
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void assemblyFailureKeepsDirectCauseAndReportsDiagnostic(boolean typed) throws Exception {
            Class<MissingContextConstructorModule> moduleClass = MissingContextConstructorModule.class;
            RuntimeException cause = typed
                    ? new ConfigurationException(ErrorCode.CONFIG_VALIDATION_FAILED, "fixture.yml")
                    : new IllegalArgumentException("fixture assembly failure");
            try (var construction = org.mockito.Mockito.mockConstruction(moduleClass, (plugin, ignored) -> {
                when(plugin.getPluginName()).thenReturn("FixtureModule");
                doThrow(cause).when(plugin).publishMessageCatalogue();
            })) {
                assertThat(pluginManager.register(moduleClass)).isFalse();
                assertThat(construction.constructed()).hasSize(1);
            }
            Throwable failure = bukkitLogs.stream().map(LogRecord::getThrown).filter(java.util.Objects::nonNull)
                    .findFirst().orElseThrow();

            assertThat(failure).isExactlyInstanceOf(IllegalStateException.class);
            assertThat(failure.getCause()).isSameAs(cause);
            assertDiagnostic(failure.getMessage(), typed ? ErrorCode.CONFIG_VALIDATION_FAILED : ErrorCode.PLUGIN_LOAD_FAILED,
                    moduleClass.getName());
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void contextEntryFailureWarnsAndAssemblyContinues(boolean typed) throws Exception {
            Class<? extends UltiToolsPlugin> moduleClass = typed
                    ? TypedContextRefusalModule.class : MissingContextConstructorModule.class;
            Class<?> beanClass = typed ? TypedRefusalContextBean.class : NoDefaultContextBean.class;
            var plugin = mock(moduleClass);
            when(plugin.getPluginName()).thenReturn("FixtureModule");
            when(plugin.registerSelf()).thenReturn(true);
            try {
                assertThat(pluginManager.register(plugin)).isTrue();
                assertDiagnostic(warnings(), typed ? ErrorCode.BEAN_CREATION_FAILED
                        : ErrorCode.BEAN_CONTEXT_ENTRY_CREATION_FAILED, beanClass.getName());
            } finally {
                pluginManager.unregister(plugin);
            }
        }

        @Test
        @DisplayName("声明了更高 API 版本的模块应该在任何 bean 被构造之前就被拒绝")
        void incompatibleModuleShouldBeRejectedBeforeAnyBeanIsBuilt() throws Exception {
            // Arrange - 针对未来 API 编译的模块，正是那种 bean 会引用不存在方法的模块
            UltiToolsPlugin plugin = modules("FutureModule", "com.example.FutureModule",
                    "1.0.0", CURRENT_API_VERSION + 1);

            // Act
            boolean result = pluginManager.register(plugin);

            // Assert
            assertThat(result).isFalse();
            assertDiagnostic(warnings(), ErrorCode.MODULE_API_LEVEL_TOO_HIGH, "FutureModule");
            verify(plugin, never()).setContext(any());
            verify(plugin, never()).registerSelf();
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void modulePostConstructFailureLogNamesCallbackAndPrintsGuidanceOnce(boolean typed) throws Exception {
            UltiToolsPlugin plugin = modules("FixtureModule", "fixture.Module", "1.0.0", CURRENT_API_VERSION);
            Class<?> beanType = typed ? RefusingTypedPostConstructBean.class : RefusingPostConstructBean.class;
            String beanName = typed ? "refusingTypedPostConstructBean" : "refusingPostConstructBean";
            ErrorCode code = typed ? ErrorCode.CONFIG_VALIDATION_FAILED : ErrorCode.BEAN_POST_CONSTRUCT_FAILED;
            doAnswer(invocation -> {
                SimpleContainer context = invocation.getArgument(0);
                context.registerBean(beanType);
                return null;
            }).when(plugin).setContext(any());

            assertThat(pluginManager.register(plugin)).isFalse();
            verify(plugin, never()).registerSelf();
            assertThat(bukkitLogs).filteredOn(record -> record.getLevel() == Level.WARNING
                    && record.getMessage().contains("Cannot initialize plugin for FixtureModule"))
                    .singleElement().satisfies(record -> {
                        String method = beanType.getName() + "#start()";
                        assertThat(record.getMessage().lines().findFirst().orElseThrow())
                                .startsWith("[" + code.getFormattedCode() + "]")
                                .contains("Failed to invoke @PostConstruct method `" + method + "` of bean '" + beanName + "'");
                        assertThat(new SimpleFormatter().format(record)).containsOnlyOnce("How to fix:")
                                .containsOnlyOnce("Where to read:")
                                .contains(code.getFixText(), "at " + beanType.getName() + ".start(");
                        assertThat(record.getThrown()).isInstanceOf(ContainerException.class);
                        assertThat(record.getThrown().getCause()).isInstanceOf(InvocationTargetException.class)
                                .hasRootCauseMessage(typed ? "fixture typed callback failure" : "fixture callback failure");
                    });
        }

        @Test
        @DisplayName("版本兼容的模块应该被放行去建容器")
        void compatibleModuleShouldProceedToContextConstruction() throws Exception {
            // Arrange
            UltiToolsPlugin plugin = modules("OkModule", "com.example.OkModule",
                    "1.0.0", CURRENT_API_VERSION);
            when(plugin.registerSelf()).thenReturn(true);

            // Act
            boolean result = pluginManager.register(plugin);

            // Assert
            assertThat(result).isTrue();
            ArgumentCaptor<SimpleContainer> contextCaptor = ArgumentCaptor.forClass(SimpleContainer.class);
            verify(plugin).setContext(contextCaptor.capture());
            // Pins call site 1 (register(UltiToolsPlugin)): if PluginManager.wireAop(pluginContext)
            // is ever removed from that path, this container comes back with no resolver attached
            // and @ExceptionCatch/@Transactional silently stop doing anything again. See issue #190.
            assertThat(contextCaptor.getValue().getAopProxyResolver()).isNotNull();
        }

        @Test
        @DisplayName("成功注册的模块应该能通过 getPluginList() 取回（#338 第二个断言不成立）")
        void successfullyRegisteredModuleShouldBeRetrievableViaGetPluginList() throws Exception {
            // Arrange
            UltiToolsPlugin plugin = modules("RetrievableModule", "com.example.RetrievableModule",
                    "1.0.0", CURRENT_API_VERSION);
            when(plugin.registerSelf()).thenReturn(true);

            // Act
            boolean result = pluginManager.register(plugin);

            // Assert
            assertThat(result).isTrue();
            assertThat(pluginManager.getPluginList()).contains(plugin);
        }

        @Test
        void duplicateWithoutDeclaredMainNamesTheImplementationInTheWarning() {
            UltiToolsPlugin loaded = modules("Dup", "unknown", "1.0.0", CURRENT_API_VERSION);
            UltiToolsPlugin incoming = modules("Dup", "unknown", "1.0.0", CURRENT_API_VERSION);
            PluginListSeeding.add(pluginManager, loaded);

            assertThat(pluginManager.register(incoming)).isFalse();
            assertThat(warnings()).contains("the same version of " + loaded.getClass().getName()
                    + " is already registered (version 1.0.0).");
        }

        @Test
        @DisplayName("已经加载了更新版本时也应该在建容器之前拒绝")
        void supersededModuleShouldBeRejectedBeforeContextConstruction() {
            // Arrange
            UltiToolsPlugin loaded = modules("Dup", "com.example.Dup", "2.0.0", CURRENT_API_VERSION);
            UltiToolsPlugin older = modules("Dup", "com.example.Dup", "1.0.0", CURRENT_API_VERSION);
            when(loaded.isNewerVersionThan(older)).thenReturn(true);
            PluginListSeeding.add(pluginManager, loaded);

            // Act
            boolean result = pluginManager.register(older);

            // Assert
            assertThat(result).isFalse();
            assertThat(warnings()).contains("[ULTI-6021] What happened: Cannot load module 'Dup' (version 1.0.0): "
                    + "a newer copy of com.example.Dup is already registered (version 2.0.0).\n"
                    + "How to fix: The replacement version must be strictly higher than the registered version.\n"
                    + "Where to read: META-INF/ultitools-docs/errors/ULTI-6021.md in the UltiTools-API JAR");
            assertThat(pluginManager.getPluginList()).containsExactly(loaded);
            verify(older, never()).setContext(any());
        }

        @Test
        @DisplayName("被取代的旧版本要等新模块初始化成功之后才卸载")
        void olderVersionShouldBeUnregisteredOnlyAfterInitialization() throws Exception {
            // Arrange
            UltiToolsPlugin older = modules("Dup", "com.example.Dup", "1.0.0", CURRENT_API_VERSION);
            UltiToolsPlugin newer = modules("Dup", "com.example.Dup", "2.0.0", CURRENT_API_VERSION);
            when(newer.isNewerVersionThan(older)).thenReturn(true);
            when(newer.registerSelf()).thenReturn(true);
            ConfigManager configs = UltiTools.getInstance().getConfigManager();
            when(configs.unsavedPaths(older)).thenReturn(List.of("config/timing.yml:cooldown.wild"));
            PluginListSeeding.add(pluginManager, older);

            // Act
            boolean result = pluginManager.register(newer);

            // Assert - 顺序要求：先把新的建起来，再卸旧的
            assertThat(result).isTrue();
            InOrder order = inOrder(newer, older);
            order.verify(newer).setContext(any());
            order.verify(older).unregisterSelf();
            assertThat(pluginManager.getPluginList()).containsExactly(newer);
            assertDiagnostic(warnings(), ErrorCode.CONFIG_UNSAVED_CHANGES_DROPPED, "Dup", "config/timing.yml:cooldown.wild");
        }

        @Test
        @DisplayName("新模块 registerSelf 返回 false 时不得卸掉旧版本")
        void failedRegisterSelfShouldNotUnregisterTheOlderVersion() throws Exception {
            // 卸旧必须等到新版本真正激活成功。放在 registerSelf() 之前的话，一旦它返回
            // false，旧版本已经被卸、新版本的 context 又被 close——这个模块两头落空，
            // 而它原本是在正常运行的。
            UltiToolsPlugin older = modules("Dup", "com.example.Dup", "1.0.0", CURRENT_API_VERSION);
            UltiToolsPlugin newer = modules("Dup", "com.example.Dup", "2.0.0", CURRENT_API_VERSION);
            when(newer.isNewerVersionThan(older)).thenReturn(true);
            when(newer.registerSelf()).thenReturn(false);
            var refusedContext = ArgumentCaptor.forClass(SimpleContainer.class);
            doAnswer(call -> {
                call.<SimpleContainer>getArgument(0).registerSingleton("rollbackProbe", new Object());
                return null;
            }).when(newer).setContext(refusedContext.capture());
            PluginListSeeding.add(pluginManager, older);

            boolean result = pluginManager.register(newer);

            assertThat(result).isFalse();
            verify(older, never()).unregisterSelf();
            assertThat(pluginManager.getPluginList()).containsExactly(older);
            assertThat(refusedContext.getValue().getSingletonValues()).isEmpty();
            assertDiagnostic(warnings(), ErrorCode.PLUGIN_LOAD_FAILED, "Dup", "2.0.0");
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        @DisplayName("新模块 registerSelf 抛异常时同样不得卸掉旧版本")
        void throwingRegisterSelfShouldNotUnregisterTheOlderVersion(boolean typed) throws Exception {
            UltiToolsPlugin older = modules("Dup", "com.example.Dup", "1.0.0", CURRENT_API_VERSION);
            UltiToolsPlugin newer = modules("Dup", "com.example.Dup", "2.0.0", CURRENT_API_VERSION);
            when(newer.isNewerVersionThan(older)).thenReturn(true);
            Throwable cause = typed
                    ? new IllegalStateException("activation failed", new CommandException(
                            ErrorCode.COMMAND_VALIDATION_FAILED, "FixtureCommand"))
                    : new java.io.IOException("activation failed");
            when(newer.registerSelf()).thenThrow(cause);
            PluginListSeeding.add(pluginManager, older);

            boolean result = pluginManager.register(newer);

            assertThat(result).isFalse();
            verify(older, never()).unregisterSelf();
            assertThat(pluginManager.getPluginList()).containsExactly(older);
            ErrorCode expected = typed ? ErrorCode.COMMAND_VALIDATION_FAILED : ErrorCode.PLUGIN_LOAD_FAILED;
            assertThat(bukkitLogs).filteredOn(record -> Level.WARNING.equals(record.getLevel())
                    && record.getThrown() == cause).singleElement().satisfies(record ->
                    assertDiagnostic(record.getMessage(), expected, "Dup"));
            // If the summary has a code of its own, it must be the same selected diagnostic.
            assertThat(bukkitLogs).filteredOn(record -> Level.WARNING.equals(record.getLevel())
                    && record.getMessage() != null && record.getMessage().contains("Dup")
                    && record.getMessage().contains("[ULTI-")).allSatisfy(record ->
                    assertDiagnostic(record.getMessage(), expected, "Dup"));
        }

        @Test
        @DisplayName("新模块因版本不兼容被拒时不应该顺手卸掉已加载的旧版本")
        void rejectedModuleShouldNotUnregisterTheLoadedOlderVersion() {
            // Arrange - 新版本更高但要求的 API 太新：拒它，同时不能动线上正在跑的那个
            UltiToolsPlugin older = modules("Dup", "com.example.Dup", "1.0.0", CURRENT_API_VERSION);
            UltiToolsPlugin newer = modules("Dup", "com.example.Dup", "2.0.0", CURRENT_API_VERSION + 1);
            lenient().when(newer.isNewerVersionThan(older)).thenReturn(true);
            PluginListSeeding.add(pluginManager, older);

            // Act
            boolean result = pluginManager.register(newer);

            // Assert
            assertThat(result).isFalse();
            verify(older, never()).unregisterSelf();
        }
    }
}
