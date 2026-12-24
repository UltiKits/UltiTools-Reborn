package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doReturn;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.item.impl.ItemServices;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.scheduling.internal.PaperBackend;
import com.ultikits.ultitools.text.FixedLocaleResolver;
import com.ultikits.ultitools.text.InMemoryMessages;
import com.ultikits.ultitools.text.Messages;

import java.util.Locale;
import java.util.List;
import com.ultikits.ultitools.abstracts.command.BaseCommandExecutor;
import java.util.Optional;
import com.ultikits.ultitools.services.EmailService;
import com.ultikits.ultitools.services.NotificationService;
import com.ultikits.ultitools.services.PlayerLookup;
import com.ultikits.ultitools.services.TeleportService;
import com.ultikits.ultitools.utils.TestHelper;
import com.ultikits.ultitools.utils.VersionComparatorUtil;

import java.util.Comparator;

/**
 * DependenceManagers 测试
 */
@DisplayName("DependenceManagers 测试")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class DependenceManagersTest {

    private AutoCloseable mocks;

    @Mock
    private JavaPlugin mockPlugin;

    @Mock
    private Logger mockLogger;

    static class OptionalNotificationClient {
        @Autowired(required = false)
        private NotificationService notifications;
    }

    @BeforeEach
    void setUp() {
        mocks = MockitoAnnotations.openMocks(this);
        when(mockPlugin.getLogger()).thenReturn(mockLogger);
        when(mockPlugin.getName()).thenReturn("TestPlugin");
    }

    @AfterEach
    void tearDown() throws Exception {
        mocks.close();
    }

    @Test
    void coreServiceFailureLogsCatalogueWarningsAndRetiresScheduler(@TempDir Path dataFolder) throws Exception {
        Path overrides = Files.createDirectory(dataFolder.resolve("messages"));
        Files.writeString(overrides.resolve("en.yml"), "startup: [broken\n");
        Files.writeString(overrides.resolve("legacy.yaml"), "{}");
        UltiTools plugin = mock(UltiTools.class);
        when(plugin.getLogger()).thenReturn(mockLogger);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        PaperBackend backend = mock(PaperBackend.class);
        ScheduledTask pendingReport = mock(ScheduledTask.class);
        when(backend.global(any(), anyLong())).thenReturn(pendingReport);
        IllegalStateException failure = new IllegalStateException("Item service registration failed");
        AtomicReference<Scheduler> installedOwner = new AtomicReference<>();

        try (MockedStatic<PaperBackend> backends = mockStatic(PaperBackend.class);
             MockedStatic<ItemServices> itemServices = mockStatic(ItemServices.class)) {
            backends.when(() -> PaperBackend.live(plugin)).thenReturn(backend);
            itemServices.when(() -> ItemServices.register(any(SimpleContainer.class))).thenAnswer(invocation -> {
                installedOwner.set(FrameworkScheduling.scheduler());
                throw failure;
            });

            assertThatThrownBy(() -> new DependenceManagers(plugin, getClass().getClassLoader())).isSameAs(failure);
            verify(mockLogger).warning(contains("en.yml:"));
            verify(mockLogger).warning(contains("legacy.yaml: Unsupported catalogue extension"));
            assertThatThrownBy(FrameworkScheduling::scheduler).isInstanceOf(IllegalStateException.class);
            verify(pendingReport).cancel();
        } finally {
            Scheduler owner = installedOwner.get();
            if (owner != null) {
                FrameworkScheduling.uninstall(owner);
            }
        }
    }

    @Nested
    @DisplayName("VersionComparator 测试")
    class VersionComparatorTests {

        @Test
        @DisplayName("getVersionComparator 应该返回 VersionComparator")
        void shouldReturnVersionComparator() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();

            // Act
            Comparator<String> comparator = managers.getVersionComparator();

            // Assert
            assertThat(comparator).isNotNull();
            assertThat(comparator).isInstanceOf(Comparator.class);
        }

        @Test
        @DisplayName("多次调用应该返回相同实例")
        void shouldReturnSameInstance() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();

            // Act
            Comparator<String> comp1 = managers.getVersionComparator();
            Comparator<String> comp2 = managers.getVersionComparator();

            // Assert
            assertThat(comp1).isSameAs(comp2);
        }

        @Test
        @DisplayName("VersionComparator 应该能正确比较版本")
        void versionComparatorShouldWork() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            Comparator<String> comparator = managers.getVersionComparator();

            // Act & Assert
            assertThat(comparator.compare("1.0.0", "2.0.0")).isLessThan(0);
            assertThat(comparator.compare("2.0.0", "1.0.0")).isGreaterThan(0);
            assertThat(comparator.compare("1.0.0", "1.0.0")).isEqualTo(0);
        }

        @Test
        @DisplayName("VersionComparator 应该能比较复杂版本号")
        void shouldCompareComplexVersions() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            Comparator<String> comparator = managers.getVersionComparator();

            // Act & Assert
            assertThat(comparator.compare("1.0.0", "1.0.1")).isLessThan(0);
            assertThat(comparator.compare("1.1.0", "1.0.9")).isGreaterThan(0);
            assertThat(comparator.compare("2.0.0", "1.9.9")).isGreaterThan(0);
        }
    }

    @Nested
    @DisplayName("closeContext 测试")
    class CloseContextTests {

        @Test
        @DisplayName("context 为 null 时不应抛出异常")
        void shouldNotThrowWhenContextIsNull() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            setField(managers, "context", null);

            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> managers.closeContext());
        }

        @Test
        @DisplayName("关闭 context 应该正常执行")
        void shouldNotThrowOnClose() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer mockContext = mock(SimpleContainer.class);
            setField(managers, "context", mockContext);

            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> managers.closeContext());
        }
    }

    @Test
    void commandExecutorsDrainBeforeTheRootContainerClosesItsServices() throws Exception {
        DependenceManagers managers = createManagersWithMockedFields();
        SimpleContainer context = mock(SimpleContainer.class);
        BaseCommandExecutor executor = mock(BaseCommandExecutor.class);
        when(context.getSingletonValues()).thenReturn(List.of(executor));
        setField(managers, "context", context);
        managers.closeContext();
        var order = inOrder(executor, context);
        order.verify(executor).awaitAsyncCommands();
        order.verify(context).close();
        assertThat(mockingDetails(context).getInvocations())
                .filteredOn(call -> call.getMethod().getName().equals("close")).hasSize(1);
    }

    @Nested
    @DisplayName("getContext 测试")
    class GetContextTests {

        @Test
        @DisplayName("应该返回设置的 context")
        void shouldReturnContext() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer mockContext = mock(SimpleContainer.class);
            setField(managers, "context", mockContext);

            // Act
            SimpleContainer result = managers.getContext();

            // Assert
            assertThat(result).isEqualTo(mockContext);
        }

        @Test
        @DisplayName("context 为 null 时应返回 null")
        void shouldReturnNullWhenContextIsNull() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            setField(managers, "context", null);

            // Act
            SimpleContainer result = managers.getContext();

            // Assert
            assertThat(result).isNull();
        }
    }

    @Nested
    @DisplayName("静态字段测试")
    class StaticFieldTests {

        @Test
        @DisplayName("getVersionComparator 返回静态 COMPARATOR")
        void versionComparatorIsStaticConstant() throws Exception {
            // getVersionComparator 现在直接返回 VersionComparatorUtil.COMPARATOR
            DependenceManagers managers = createManagersWithMockedFields();
            Comparator<String> comparator = managers.getVersionComparator();
            assertThat(comparator).isSameAs(VersionComparatorUtil.COMPARATOR);
        }
    }

    @Nested
    @DisplayName("边界条件测试")
    class EdgeCaseTests {

        @Test
        @DisplayName("多次关闭 context 不应抛出异常")
        void multipleCloseContextShouldNotThrow() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer mockContext = mock(SimpleContainer.class);
            setField(managers, "context", mockContext);

            // Act & Assert - 多次调用不应该抛出异常
            assertDoesNotThrow(() -> {
                managers.closeContext();
                managers.closeContext();
                managers.closeContext();
            });
        }

    }

    @Nested
    @DisplayName("字段初始化测试")
    class FieldInitializationTests {

        @Test
        @DisplayName("context 字段应该存在")
        void contextFieldShouldExist() throws Exception {
            Field field = DependenceManagers.class.getDeclaredField("context");
            assertThat(field).isNotNull();
        }
    }

    @Nested
    @DisplayName("Getter 注解测试")
    class GetterAnnotationTests {

        @Test
        @DisplayName("getContext 方法应该存在")
        void getContextMethodShouldExist() throws Exception {
            Method method = DependenceManagers.class.getMethod("getContext");
            assertThat(method).isNotNull();
        }

        @Test
        @DisplayName("getVersionComparator 方法应该存在")
        void getVersionComparatorMethodShouldExist() throws Exception {
            Method method = DependenceManagers.class.getMethod("getVersionComparator");
            assertThat(method).isNotNull();
        }
    }

    @Nested
    @DisplayName("SimpleContainer 测试")
    class SimpleContainerTests {

        @Test
        @DisplayName("context 设置为 null 后 getContext 应该返回 null")
        void contextSetToNullShouldReturnNull() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            setField(managers, "context", null);

            // Act
            SimpleContainer result = managers.getContext();

            // Assert
            assertThat(result).isNull();
        }

        @Test
        @DisplayName("closeContext 应该调用 context.close()")
        void closeContextShouldCallClose() throws Exception { // NOPMD - uses Mockito verify()
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer mockContext = mock(SimpleContainer.class);
            setField(managers, "context", mockContext);

            // Act
            managers.closeContext();

            // Assert
            verify(mockContext).close();
        }
    }

    @Nested
    @DisplayName("VersionComparator 测试")
    class VersionComparatorStaticTests {

        @Test
        @DisplayName("应该返回非空的比较器")
        void firstCallShouldReturnNonNull() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();

            // Act
            Comparator<String> result = managers.getVersionComparator();

            // Assert
            assertThat(result).isNotNull();
        }

        @Test
        @DisplayName("多次调用应该返回相同实例")
        void subsequentCallsShouldReturnSameInstance() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();

            // Act
            Comparator<String> first = managers.getVersionComparator();
            Comparator<String> second = managers.getVersionComparator();
            Comparator<String> third = managers.getVersionComparator();

            // Assert
            assertThat(first).isSameAs(second).isSameAs(third);
        }

        @Test
        @DisplayName("应该返回 VersionComparatorUtil.COMPARATOR")
        void shouldReturnStaticComparator() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();

            // Act
            Comparator<String> result = managers.getVersionComparator();

            // Assert
            assertThat(result).isSameAs(VersionComparatorUtil.COMPARATOR);
        }
    }

    @Nested
    @DisplayName("方法可访问性测试")
    class MethodAccessibilityTests {

        @Test
        @DisplayName("closeContext 是公开方法")
        void closeContextIsPublic() throws Exception {
            Method method = DependenceManagers.class.getMethod("closeContext");
            assertThat(java.lang.reflect.Modifier.isPublic(method.getModifiers())).isTrue();
        }
    }

    @Nested
    @DisplayName("字段修饰符测试")
    class FieldModifierTests {

        @Test
        @DisplayName("context 是私有字段")
        void contextIsPrivate() throws Exception {
            Field field = DependenceManagers.class.getDeclaredField("context");
            assertThat(java.lang.reflect.Modifier.isPrivate(field.getModifiers())).isTrue();
        }
    }

    @Nested
    @DisplayName("VersionComparator 功能测试")
    class VersionComparatorFunctionalTests {

        @Test
        @DisplayName("应该能比较带 alpha 后缀的版本")
        void shouldCompareAlphaVersions() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            Comparator<String> comparator = managers.getVersionComparator();

            // Act & Assert - VersionComparator 按字典序比较，不特殊处理后缀
            // "1.0.0-alpha" 与 "1.0.0" 比较结果取决于实现
            int result = comparator.compare("1.0.0-alpha", "1.0.0");
            assertThat(result).isNotEqualTo(0); // 不相等即可
        }

        @Test
        @DisplayName("应该能比较带 beta 后缀的版本")
        void shouldCompareBetaVersions() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            Comparator<String> comparator = managers.getVersionComparator();

            // Act & Assert
            int result = comparator.compare("1.0.0-beta", "1.0.0");
            assertThat(result).isNotEqualTo(0);
        }

        @Test
        @DisplayName("应该能比较带 SNAPSHOT 后缀的版本")
        void shouldCompareSnapshotVersions() throws Exception {
            // Arrange
            DependenceManagers managers = createManagersWithMockedFields();
            Comparator<String> comparator = managers.getVersionComparator();

            // Act & Assert
            int result = comparator.compare("1.0.0-SNAPSHOT", "1.0.0");
            assertThat(result).isNotEqualTo(0);
        }
    }

    @Nested
    @DisplayName("initCoreServices real registration shape (regression: PR #352 UAT)")
    class InitCoreServicesRegistrationTests {
        @TempDir
        Path temporary;

        /**
         * Drives the ACTUAL {@code initCoreServices()} private method -- not a
         * reproduction of lines 70-81 -- so this test fails the moment the real registration shape in
         * {@code DependenceManagers} changes, not just when a copy of it drifts out of sync.
         *
         * <p>Before the identity-dedup fix in {@code SimpleContainer#getOrderedBeansOfType},
         * each of these three {@code getBean(Interface.class)} calls threw
         * {@code ContainerException.ambiguousBeanType}, because the same singleton instance is
         * deliberately registered under two names each ({@code :70-81}) so both a short internal
         * name and the interface FQN resolve it. A test covering only {@code NotificationService}
         * would leave {@code TeleportService} and {@code EmailService} unproven -- all three are
         * broken by the same defect.
         */
        @Test
        @DisplayName("TeleportService, NotificationService and EmailService all resolve by type without a false ambiguity")
        void allThreeAliasedCoreServicesResolveByType() throws Exception {
            // Arrange: a real DependenceManagers instance (constructor bypassed via Unsafe, same
            // as every other test in this file) with a real, un-mocked SimpleContainer -- the
            // ambiguity adjudication under test lives in SimpleContainer, so it must be real.
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer context = new SimpleContainer();
            setField(managers, "context", context);

            // Supply the framework's global context without running its deferred economy report;
            // this test checks service registration and does not have a live Bukkit server.
            Scheduler scheduler = mock(Scheduler.class);
            TaskContext global = mock(TaskContext.class);
            when(scheduler.global()).thenReturn(global);
            FrameworkScheduling.install(scheduler);
            try (ManualScheduler.Engine engine = new ManualScheduler.Engine()) {
                context.registerType(Messages.class, new InMemoryMessages("ultitools",
                        new FixedLocaleResolver(Locale.ENGLISH, Optional.empty())));
                context.registerType(Scheduler.class, engine.scheduler("ultitools"));

                // Act: invoke the real private initCoreServices() method -- the exact
                // code path DependenceManagers' own constructor runs, not a hand-copied
                // reproduction of it.
                Method initCoreServices =
                        DependenceManagers.class.getDeclaredMethod("initCoreServices", UltiTools.class);
                initCoreServices.setAccessible(true); // NOPMD
                UltiTools core = mock(UltiTools.class);
                when(core.getLogger()).thenReturn(Logger.getAnonymousLogger());
                when(core.getDataFolder()).thenReturn(temporary.toFile());
                initCoreServices.invoke(managers, core);

                // Assert: each interface-typed lookup resolves without throwing.
                TeleportService teleportService = assertDoesNotThrow(
                        () -> context.getBean(TeleportService.class),
                        "TeleportService is aliased under two names (:70-71) -- must not be seen as "
                                + "two ambiguous candidates");
                assertThat(teleportService).isNotNull();

                NotificationService notificationService = assertDoesNotThrow(
                        () -> context.getBean(NotificationService.class),
                        "NotificationService must be built lazily from the registered root services");
                assertThat(notificationService).isNotNull();
                assertThat(context.getBean(NotificationService.class)).isSameAs(notificationService);

                PlayerLookup players = context.getBean(PlayerLookup.class);
                assertThat(players).isNotNull();
                SimpleContainer host = new SimpleContainer(context);
                try {
                    assertThat(host.getBean(PlayerLookup.class)).isSameAs(players);
                } finally {
                    host.close();
                }

                EmailService emailService = assertDoesNotThrow(
                        () -> context.getBean(EmailService.class),
                        "EmailService is aliased under two names (:80-81) -- must not be seen as two "
                                + "ambiguous candidates");
                assertThat(emailService).isNotNull();
            } finally {
                FrameworkScheduling.uninstall(scheduler);
                context.close();
            }
        }

        @Test
        void notificationServiceBeforeMessagesAndScheduler_failsThenSucceedsOnceRegistered() throws Exception {
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer context = spy(new SimpleContainer());
            setField(managers, "context", context);
            // Simulate dependency registration occurring later, independently of the text engine's bootstrap.
            doReturn(null).when(context).getBean(Messages.class);
            doReturn(null).when(context).getBean(Scheduler.class);
            Scheduler scheduler = mock(Scheduler.class);
            when(scheduler.global()).thenReturn(mock(TaskContext.class));
            FrameworkScheduling.install(scheduler);
            try (ManualScheduler.Engine engine = new ManualScheduler.Engine()) {
                UltiTools core = mock(UltiTools.class);
                when(core.getLogger()).thenReturn(Logger.getAnonymousLogger());
                when(core.getDataFolder()).thenReturn(temporary.toFile());
                Method initCoreServices = DependenceManagers.class.getDeclaredMethod("initCoreServices", UltiTools.class);
                assertDoesNotThrow(() -> ReflectionUtil.invoke(managers, initCoreServices, core));
                assertThatThrownBy(() -> context.getBean(NotificationService.class))
                        .isInstanceOf(NullPointerException.class).hasMessage("messages");

                InMemoryMessages messages = new InMemoryMessages("ultitools",
                        new FixedLocaleResolver(Locale.ENGLISH, Optional.empty()));
                context.registerType(Messages.class, messages);
                doCallRealMethod().when(context).getBean(Messages.class);
                assertThatThrownBy(() -> context.getBean(NotificationService.class))
                        .isInstanceOf(NullPointerException.class).hasMessage("scheduler");

                context.registerType(Scheduler.class, engine.scheduler("ultitools"));
                doCallRealMethod().when(context).getBean(Scheduler.class);
                NotificationService notification = assertDoesNotThrow(() -> context.getBean(NotificationService.class));
                assertThat(context.getBean(NotificationService.class)).isSameAs(notification);
                SimpleContainer child = new SimpleContainer(context);
                try {
                    assertThat(child.getBean(NotificationService.class)).isSameAs(notification);
                } finally {
                    child.close();
                }
            } finally {
                FrameworkScheduling.uninstall(scheduler);
                context.close();
            }
        }

        @Test
        void optionalInjectionWhenSupplierFails_isObserved() throws Exception {
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer context = spy(new SimpleContainer());
            setField(managers, "context", context);
            doReturn(null).when(context).getBean(Messages.class);
            Scheduler scheduler = mock(Scheduler.class);
            when(scheduler.global()).thenReturn(mock(TaskContext.class));
            FrameworkScheduling.install(scheduler);
            try {
                UltiTools core = mock(UltiTools.class);
                when(core.getLogger()).thenReturn(Logger.getAnonymousLogger());
                when(core.getDataFolder()).thenReturn(temporary.toFile());
                Method initCoreServices = DependenceManagers.class.getDeclaredMethod("initCoreServices", UltiTools.class);
                ReflectionUtil.invoke(managers, initCoreServices, core);
                OptionalNotificationClient client = new OptionalNotificationClient();
                assertThatThrownBy(() -> context.getAutowireCapableBeanFactory().autowireBean(client))
                        .isInstanceOf(NullPointerException.class).hasMessage("messages");
                assertThat(client.notifications).isNull();
            } finally {
                FrameworkScheduling.uninstall(scheduler);
                context.close();
            }
        }

        /**
         * Codex P2, PR #463: {@code paper-plugin.yml} declares an optional server dependency on {@code Vault} itself, not on
         * any economy-providing plugin (e.g. EssentialsX) -- Vault is guaranteed to enable before
         * UltiTools, but an economy plugin has no declared ordering relative to UltiTools at all,
         * and commonly enables after it. Logging {@code EconomyUtils#logStartupState()}'s one-time
         * start-up line synchronously, inside this constructor (itself called early from
         * {@code UltiTools#onEnable()}), would permanently report {@code NO_PROVIDER_REGISTERED}
         * for that ordinary case, even though a provider registers moments later in the same
         * server start-up.
         * <p>
         * Asserts the OBSERVABLE fix directly: the report must be handed to
         * the framework's global context as a deferred task, and must NOT have already logged
         * anything by the time {@code initCoreServices()} returns (the mock scheduler
         * never actually runs the captured task, so any log call caught here can only have
         * happened synchronously, during {@code initCoreServices()} itself).
         */
        @Test
        @DisplayName("logStartupState() is deferred via the framework scheduler, not called synchronously (Codex P2, PR #463)")
        void logStartupStateIsDeferredViaScheduler_notCalledSynchronously() throws Exception {
            DependenceManagers managers = createManagersWithMockedFields();
            SimpleContainer context = new SimpleContainer();
            setField(managers, "context", context);

            Logger mockUltiToolsLogger = spy(Logger.getAnonymousLogger());
            UltiTools mockUltiTools = TestHelper.mockUltiToolsInstance(ultiTools -> {
                when(ultiTools.getLogger()).thenReturn(mockUltiToolsLogger);
                when(ultiTools.getDataFolder()).thenReturn(temporary.toFile());
            });

            Scheduler scheduler = mock(Scheduler.class);
            TaskContext global = mock(TaskContext.class);
            when(scheduler.global()).thenReturn(global);
            FrameworkScheduling.install(scheduler);
            try {

                Method initCoreServices =
                        DependenceManagers.class.getDeclaredMethod("initCoreServices", UltiTools.class);
                initCoreServices.setAccessible(true); // NOPMD
                initCoreServices.invoke(managers, mockUltiTools);

                // The economy start-up report must be handed to the scheduler as a deferred task,
                // not run inline.
                verify(global).run(any(Runnable.class));
                // logStartupState() must not have already logged anything synchronously -- the
                // mock scheduler never runs the captured task, so any call caught here proves it
                // ran too early.
                verify(mockUltiToolsLogger, never()).info(anyString());
                verify(mockUltiToolsLogger, never()).warning(anyString());
            } finally {
                FrameworkScheduling.uninstall(scheduler);
                context.close();
            }
        }
    }

    /**
     * 创建一个带有 mocked 字段的 DependenceManagers 实例
     * 使用 Unsafe 绕过构造函数
     */
    private DependenceManagers createManagersWithMockedFields() throws Exception {
        sun.misc.Unsafe unsafe = getUnsafe();
        return (DependenceManagers) unsafe.allocateInstance(DependenceManagers.class);
    }

    private sun.misc.Unsafe getUnsafe() throws Exception {
        Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true); // NOPMD
        return (sun.misc.Unsafe) f.get(null);
    }

    private void setField(Object obj, String fieldName, Object value) throws Exception {
        Field field = obj.getClass().getDeclaredField(fieldName);
        field.setAccessible(true); // NOPMD
        field.set(obj, value);
    }
}
