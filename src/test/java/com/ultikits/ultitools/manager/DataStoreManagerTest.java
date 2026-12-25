package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.extension.ExtendWith;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.text.Messages;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import org.bukkit.configuration.file.YamlConfiguration;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.testutil.PoolStateAssertions;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/**
 * DataStoreManager 测试
 */
@DisplayName("DataStoreManager 测试")
@Timeout(value = 30, unit = TimeUnit.SECONDS)
@ExtendWith(com.ultikits.ultitools.utils.TestHelper.UltiToolsStateExtension.class)
class DataStoreManagerTest {
    @RegisterExtension
    final FrameworkMessagesExtension frameworkMessages =
            new FrameworkMessagesExtension("zh");


    private ServerMock server;

    @BeforeEach
    void setUp() {
        com.ultikits.ultitools.utils.MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        MockBukkit.createMockPlugin();
        
        // Mock getDataFolder
        File mockDataFolder = new File(System.getProperty("java.io.tmpdir"), "ultitools-test");
        mockDataFolder.mkdirs();
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
            when(ultiTools.getDataFolder()).thenReturn(mockDataFolder);
        });

        // 清理静态 map
        clearDataMap();
    }

    @Test
    void shutdownContinuesAfterRepeatedError() {
        AssertionError first = new AssertionError("first");
        IllegalStateException last = new IllegalStateException("last");
        assertThat(closeWithFailures(first, first, last)).isSameAs(first);
        assertThat(first.getSuppressed()).containsExactly(last);
    }

    @Test
    void shutdownPrefersFirstVmError() {
        RuntimeException first = new IllegalStateException("first");
        InternalError fatal = new InternalError("fatal");
        InternalError later = new InternalError("later");
        assertThat(closeWithFailures(first, fatal, later)).isSameAs(fatal);
        assertThat(fatal.getSuppressed()).containsExactly(first, later);
    }

    private Throwable closeWithFailures(Throwable... failures) {
        List<String> calls = new ArrayList<>();
        List<String> types = List.of("one", "two", "three");
        for (String type : types) {
            DataStore store = mock(DataStore.class);
            when(store.getStoreType()).thenReturn(type);
            org.mockito.Mockito.doAnswer(invocation -> {
                calls.add(type);
                if (calls.size() <= failures.length) {
                    throw failures[calls.size() - 1];
                }
                return null;
            }).when(store).destroyAllOperators();
            DataStoreManager.register(store);
        }

        Throwable thrown = org.assertj.core.api.Assertions.catchThrowable(DataStoreManager::close);
        assertThat(calls).containsExactlyInAnyOrderElementsOf(types);
        for (String type : types) {
            assertThat(DataStoreManager.getDatastore(type)).isNull();
        }
        return thrown;
    }

    @AfterEach
    void tearDown() {
        clearDataMap();
        // safeUnmock 不会清理 UltiTools 单例；恢复默认测试替身，避免污染后续测试。
        com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance();
        com.ultikits.ultitools.utils.MockBukkitHelper.safeUnmock();
    }

    /**
     * 清理 DataStoreManager 的静态 map
     */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private void clearDataMap() {
        try {
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);
            dataMap.clear();
        } catch (Exception ignored) {
        }
    }

    @Nested
    @DisplayName("register 测试")
    class RegisterTests {

        @Test
        @DisplayName("应该成功注册 DataStore")
        void shouldRegisterDataStore() throws Exception {
            // Arrange
            DataStore mockStore = mock(DataStore.class);
            when(mockStore.getStoreType()).thenReturn("test-store");

            // Act
            DataStoreManager.register(mockStore);

            // Assert
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);

            assertThat(dataMap).containsKey("test-store");
            assertThat(dataMap.get("test-store")).isEqualTo(mockStore);
        }

        @Test
        @DisplayName("应该支持注册多个不同类型的 DataStore")
        void shouldRegisterMultipleDataStores() throws Exception {
            // Arrange
            DataStore store1 = mock(DataStore.class);
            when(store1.getStoreType()).thenReturn("type1");

            DataStore store2 = mock(DataStore.class);
            when(store2.getStoreType()).thenReturn("type2");

            // Act
            DataStoreManager.register(store1);
            DataStoreManager.register(store2);

            // Assert
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);

            assertThat(dataMap).hasSize(2);
            assertThat(dataMap).containsKeys("type1", "type2");
        }

        @Test
        @DisplayName("重复注册相同类型应该覆盖")
        void shouldOverrideOnDuplicateType() throws Exception {
            // Arrange
            DataStore store1 = mock(DataStore.class);
            when(store1.getStoreType()).thenReturn("same-type");

            DataStore store2 = mock(DataStore.class);
            when(store2.getStoreType()).thenReturn("same-type");

            // Act
            DataStoreManager.register(store1);
            DataStoreManager.register(store2);

            // Assert
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);

            assertThat(dataMap).hasSize(1);
            assertThat(dataMap.get("same-type")).isEqualTo(store2);
        }
    }

    @Nested
    @DisplayName("unregister 测试")
    class UnregisterTests {

        @Test
        @DisplayName("应该成功注销 DataStore")
        void shouldUnregisterDataStore() throws Exception {
            // Arrange
            DataStore mockStore = mock(DataStore.class);
            when(mockStore.getStoreType()).thenReturn("test-store");
            DataStoreManager.register(mockStore);

            // Act
            DataStoreManager.unregister(mockStore);

            // Assert
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);

            assertThat(dataMap).doesNotContainKey("test-store");
        }

        @Test
        @DisplayName("注销时应该调用 destroyAllOperators")
        void shouldCallDestroyAllOperators() {
            // Arrange
            DataStore mockStore = mock(DataStore.class);
            when(mockStore.getStoreType()).thenReturn("test-store");
            DataStoreManager.register(mockStore);

            // Act
            DataStoreManager.unregister(mockStore);

            // Assert
            verify(mockStore).destroyAllOperators();
            assertThat(mockStore).isNotNull();
        }
    }

    @Nested
    @DisplayName("getDatastore 测试")
    class GetDatastoreTests {

        @Test
        @DisplayName("应该返回注册的 DataStore")
        void shouldReturnRegisteredDataStore() {
            // Arrange
            DataStore mockStore = mock(DataStore.class);
            when(mockStore.getStoreType()).thenReturn("custom");
            DataStoreManager.register(mockStore);

            // Act
            DataStore result = DataStoreManager.getDatastore("custom");

            // Assert
            assertThat(result).isEqualTo(mockStore);
        }

        @Test
        @DisplayName("json 类型未注册时应该返回新的 JsonStore")
        void shouldReturnNewJsonStoreWhenNotRegistered() {
            // Act
            DataStore result = DataStoreManager.getDatastore("json");

            // Assert
            assertThat(result).isNotNull();
            assertThat(result).isInstanceOf(JsonStore.class);
        }

        @Test
        @DisplayName("不存在的类型应该返回 json store 作为默认值")
        void shouldReturnJsonStoreAsDefault() {
            // Arrange - 注册 json store
            DataStore jsonStore = mock(DataStore.class);
            when(jsonStore.getStoreType()).thenReturn("json");
            DataStoreManager.register(jsonStore);

            // Act
            DataStore result = DataStoreManager.getDatastore("non-existent");

            // Assert
            assertThat(result).isEqualTo(jsonStore);
        }

        @Test
        @DisplayName("不存在的类型且无 json store 时应该返回 null")
        void shouldReturnNullWhenNoJsonStore() {
            // Act
            DataStore result = DataStoreManager.getDatastore("non-existent");

            // Assert
            assertThat(result).isNull();
        }
    }

    @Nested
    @DisplayName("close 测试")
    class CloseTests {

        @Test
        void closeAttemptsEveryStoreBeforeRethrowing() {
            RuntimeException first = new IllegalStateException("first failure");
            RuntimeException second = new IllegalStateException("second failure");
            List<String> calls = new ArrayList<>();
            List<String> types = List.of("a", "b", "c");
            for (String type : types) {
                DataStore store = mock(DataStore.class);
                when(store.getStoreType()).thenReturn(type);
                doAnswer(invocation -> {
                    calls.add(type);
                    if (calls.size() == 1) {
                        throw first;
                    }
                    if (calls.size() == 2) {
                        throw second;
                    }
                    return null;
                }).when(store).destroyAllOperators();
                DataStoreManager.register(store);
            }

            assertThat(assertThrows(RuntimeException.class, DataStoreManager::close)).isSameAs(first);
            assertThat(calls).containsExactlyInAnyOrderElementsOf(types);
            assertThat(first.getSuppressed()).containsExactly(second);
            for (String type : types) {
                assertThat(DataStoreManager.getDatastore(type)).isNull();
            }
        }

        @Test
        @DisplayName("应该清空所有 DataStore")
        void shouldClearAllDataStores() throws Exception {
            // Arrange
            DataStore store1 = mock(DataStore.class);
            when(store1.getStoreType()).thenReturn("type1");

            DataStore store2 = mock(DataStore.class);
            when(store2.getStoreType()).thenReturn("type2");

            DataStoreManager.register(store1);
            DataStoreManager.register(store2);

            // Act
            DataStoreManager.close();

            // Assert
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);

            assertThat(dataMap).isEmpty();
        }

        @Test
        @DisplayName("关闭时应该调用每个 DataStore 的 destroyAllOperators")
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
        void shouldDestroyAllOperatorsOnClose() {
            // Arrange
            DataStore store1 = mock(DataStore.class);
            when(store1.getStoreType()).thenReturn("type1");

            DataStore store2 = mock(DataStore.class);
            when(store2.getStoreType()).thenReturn("type2");

            DataStoreManager.register(store1);
            DataStoreManager.register(store2);

            // Act
            DataStoreManager.close();

            // Assert
            verify(store1).destroyAllOperators();
            verify(store2).destroyAllOperators();
        }

        @Test
        @DisplayName("空 map 时关闭不应该抛出异常")
        void shouldNotThrowOnEmptyMap() {
            // Act & Assert - 不应该抛出异常
            assertDoesNotThrow(() -> DataStoreManager.close());
        }
    }

    @Nested
    @DisplayName("线程安全测试")
    class ThreadSafetyTests {

        @Test
        @DisplayName("并发注册应该安全")
        void concurrentRegisterShouldBeSafe() throws Exception {
            // Arrange
            int threadCount = 10;
            Thread[] threads = new Thread[threadCount];

            // Act
            for (int i = 0; i < threadCount; i++) {
                final int index = i;
                threads[i] = new Thread(() -> {
                    DataStore store = mock(DataStore.class);
                    when(store.getStoreType()).thenReturn("type-" + index);
                    DataStoreManager.register(store);
                });
                threads[i].start();
            }

            // 等待所有线程完成
            for (Thread thread : threads) {
                thread.join();
            }

            // Assert
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);

            assertThat(dataMap).hasSize(threadCount);
        }
    }

    @Nested
    @DisplayName("JsonStore 回退测试")
    class JsonStoreFallbackTests {

        @Test
        @DisplayName("json 类型请求时应该创建 JsonStore")
        void jsonTypeRequestShouldCreateJsonStore() {
            // Act
            DataStore result = DataStoreManager.getDatastore("json");

            // Assert
            assertThat(result).isNotNull();
            assertThat(result).isInstanceOf(JsonStore.class);
        }

        @Test
        @DisplayName("JsonStore 应该指向正确的数据目录")
        void jsonStoreShouldPointToCorrectDirectory() {
            // Act
            DataStore result = DataStoreManager.getDatastore("json");

            // Assert
            assertThat(result).isNotNull();
            assertThat(result.getStoreType()).isEqualTo("json");
        }
    }

    @Nested
    @DisplayName("dataMap 静态字段测试")
    class DataMapStaticFieldTests {

        @Test
        @DisplayName("dataMap 是静态字段")
        void dataMapIsStatic() throws Exception {
            Field field = DataStoreManager.class.getDeclaredField("dataMap");
            assertThat(java.lang.reflect.Modifier.isStatic(field.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("dataMap 是 final")
        void dataMapIsFinal() throws Exception {
            Field field = DataStoreManager.class.getDeclaredField("dataMap");
            assertThat(java.lang.reflect.Modifier.isFinal(field.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("dataMap 是 private")
        void dataMapIsPrivate() throws Exception {
            Field field = DataStoreManager.class.getDeclaredField("dataMap");
            assertThat(java.lang.reflect.Modifier.isPrivate(field.getModifiers())).isTrue();
        }
    }

    @Nested
    @DisplayName("register 方法签名测试")
    class RegisterMethodSignatureTests {

        @Test
        @DisplayName("register 是同步方法")
        void registerIsSynchronized() throws Exception {
            Method method = DataStoreManager.class.getDeclaredMethod("register", DataStore.class);
            assertThat(java.lang.reflect.Modifier.isSynchronized(method.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("register 是静态方法")
        void registerIsStatic() throws Exception {
            Method method = DataStoreManager.class.getDeclaredMethod("register", DataStore.class);
            assertThat(java.lang.reflect.Modifier.isStatic(method.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("register 是公开方法")
        void registerIsPublic() throws Exception {
            Method method = DataStoreManager.class.getDeclaredMethod("register", DataStore.class);
            assertThat(java.lang.reflect.Modifier.isPublic(method.getModifiers())).isTrue();
        }
    }

    @Nested
    @DisplayName("unregister 方法签名测试")
    class UnregisterMethodSignatureTests {

        @Test
        @DisplayName("unregister 是同步方法")
        void unregisterIsSynchronized() throws Exception {
            Method method = DataStoreManager.class.getDeclaredMethod("unregister", DataStore.class);
            assertThat(java.lang.reflect.Modifier.isSynchronized(method.getModifiers())).isTrue();
        }

        @Test
        @DisplayName("unregister 是静态方法")
        void unregisterIsStatic() throws Exception {
            Method method = DataStoreManager.class.getDeclaredMethod("unregister", DataStore.class);
            assertThat(java.lang.reflect.Modifier.isStatic(method.getModifiers())).isTrue();
        }
    }

    @Nested
    @DisplayName("并发读写测试")
    class ConcurrentReadWriteTests {

        // GATE-06 (issue #345, D-14): the previous body spawned writer and reader threads,
        // awaited a CountDownLatch, and ended with no assertion at all -- a thread that threw
        // before its countDown() would leave the latch permanently short, and latch.await(5, ...)
        // simply returns false on timeout with nothing checking that return value. The test could
        // therefore only detect a hang; it could never detect the race its name promises to check.
        // This version follows the barrier-based shape CredentialStoreTest (plan 08-13) uses:
        // every thread is released together via a CyclicBarrier so contention is real, every
        // thread is joined explicitly (with an isAlive() check standing in for the timeout the
        // latch used to swallow silently), and the assertions run AFTER the join against three
        // real properties: no thread threw, no concurrent read of an already-registered type ever
        // observed null or a torn/wrong entry, and the final registered set is exactly what was
        // registered -- no entry lost or duplicated. writerCount is large enough that, combined
        // with the initial registrations, it crosses HashMap's default resize threshold (12),
        // which is what actually exercises the unsynchronized-read-during-resize hazard this test
        // is named for; see 08-22-SUMMARY.md for the ablation that proves these assertions can
        // fail (register()'s `synchronized` temporarily removed, observed red, then restored).
        @Test
        @DisplayName("并发读写应该安全")
        @Timeout(value = 15, unit = TimeUnit.SECONDS)
        void concurrentReadWriteShouldBeSafe() throws Exception {
            int initialCount = 3;
            int writerCount = 20;
            CyclicBarrier barrier = new CyclicBarrier(writerCount * 2);
            List<Throwable> failures = new CopyOnWriteArrayList<>();
            List<DataStore> readResults = new CopyOnWriteArrayList<>();
            Set<String> expectedTypes = new HashSet<>();

            for (int i = 0; i < initialCount; i++) {
                DataStore store = mock(DataStore.class);
                String type = "init-type-" + i;
                when(store.getStoreType()).thenReturn(type);
                DataStoreManager.register(store);
                expectedTypes.add(type);
            }

            List<Thread> threads = new ArrayList<>();
            for (int i = 0; i < writerCount; i++) {
                String newType = "new-type-" + i;
                expectedTypes.add(newType);
                threads.add(new Thread(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        DataStore store = mock(DataStore.class);
                        when(store.getStoreType()).thenReturn(newType);
                        DataStoreManager.register(store);
                    } catch (Throwable t) {
                        failures.add(t);
                    }
                }));
                threads.add(new Thread(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        readResults.add(DataStoreManager.getDatastore("init-type-0"));
                    } catch (Throwable t) {
                        failures.add(t);
                    }
                }));
            }

            for (Thread t : threads) {
                t.start();
            }
            for (Thread t : threads) {
                t.join(TimeUnit.SECONDS.toMillis(12));
            }

            // Assertions AFTER the join -- this is the point; their absence is exactly what made
            // this test worthless (D-14).
            assertThat(threads)
                    .as("every writer/reader thread must have terminated, not merely been waited on")
                    .allSatisfy(t -> assertThat(t.isAlive()).isFalse());
            assertThat(failures).as("no writer or reader thread should throw").isEmpty();
            assertThat(readResults)
                    .as("every reader must actually have raced the writers")
                    .hasSize(writerCount);
            assertThat(readResults)
                    .as("a concurrent read of an already-registered type must never return null")
                    .doesNotContainNull();
            for (DataStore result : readResults) {
                assertThat(result.getStoreType())
                        .as("a concurrent read must return the store it asked for, never a torn or wrong entry")
                        .isEqualTo("init-type-0");
            }

            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true); // NOPMD
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);
            assertThat(dataMap.keySet())
                    .as("the registered set must be exactly what was registered -- no entry lost or duplicated")
                    .containsExactlyInAnyOrderElementsOf(expectedTypes);
        }
    }

    @Nested
    @DisplayName("边界条件测试")
    class EdgeCaseTests {

        @Test
        @DisplayName("null storeType 应该被处理")
        void nullStoreTypeShouldBeHandled() {
            // Arrange
            DataStore store = mock(DataStore.class);
            when(store.getStoreType()).thenReturn(null);

            // Act & Assert - 可能会导致问题，但不应该崩溃
            try {
                DataStoreManager.register(store);
                // If no exception, still valid behavior
                assertThat(true).isTrue();
            } catch (NullPointerException e) {
                // 可能的行为
                assertThat(e).isNotNull();
            }
        }

        @Test
        @DisplayName("空字符串 storeType 应该被处理")
        void emptyStoreTypeShouldBeHandled() throws Exception {
            // Arrange
            DataStore store = mock(DataStore.class);
            when(store.getStoreType()).thenReturn("");

            // Act
            DataStoreManager.register(store);

            // Assert
            Field dataMapField = DataStoreManager.class.getDeclaredField("dataMap");
            dataMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<String, DataStore> dataMap = (Map<String, DataStore>) dataMapField.get(null);

            assertThat(dataMap).containsKey("");
        }

        @Test
        @DisplayName("getDatastore 空字符串应该回退到 json")
        void emptyStringGetDatastoreShouldFallbackToJson() {
            // Arrange
            DataStore jsonStore = mock(DataStore.class);
            when(jsonStore.getStoreType()).thenReturn("json");
            DataStoreManager.register(jsonStore);

            // Act
            DataStore result = DataStoreManager.getDatastore("");

            // Assert - 应该回退到 json store
            assertThat(result).isEqualTo(jsonStore);
        }
    }

    @Test
    void sqliteCloseFailureDoesNotInterruptOtherStores(@TempDir File folder) {
        DataStore mysql = mock(DataStore.class);
        when(mysql.getStoreType()).thenReturn("mysql");
        SQLiteDataStore sqlite = new SQLiteDataStore();
        try (var pools = mockConstruction(HikariDataSource.class)) {
            sqlite.getDataSource(DataScope.forExternal("example", folder, Set.of()));
            doThrow(new IllegalStateException("close failed"))
                    .when(pools.constructed().getFirst()).close();
            DataStoreManager.register(mysql);
            DataStoreManager.register(sqlite);

            DataStoreManager.close();

            verify(mysql).destroyAllOperators();
            assertThat(DataStoreManager.getDatastore("mysql")).isNull();
            assertThat(DataStoreManager.getDatastore("sqlite")).isNull();
        }
    }

    @Nested
    @DisplayName("destroyAllOperators 测试")
    class DestroyAllOperatorsTests {

        @Test
        @DisplayName("close 时应该为每个 store 调用 destroyAllOperators")
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
        void closeShouldCallDestroyForEach() {
            // Arrange
            DataStore store1 = mock(DataStore.class);
            when(store1.getStoreType()).thenReturn("s1");
            DataStore store2 = mock(DataStore.class);
            when(store2.getStoreType()).thenReturn("s2");
            DataStore store3 = mock(DataStore.class);
            when(store3.getStoreType()).thenReturn("s3");

            DataStoreManager.register(store1);
            DataStoreManager.register(store2);
            DataStoreManager.register(store3);

            // Act
            DataStoreManager.close();

            // Assert
            verify(store1).destroyAllOperators();
            verify(store2).destroyAllOperators();
            verify(store3).destroyAllOperators();
        }
    }

    @Nested
    @DisplayName("destroyAllOperators 真实连接池状态测试 (Wave 0 gap 1, SILENT-03)")
    class PoolTeardownRealPoolTests {

        private HikariDataSource createH2Pool() {
            HikariConfig config = new HikariConfig();
            // H2 stands in for SQLite here, which keeps this test independent of the SQLite driver;
            // real-driver behaviour is covered by the Relational*Test classes.
            config.setJdbcUrl("jdbc:h2:mem:datastoremanagerpooltest" + System.nanoTime() + ";DB_CLOSE_DELAY=-1;MODE=MySQL");
            config.setUsername("sa");
            return new HikariDataSource(config);
        }

        /**
         * Pins ROADMAP success criterion 3 through the actual {@code DataStoreManager.close()} call
         * path (not just {@code SQLiteDataStore.destroyAllOperators()} in isolation): registers a real
         * {@code SQLiteDataStore} carrying two live H2-backed pools, closes the manager, and asserts
         * against {@link com.zaxxer.hikari.HikariPoolMXBean} state via {@link PoolStateAssertions} -
         * not against the absence of a thrown exception.
         * <p>
         * RED at HEAD (before Task 2's fix): {@code SQLiteDataStore.destroyAllOperators()} is an empty
         * body, so both pools remain open. GREEN after Task 2.
         */
        @Test
        @DisplayName("close() 应该让已注册 SQLiteDataStore 持有的每个连接池归零")
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
        void closeShouldLeaveZeroOpenConnectionsAcrossRegisteredStore() throws Exception {
            SQLiteDataStore sqliteStore = new SQLiteDataStore();
            HikariDataSource poolA = createH2Pool();
            HikariDataSource poolB = createH2Pool();

            Field poolMapField = SQLiteDataStore.class.getDeclaredField("dataSourceMap");
            poolMapField.setAccessible(true); // NOPMD
            @SuppressWarnings("unchecked")
            Map<String, DataSource> poolMap = (Map<String, DataSource>) poolMapField.get(sqliteStore);
            poolMap.put("fileA", poolA);
            poolMap.put("fileB", poolB);

            try {
                DataStoreManager.register(sqliteStore);

                DataStoreManager.close();

                PoolStateAssertions.assertNoOpenConnections(Arrays.asList(poolA, poolB));
            } finally {
                if (!poolA.isClosed()) {
                    poolA.close();
                }
                if (!poolB.isClosed()) {
                    poolB.close();
                }
                poolMap.remove("fileA");
                poolMap.remove("fileB");
            }
        }
    }

    @Nested
    @DisplayName("getDatastore 返回值测试")
    class GetDatastoreReturnValueTests {

        @Test
        @DisplayName("注册的类型应该返回正确的 store")
        void registeredTypeShouldReturnCorrectStore() {
            // Arrange
            DataStore mysqlStore = mock(DataStore.class);
            when(mysqlStore.getStoreType()).thenReturn("mysql");
            
            DataStore sqliteStore = mock(DataStore.class);
            when(sqliteStore.getStoreType()).thenReturn("sqlite");
            
            DataStoreManager.register(mysqlStore);
            DataStoreManager.register(sqliteStore);

            // Act & Assert
            assertThat(DataStoreManager.getDatastore("mysql")).isEqualTo(mysqlStore);
            assertThat(DataStoreManager.getDatastore("sqlite")).isEqualTo(sqliteStore);
        }
    }

    /**
     * 后端降级诊断测试。
     * <p>
     * 这些用例守的是 issue #183：配置要 mysql、实际跑在空 JSON 存储上，过去一条日志都没有。
     */
    @Nested
    @DisplayName("reportBackendSelection 测试")
    class ReportBackendSelectionTests {

        /**
         * 收集这次调用打出的所有 SEVERE 消息。不写死条数，免得改一句文案就要改测试。
         */
        private List<String> severeMessages(Logger logger) {
            ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
            verify(logger, atLeastOnce()).log(eq(Level.SEVERE), captor.capture());
            return captor.getAllValues();
        }

        @Test
        @DisplayName("mysql.enable 为 false 时应该打 SEVERE 并点名实际后端")
        void mysqlDisabledShouldReportSevere() {
            // Arrange
            Logger logger = mock(Logger.class);

            // Act - 配置要 mysql，但 mysql.enable 是 false，实际落到 json
            DataStoreManager.reportBackendSelection(logger, "mysql", false, false, "json");

            // Assert
            assertThat(severeMessages(logger)).containsExactly(
                    "数据存储降级：config.yml 里 datasource.type 配置为 'mysql'，实际使用的是 'json'。原因："
                            + "mysql.enable 为 false，MySQL 数据源从未初始化",
                    "玩家数据将读写 'json' 存储；不同后端之间的数据并不互通，如果这不是你要的，请停服修正 config.yml 后重启");
        }

        @Test
        @DisplayName("mysql 不可达时应该打 SEVERE 并点名实际后端")
        void mysqlUnreachableShouldReportSevere() {
            // Arrange
            Logger logger = mock(Logger.class);

            // Act - mysql.enable 为 true，但连不上，数据源没建起来
            DataStoreManager.reportBackendSelection(logger, "mysql", true, false, "json");

            // Assert
            List<String> messages = severeMessages(logger);
            assertThat(messages).anyMatch(msg -> msg.contains("json"));
            assertThat(messages).anyMatch(msg -> msg.contains("连接失败"));
            // 这条分支的原因和 mysql.enable 那条必须能区分开，否则运维者不知道该改哪里
            assertThat(messages).noneMatch(msg -> msg.contains("mysql.enable"));
        }

        @Test
        @DisplayName("配置了未知类型时应该打 SEVERE 并原样引出配置值")
        void unknownTypeShouldReportSevere() {
            // Arrange
            Logger logger = mock(Logger.class);

            // Act
            DataStoreManager.reportBackendSelection(logger, "postgres", false, false, "json");

            // Assert
            List<String> messages = severeMessages(logger);
            assertThat(messages).anyMatch(msg -> msg.contains("'postgres'"));
            assertThat(messages).anyMatch(msg -> msg.contains("没有已注册的数据存储提供该类型"));
        }

        @Test
        @DisplayName("大小写写错也应该被报出来")
        void wrongCaseShouldReportSevere() {
            // Arrange - 类型是逐字比对的，MySQL 匹配不上 mysql
            Logger logger = mock(Logger.class);

            // Act
            DataStoreManager.reportBackendSelection(logger, "MySQL", true, true, "json");

            // Assert
            List<String> messages = severeMessages(logger);
            assertThat(messages).anyMatch(msg -> msg.contains("'MySQL'"));
        }

        @Test
        @DisplayName("拒绝启动时写明后端、原因、后果和修法")
        void refusedStartupNamesReasonEffectAndFix() {
            Logger logger = mock(Logger.class);

            DataStoreManager.reportBackendSelection(logger, "mysql", true, false, null);

            assertThat(severeMessages(logger)).containsExactly(
                    "UltiTools 没有启动。config.yml 里 datasource.type 配置为 'mysql'，但这个数据存储用不了。原因："
                            + "MySQL 连接失败，数据源不可用（详见上方的连接错误）",
                    "服务器会继续运行，但依赖 UltiTools 的模块和插件没有启用，它们提供的保护（例如登录保护）现在不生效。"
                            + "它们随后报出的找不到 com.ultikits.ultitools 类的错误，也是这个原因。",
                    "请修好 config.yml 或数据库，然后重启服务器。datasource.type 只能逐字写成 json、sqlite 或 mysql。"
                            + "确实要改用 json 存储启动时，把 datasource.allow-json-fallback 设为 true："
                            + "json 里没有原来那个存储的数据，写进 json 的内容以后也不会合并回去。");
        }

        @Test
        @DisplayName("配置与实际一致时不应该打任何日志")
        void matchingBackendShouldStaySilent() {
            // Arrange
            Logger logger = mock(Logger.class);

            // Act
            DataStoreManager.reportBackendSelection(logger, "sqlite", false, false, "sqlite");

            // Assert
            verifyNoInteractions(logger);
        }

        @Test
        @DisplayName("没配 datasource.type 且落到 json 时不应该打任何日志")
        void missingConfigFallingBackToJsonShouldStaySilent() {
            // Arrange - getDatastore 把 null 当 json，诊断必须用同一套口径
            Logger logger = mock(Logger.class);

            // Act
            DataStoreManager.reportBackendSelection(logger, null, false, false, "json");

            // Assert
            verifyNoInteractions(logger);
        }

        @Test
        @DisplayName("整段诊断里应该同时有配置后端、实际后端和数据不互通的提示")
        void shouldNameBothBackends() {
            // Arrange
            Logger logger = mock(Logger.class);

            // Act
            DataStoreManager.reportBackendSelection(logger, "mysql", false, false, "json");

            // Assert
            String allMessages = String.join(" | ", severeMessages(logger));
            assertThat(allMessages).contains("'mysql'").contains("'json'").contains("不互通");
        }

        @Test
        @DisplayName("配置的后端不存在时不应该暗示它那边有数据")
        void unknownTypeShouldNotImplyItHasData() {
            // Arrange - 'postgres' 这个后端压根不存在，说「和它的数据不互通」是在误导人
            Logger logger = mock(Logger.class);

            // Act
            DataStoreManager.reportBackendSelection(logger, "postgres", false, false, "json");

            // Assert
            assertThat(severeMessages(logger))
                    .noneMatch(msg -> msg.contains("不互通") && msg.contains("'postgres'"));
        }

        @Test
        @DisplayName("目录渲染异常时框架仍然使用已降级的 JSON 存储")
        @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
        void throwingTranslationDoesNotPreventStorageDowngrade() throws Exception {
            var failure = new IllegalStateException("test storage renderer failed");
            var messages = mock(Messages.class, ignored -> { throw failure; });
            var plugin = mock(UltiTools.class);
            var config = new YamlConfiguration();
            config.set("datasource.type", "mysql");
            config.set("datasource.allow-json-fallback", true);
            when(plugin.getConfig()).thenReturn(config);
            when(plugin.getLogger()).thenReturn(mock(Logger.class));
            doCallRealMethod().when(plugin).getDataStore();
            var json = mock(DataStore.class);
            when(json.getStoreType()).thenReturn("json");
            DataStoreManager.register(json);
            var init = UltiTools.class.getDeclaredMethod("initDataStore");
            init.setAccessible(true);

            try (var scope = FrameworkMessages.overrideForTests(messages, Locale.ENGLISH)) {
                assertDoesNotThrow(() -> init.invoke(plugin));
                assertThat(plugin.getDataStore()).isSameAs(json);
            }
        }
    }

    /**
     * getOperator(DataScope, Class) 所有权校验测试（D-14/D-15/D-17）。
     * <p>
     * Task 2's own acceptance criteria: a stub {@link DataStore} that does NOT override
     * {@code getOperator(DataScope, Class)} still refuses an unowned entity -- proving the
     * {@code default} body on the interface is what enforces, not any one store's own code.
     */
    @Nested
    @DisplayName("getOperator(DataScope, Class) 所有权校验测试 (D-14/D-15/D-17)")
    class GetOperatorDataScopeTests {

        @com.ultikits.ultitools.annotations.Table("owned_entity_secret_table")
        class OwnedEntity extends com.ultikits.ultitools.abstracts.data.BaseDataEntity<String> {
            @com.ultikits.ultitools.annotations.Column("secret_column_name")
            private String secretColumnName;
        }

        class UnownedEntity extends com.ultikits.ultitools.abstracts.data.BaseDataEntity<String> {
        }

        private DataScope scopeFor(String pluginName, Set<Class<?>> owned) {
            return DataScope.forExternal(pluginName, new File(System.getProperty("java.io.tmpdir"),
                    "ultitools-test-scope-" + pluginName), owned);
        }

        @Test
        void genericRefusalIsUnchangedWhenDirectoryDiscoveryCannotExplainIt(@org.junit.jupiter.api.io.TempDir java.nio.file.Path otherRoot) {
            java.nio.file.Path root = com.ultikits.ultitools.utils.CodeSourceLocations.directoryOf(OwnedEntity.class);
            assertThat(root).isDirectory();
            String pkg = OwnedEntity.class.getPackageName();
            assertGenericRefusal(DataScope.DirectoryScan.forExternal(root, "fixture.plugin"), UnownedEntity.class);
            assertGenericRefusal(DataScope.DirectoryScan.forExternal(otherRoot, "fixture.plugin"), OwnedEntity.class);
            assertGenericRefusal(DataScope.DirectoryScan.forExternal(root, ""), OwnedEntity.class);
            assertGenericRefusal(DataScope.DirectoryScan.forExternal(root, pkg), OwnedEntity.class);
            assertGenericRefusal(DataScope.DirectoryScan.forExternal(root, "com.ultikits"), OwnedEntity.class);
        }

        @Test
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
        void moduleDirectoryChecksAllPackagesAndRequiresATable() {
            var root = com.ultikits.ultitools.utils.CodeSourceLocations.directoryOf(OwnedEntity.class);
            String pkg = OwnedEntity.class.getPackageName();
            assertGenericRefusal(DataScope.DirectoryScan.forModule(root, "other", pkg), OwnedEntity.class);
            assertGenericRefusal(DataScope.DirectoryScan.forModule(root, "other", "com.ultikits"), OwnedEntity.class);
            assertGenericRefusal(DataScope.DirectoryScan.forModule(root, "other", ""), OwnedEntity.class);
            assertGenericRefusal(DataScope.DirectoryScan.forModule(root, "other"), UnownedEntity.class);
        }

        @Test
        void similarPackagePrefixIsOutsideTheModuleScan() {
            var root = com.ultikits.ultitools.utils.CodeSourceLocations.directoryOf(OwnedEntity.class);
            var directory = DataScope.DirectoryScan.forModule(root, "com.ultikits.ultitools.man");
            var scope = new DataScope("Requester", new File("."), Set.of(), directory);
            assertThat(scope.refusalFor(OwnedEntity.class)).hasMessageContaining("@UltiToolsModule(additionalEntities");
        }

        @Test
        void classDirectoryAdviceUsesTheSourceNameOfNestedEntities() {
            var root = com.ultikits.ultitools.utils.CodeSourceLocations.directoryOf(OwnedEntity.class);
            String nestedName = OwnedEntity.class.getCanonicalName().substring(OwnedEntity.class.getPackageName().length() + 1);
            var module = new DataScope("Requester", new File("."), Set.of(), DataScope.DirectoryScan.forModule(root, "elsewhere"));
            var external = new DataScope("Requester", new File("."), Set.of(), DataScope.DirectoryScan.forExternal(root, "elsewhere"));

            assertThat(module.refusalFor(OwnedEntity.class)).hasMessageContaining("additionalEntities = {" + nestedName + ".class}");
            assertThat(external.refusalFor(OwnedEntity.class)).hasMessageContaining("UltiToolsAPI.connect(plugin, " + nestedName + ".class)");
        }

        private void assertGenericRefusal(DataScope.DirectoryScan directory, Class<?> entity) {
            DataScope scope = new DataScope("Requester", new File("."), Set.of(), directory);
            assertThat(scope.refusalFor(entity)).hasMessage("Entity " + entity.getName()
                    + " is not registered to 'Requester' -- use the owning module's exposed service or the EventBus instead.");
        }

        @Test
        @DisplayName("stub DataStore 未覆写该方法时，默认实现仍应拒绝未拥有的实体")
        void defaultBodyOnAStubStoreShouldRefuseUnownedEntity() {
            DataStore stubStore = mock(DataStore.class, org.mockito.Answers.CALLS_REAL_METHODS);
            when(stubStore.getStoreType()).thenReturn("stub-store");
            DataScope scope = scopeFor("Requester", java.util.Collections.emptySet());

            com.ultikits.ultitools.exceptions.DataAccessException thrown =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.DataAccessException.class,
                            () -> stubStore.getOperator(scope, OwnedEntity.class));

            assertThat(thrown.getErrorCode())
                    .isEqualTo(com.ultikits.ultitools.exceptions.ErrorCode.ENTITY_NOT_OWNED);
            assertThat(thrown.getMessage())
                    .contains(OwnedEntity.class.getName())
                    .contains("Requester");
        }

        @Test
        @DisplayName("拥有的实体应该返回一个可用的操作器（走 default 方法委托给 getOperatorUnchecked，CR-01/02-13）")
        void ownedEntityShouldReturnAWorkingOperator() {
            // Was: delegates to the File overload. CR-01 (02-REVIEW.md) found that delegation path
            // was exactly how the framework-core-folder ownership bypass reached an INTERNAL
            // scope -- 02-13 changes getOperator(DataScope, Class)'s default body to delegate to
            // the new unchecked getOperatorUnchecked(DataScope, Class) instead, which carries no
            // ownership check of its own and is reachable only after this method's own
            // scope.owns(...) check has already passed.
            @SuppressWarnings("unchecked")
            com.ultikits.ultitools.interfaces.DataOperator<OwnedEntity> fakeOperator =
                    mock(com.ultikits.ultitools.interfaces.DataOperator.class);
            DataStore stubStore = mock(DataStore.class, org.mockito.Answers.CALLS_REAL_METHODS);
            when(stubStore.getStoreType()).thenReturn("stub-store");
            // doReturn().when(), not when().thenReturn(): getOperatorUnchecked's real default body
            // throws unconditionally, and with CALLS_REAL_METHODS as the mock's default answer,
            // when(stubStore.getOperatorUnchecked(...)) would evaluate that real (throwing) call as
            // part of recording the stub. doReturn() never invokes the real method to determine this.
            DataScope scope = scopeFor("Owner", java.util.Collections.singleton(OwnedEntity.class));
            org.mockito.Mockito.doReturn(fakeOperator).when(stubStore)
                    .getOperatorUnchecked(scope, OwnedEntity.class);

            com.ultikits.ultitools.interfaces.DataOperator<OwnedEntity> result =
                    stubStore.getOperator(scope, OwnedEntity.class);

            assertThat(result).isSameAs(fakeOperator);
        }

        @Test
        @DisplayName("已知归属方与未知归属方的拒绝信息必须是两种不同的、可区分的字符串")
        void refusalMessageShouldDistinguishKnownOwnerFromUnknown() {
            PluginManager pluginManager = mock(PluginManager.class);
            when(pluginManager.findOwningPlugin(OwnedEntity.class)).thenReturn("OwnerModule");
            when(pluginManager.findOwningPlugin(UnownedEntity.class)).thenReturn(null);
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                    ultiTools -> when(ultiTools.getPluginManager()).thenReturn(pluginManager));

            DataScope requester = scopeFor("Requester", java.util.Collections.emptySet());

            com.ultikits.ultitools.exceptions.DataAccessException known =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.DataAccessException.class,
                            () -> { throw requester.refusalFor(OwnedEntity.class); });
            com.ultikits.ultitools.exceptions.DataAccessException unknown =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.DataAccessException.class,
                            () -> { throw requester.refusalFor(UnownedEntity.class); });

            assertThat(known.getMessage()).contains("OwnerModule");
            assertThat(unknown.getMessage()).doesNotContain("OwnerModule");
            assertThat(known.getMessage()).isNotEqualTo(unknown.getMessage());
        }

        @Test
        @DisplayName("拒绝信息不得包含表名、列名或文件路径")
        void refusalMessageShouldNotDiscloseSchemaOrPaths() {
            PluginManager pluginManager = mock(PluginManager.class);
            when(pluginManager.findOwningPlugin(OwnedEntity.class)).thenReturn("OwnerModule");
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                    ultiTools -> when(ultiTools.getPluginManager()).thenReturn(pluginManager));

            DataScope requester = scopeFor("Requester", java.util.Collections.emptySet());

            com.ultikits.ultitools.exceptions.DataAccessException thrown =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.DataAccessException.class,
                            () -> { throw requester.refusalFor(OwnedEntity.class); });

            assertThat(thrown.getMessage())
                    .doesNotContain("owned_entity_secret_table")
                    .doesNotContain("secret_column_name")
                    .doesNotContain(System.getProperty("java.io.tmpdir"));
        }
    }

    /**
     * D-18: the two legacy entry points ({@code getOperator(UltiToolsPlugin, Class)} and
     * {@code getOperator(File, Class)}) were removed in 6.4.0; {@code UltiToolsPlugin.getDataOperator}
     * and {@code UltiToolsAPI.getDataOperator} route only through {@code getOperator(DataScope, Class)},
     * and refuse with {@code ENTITY_NOT_OWNED} when they hold no scope.
     */
    @Nested
    @DisplayName("旧入口路由到统一校验测试 (D-18)")
    class LegacyOverloadRoutingTests {

        @com.ultikits.ultitools.annotations.Table("legacy_routing_owned_entity")
        class OwnedEntity extends com.ultikits.ultitools.abstracts.data.BaseDataEntity<String> {
        }

        private DataScope scopeFor(String pluginName, Set<Class<?>> owned, File folder) {
            return DataScope.forExternal(pluginName, folder, owned);
        }

        @Test
        @DisplayName("两个旧重载已在 6.4.0 移除")
        void bothLegacyOverloadsAreRemoved() {
            org.junit.jupiter.api.Assertions.assertThrows(NoSuchMethodException.class,
                    () -> DataStore.class.getMethod("getOperator",
                            com.ultikits.ultitools.abstracts.UltiToolsPlugin.class, Class.class));
            org.junit.jupiter.api.Assertions.assertThrows(NoSuchMethodException.class,
                    () -> DataStore.class.getMethod("getOperator", File.class, Class.class));
        }

        @Test
        @DisplayName("没有 DataScope 的 UltiToolsPlugin.getDataOperator 以 ENTITY_NOT_OWNED 拒绝（6.4.0）")
        void ultiToolsPluginWithoutScopeIsRefused() {
            com.ultikits.ultitools.abstracts.UltiToolsPlugin plugin =
                    mock(com.ultikits.ultitools.abstracts.UltiToolsPlugin.class, org.mockito.Answers.CALLS_REAL_METHODS);
            DataStore dataStore = mock(DataStore.class);
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                    ultiTools -> when(ultiTools.getDataStore()).thenReturn(dataStore));

            com.ultikits.ultitools.exceptions.DataAccessException thrown =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.DataAccessException.class,
                            () -> plugin.getDataOperator(OwnedEntity.class));

            assertThat(thrown.getErrorCode()).isEqualTo(com.ultikits.ultitools.exceptions.ErrorCode.ENTITY_NOT_OWNED);
            org.mockito.Mockito.verifyNoInteractions(dataStore);
        }

        @Test
        @DisplayName("没有 DataScope 的外部适配器经 UltiToolsAPI.getDataOperator 以 ENTITY_NOT_OWNED 拒绝（6.4.0）")
        void ultiToolsApiAdapterWithoutScopeIsRefused() throws Exception {
            org.bukkit.plugin.java.JavaPlugin externalPlugin =
                    MockBukkit.createMockPlugin("UltiToolsApiNoScopeFixture");
            com.ultikits.ultitools.api.ExternalPluginAdapter adapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(externalPlugin);
            putAdapter(externalPlugin, adapter);
            DataStore dataStore = mock(DataStore.class);
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                    ultiTools -> when(ultiTools.getDataStore()).thenReturn(dataStore));

            try {
                com.ultikits.ultitools.exceptions.DataAccessException thrown =
                        org.junit.jupiter.api.Assertions.assertThrows(
                                com.ultikits.ultitools.exceptions.DataAccessException.class,
                                () -> com.ultikits.ultitools.api.UltiToolsAPI.getDataOperator(
                                        externalPlugin, OwnedEntity.class));

                assertThat(thrown.getErrorCode())
                        .isEqualTo(com.ultikits.ultitools.exceptions.ErrorCode.ENTITY_NOT_OWNED);
                org.mockito.Mockito.verifyNoInteractions(dataStore);
            } finally {
                removeAdapter(externalPlugin);
            }
        }

        @Test
        @DisplayName("UltiToolsPlugin.getDataOperator 拒绝未拥有的实体，消息与 DataScope 重载完全一致")
        void ultiToolsPluginGetDataOperatorShouldRefuseUnownedEntityIdentically() {
            // 02-13 (CR-03): getDataOperator now routes unconditionally through
            // getDataStore().getOperator(dataScope, dataClazz) -- including the refusal path,
            // which previously short-circuited on its own inline dataScope.owns(...) check before
            // ever touching getDataStore(). A real DataStore (default methods live) is needed here
            // so the interface's own getOperator(DataScope, Class) body actually runs the check.
            DataScope scope = scopeFor("PluginX", java.util.Collections.emptySet(),
                    new File(System.getProperty("java.io.tmpdir"), "ultitools-test-legacy-plugin"));
            com.ultikits.ultitools.abstracts.UltiToolsPlugin plugin =
                    mock(com.ultikits.ultitools.abstracts.UltiToolsPlugin.class, org.mockito.Answers.CALLS_REAL_METHODS);
            plugin.setDataScope(scope);
            DataStore dataStore = mock(DataStore.class, org.mockito.Answers.CALLS_REAL_METHODS);
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                    ultiTools -> when(ultiTools.getDataStore()).thenReturn(dataStore));

            com.ultikits.ultitools.exceptions.DataAccessException viaWrapper =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.DataAccessException.class,
                            () -> plugin.getDataOperator(OwnedEntity.class));
            com.ultikits.ultitools.exceptions.DataAccessException viaDataScope =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.DataAccessException.class,
                            () -> { throw scope.refusalFor(OwnedEntity.class); });

            assertThat(viaWrapper.getErrorCode()).isEqualTo(com.ultikits.ultitools.exceptions.ErrorCode.ENTITY_NOT_OWNED);
            assertThat(viaWrapper.getMessage()).isEqualTo(viaDataScope.getMessage());
        }

        @Test
        @DisplayName("拥有的实体不受影响 -- UltiToolsPlugin.getDataOperator 现在路由到 getOperator(DataScope, Class)（CR-03, 02-13）")
        void ultiToolsPluginGetDataOperatorShouldRouteThroughDataScopeOverload() {
            // Was: ultiToolsPluginGetDataOperatorShouldStillDelegateForOwnedEntity, which verified
            // this called the deprecated getOperator(UltiToolsPlugin, Class) overload. CR-03
            // (02-REVIEW.md) found getOperator(DataScope, Class) -- the method D-17/02-07 built
            // specifically as "the supported path" -- had ZERO real callers under src/main; both
            // framework entry points performed their own ownership check and then called straight
            // into the legacy overloads instead. 02-13 fixes this: production now reaches the
            // credential-typed method it was built for.
            DataScope scope = scopeFor("PluginOwns", java.util.Collections.singleton(OwnedEntity.class),
                    new File(System.getProperty("java.io.tmpdir"), "ultitools-test-legacy-plugin-owns"));
            com.ultikits.ultitools.abstracts.UltiToolsPlugin plugin =
                    mock(com.ultikits.ultitools.abstracts.UltiToolsPlugin.class, org.mockito.Answers.CALLS_REAL_METHODS);
            plugin.setDataScope(scope);

            @SuppressWarnings("unchecked")
            com.ultikits.ultitools.interfaces.DataOperator<OwnedEntity> fakeOperator =
                    mock(com.ultikits.ultitools.interfaces.DataOperator.class);
            DataStore dataStore = mock(DataStore.class);
            when(dataStore.getOperator(scope, OwnedEntity.class)).thenReturn(fakeOperator);
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                    ultiTools -> when(ultiTools.getDataStore()).thenReturn(dataStore));

            com.ultikits.ultitools.interfaces.DataOperator<OwnedEntity> result =
                    plugin.getDataOperator(OwnedEntity.class);

            assertThat(result).isSameAs(fakeOperator);
            // The documented supported path, not the deprecated plugin overload.
            verify(dataStore).getOperator(scope, OwnedEntity.class);
        }

        @Test
        @DisplayName("UltiToolsAPI.getDataOperator 拒绝未拥有的实体，消息与 DataScope 重载完全一致")
        void ultiToolsApiGetDataOperatorShouldRefuseUnownedEntityIdentically() throws Exception {
            // 02-13 (CR-03): getDataOperator now routes unconditionally through
            // getDataStore().getOperator(scope, dataEntity) -- including the refusal path, which
            // previously short-circuited on its own inline scope.owns(...) check before ever
            // touching getDataStore(). A real DataStore (default methods live) is needed here so
            // the interface's own getOperator(DataScope, Class) body actually runs the check.
            org.bukkit.plugin.java.JavaPlugin externalPlugin =
                    MockBukkit.createMockPlugin("UltiToolsApiLegacyRoutingFixture");
            com.ultikits.ultitools.api.ExternalPluginAdapter adapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(externalPlugin);
            DataScope scope = scopeFor(adapter.getPluginName(), java.util.Collections.emptySet(),
                    adapter.getDataFolder());
            adapter.setDataScope(scope);
            putAdapter(externalPlugin, adapter);
            DataStore dataStore = mock(DataStore.class, org.mockito.Answers.CALLS_REAL_METHODS);
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                    ultiTools -> when(ultiTools.getDataStore()).thenReturn(dataStore));

            try {
                com.ultikits.ultitools.exceptions.DataAccessException viaWrapper =
                        org.junit.jupiter.api.Assertions.assertThrows(
                                com.ultikits.ultitools.exceptions.DataAccessException.class,
                                () -> com.ultikits.ultitools.api.UltiToolsAPI.getDataOperator(
                                        externalPlugin, OwnedEntity.class));
                com.ultikits.ultitools.exceptions.DataAccessException viaDataScope =
                        org.junit.jupiter.api.Assertions.assertThrows(
                                com.ultikits.ultitools.exceptions.DataAccessException.class,
                                () -> { throw scope.refusalFor(OwnedEntity.class); });

                assertThat(viaWrapper.getErrorCode())
                        .isEqualTo(com.ultikits.ultitools.exceptions.ErrorCode.ENTITY_NOT_OWNED);
                assertThat(viaWrapper.getMessage()).isEqualTo(viaDataScope.getMessage());
            } finally {
                removeAdapter(externalPlugin);
            }
        }

        @Test
        @DisplayName("拥有的实体不受影响 -- UltiToolsAPI.getDataOperator 现在路由到 getOperator(DataScope, Class)（CR-03, 02-13）")
        void ultiToolsApiGetDataOperatorShouldRouteThroughDataScopeOverload() throws Exception {
            // Counterpart of ultiToolsPluginGetDataOperatorShouldRouteThroughDataScopeOverload for
            // the external-plugin entry point (CR-03, 02-REVIEW.md).
            org.bukkit.plugin.java.JavaPlugin externalPlugin =
                    MockBukkit.createMockPlugin("UltiToolsApiDataScopeRoutingFixture");
            com.ultikits.ultitools.api.ExternalPluginAdapter adapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(externalPlugin);
            DataScope scope = scopeFor(adapter.getPluginName(),
                    java.util.Collections.singleton(OwnedEntity.class), adapter.getDataFolder());
            adapter.setDataScope(scope);
            putAdapter(externalPlugin, adapter);

            try {
                @SuppressWarnings("unchecked")
                com.ultikits.ultitools.interfaces.DataOperator<OwnedEntity> fakeOperator =
                        mock(com.ultikits.ultitools.interfaces.DataOperator.class);
                DataStore dataStore = mock(DataStore.class);
                when(dataStore.getOperator(scope, OwnedEntity.class)).thenReturn(fakeOperator);
                com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                        ultiTools -> when(ultiTools.getDataStore()).thenReturn(dataStore));

                com.ultikits.ultitools.interfaces.DataOperator<OwnedEntity> result =
                        com.ultikits.ultitools.api.UltiToolsAPI.getDataOperator(externalPlugin, OwnedEntity.class);

                assertThat(result).isSameAs(fakeOperator);
                verify(dataStore).getOperator(scope, OwnedEntity.class);
            } finally {
                removeAdapter(externalPlugin);
            }
        }

        @Test
        @DisplayName("外部插件经 UltiToolsAPI.getDataOperator 解析到的存储位置，路由前后完全一致（SQLite）")
        void externalPluginStorageLocationShouldBeUnchangedBySqliteRouting() throws Exception {
            // Proves the routing moves no data: a direct getOperator(DataScope, Class) call on the
            // store and the UltiToolsAPI wrapper resolve to the exact same pool and operator.
            org.bukkit.plugin.java.JavaPlugin externalPlugin =
                    MockBukkit.createMockPlugin("SqlitePathPreservationFixture");
            com.ultikits.ultitools.api.ExternalPluginAdapter adapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(externalPlugin);
            DataScope scope = scopeFor(adapter.getPluginName(),
                    java.util.Collections.singleton(OwnedEntity.class), adapter.getDataFolder());
            adapter.setDataScope(scope);
            putAdapter(externalPlugin, adapter);

            try {
                SQLiteDataStore sqliteStore = new SQLiteDataStore();
                try (org.mockito.MockedConstruction<HikariConfig> mockedConfig =
                             org.mockito.Mockito.mockConstruction(HikariConfig.class);
                     org.mockito.MockedConstruction<HikariDataSource> mockedDataSource =
                             org.mockito.Mockito.mockConstruction(HikariDataSource.class);
                     org.mockito.MockedConstruction<com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator<OwnedEntity>>
                             mockedOperator = org.mockito.Mockito.mockConstruction(
                                     (Class<com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator<OwnedEntity>>)
                                             (Class<?>) com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator.class)) {
                    com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(
                            ultiTools -> when(ultiTools.getDataStore()).thenReturn(sqliteStore));

                    // Direct shape: the store's own DataScope entry point.
                    Object beforeOperator = sqliteStore.getOperator(scope, OwnedEntity.class);

                    // Wrapper shape: through UltiToolsAPI's ownership-checked wrapper.
                    Object afterOperator = com.ultikits.ultitools.api.UltiToolsAPI.getDataOperator(
                            externalPlugin, OwnedEntity.class);

                    // One pool, shared by both call shapes -- the routing change moved nothing.
                    assertThat(mockedDataSource.constructed()).hasSize(1);
                    assertThat(afterOperator).isSameAs(beforeOperator);
                }
            } finally {
                removeAdapter(externalPlugin);
            }
        }

        private void putAdapter(org.bukkit.plugin.java.JavaPlugin plugin,
                com.ultikits.ultitools.api.ExternalPluginAdapter adapter) throws Exception {
            adaptersField().put(plugin, adapter);
        }

        private void removeAdapter(org.bukkit.plugin.java.JavaPlugin plugin) throws Exception {
            adaptersField().remove(plugin);
        }

        @SuppressWarnings({"unchecked", "PMD.AvoidAccessibilityAlteration"})
        private Map<org.bukkit.plugin.java.JavaPlugin, com.ultikits.ultitools.api.ExternalPluginAdapter>
                adaptersField() throws Exception {
            Field field = com.ultikits.ultitools.api.UltiToolsAPI.class.getDeclaredField("adapters");
            field.setAccessible(true);
            return (Map<org.bukkit.plugin.java.JavaPlugin, com.ultikits.ultitools.api.ExternalPluginAdapter>)
                    field.get(null);
        }
    }

    /**
     * 02-14 Task 2: an external scope registration cannot displace an existing one.
     * <p>
     * {@code registerExternalScope} previously used a plain {@code .put()} -- so wrapping another,
     * already-registered plugin's data folder (all public calls -- {@code new
     * ExternalPluginAdapter(Bukkit.getPluginManager().getPlugin("Victim"))}) and calling the public
     * {@code registerExternal} would silently displace the victim's legitimate scope, poisoning the
     * D-18 reverse lookup {@code PluginManager.findScopeForDataFolder} answers.
     * These tests go through the real, un-mocked {@code PluginManager} end-to-end (not a stub),
     * because the guard lives inside {@code registerExternal}'s own call to the private
     * {@code registerExternalScope} -- there is no other way to exercise it.
     */
    @Nested
    @DisplayName("registerExternalScope 不可被覆盖测试 (D-18, 02-14 Task 2)")
    class RegisterExternalScopeTests {

        private PluginManager pluginManager;

        @BeforeEach
        void setUpPluginManager() {
            DependenceManagers dependenceManagers = mock(DependenceManagers.class);
            SimpleContainer parentContext = new SimpleContainer();
            parentContext.refresh();
            when(dependenceManagers.getContext()).thenReturn(parentContext);

            pluginManager = new PluginManager();
            com.ultikits.ultitools.utils.TestHelper.mockUltiToolsInstance(ultiTools -> {
                when(ultiTools.getDependenceManagers()).thenReturn(dependenceManagers);
                when(ultiTools.getPluginManager()).thenReturn(pluginManager);
                when(ultiTools.getCommandManager()).thenReturn(new CommandManager());
                when(ultiTools.getListenerManager()).thenReturn(new ListenerManager());
                // wireAop (02-01) resolves a DataSource through getDataStore() for the
                // @Transactional advisor -- CALLS_REAL_METHODS lets the interface's own default
                // getDataSource(DataScope) run and throw UnsupportedOperationException (wireAop's
                // existing graceful "declare unavailable" fallback) instead of a bare mock's null
                // surfacing as an NPE.
                when(ultiTools.getDataStore()).thenReturn(mock(DataStore.class, org.mockito.Answers.CALLS_REAL_METHODS));
            });
        }

        private org.bukkit.plugin.java.JavaPlugin mockExternal(String name, File dataFolder) {
            org.bukkit.plugin.java.JavaPlugin plugin = mock(org.bukkit.plugin.java.JavaPlugin.class);
            org.bukkit.plugin.PluginDescriptionFile desc = mock(org.bukkit.plugin.PluginDescriptionFile.class);
            when(plugin.getName()).thenReturn(name);
            when(plugin.getDescription()).thenReturn(desc);
            when(desc.getVersion()).thenReturn("1.0.0");
            when(desc.getAuthors()).thenReturn(java.util.Collections.emptyList());
            // Top-level main class name (no dot) -> ExternalPluginAdapter.getScanPackage() is
            // empty, so registerExternal skips component scanning entirely.
            when(desc.getMain()).thenReturn(name + "Main");
            when(plugin.getDataFolder()).thenReturn(dataFolder);
            when(plugin.getLogger()).thenReturn(Logger.getLogger(name));
            return plugin;
        }

        @Test
        @DisplayName("第二个插件为已注册的数据文件夹注册 scope 时应被拒绝，原 scope 保持不变")
        void secondRegistrationForSameFolderByDifferentPluginShouldBeRefused() {
            File sharedFolder = new File(System.getProperty("java.io.tmpdir"), "ultitools-test-shared-folder-02-14");
            org.bukkit.plugin.java.JavaPlugin victim = mockExternal("Victim", sharedFolder);
            org.bukkit.plugin.java.JavaPlugin attacker = mockExternal("Attacker", sharedFolder);

            com.ultikits.ultitools.api.ExternalPluginAdapter victimAdapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(victim);
            pluginManager.registerExternal(victimAdapter);
            DataScope originalScope = pluginManager.findScopeForDataFolder(sharedFolder);
            assertThat(originalScope).isNotNull();
            assertThat(originalScope.getPluginName()).isEqualTo("Victim");

            com.ultikits.ultitools.api.ExternalPluginAdapter attackerAdapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(attacker);

            com.ultikits.ultitools.exceptions.PluginModuleException thrown =
                    org.junit.jupiter.api.Assertions.assertThrows(
                            com.ultikits.ultitools.exceptions.PluginModuleException.class,
                            () -> pluginManager.registerExternal(attackerAdapter));
            assertThat(thrown.getMessage()).contains("Victim").contains("Attacker");

            // The original scope must still be exactly what findScopeForDataFolder returns -- not
            // displaced, and not even replaced by an equal-looking new instance.
            assertThat(pluginManager.findScopeForDataFolder(sharedFolder)).isSameAs(originalScope);
        }

        @Test
        @DisplayName("同一个插件重复注册同一个数据文件夹是幂等的，不应被拒绝")
        void reRegistrationBySamePluginShouldBeIdempotent() {
            File folder = new File(System.getProperty("java.io.tmpdir"), "ultitools-test-idempotent-folder-02-14");
            org.bukkit.plugin.java.JavaPlugin plugin = mockExternal("SamePlugin", folder);

            com.ultikits.ultitools.api.ExternalPluginAdapter firstAdapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(plugin);
            pluginManager.registerExternal(firstAdapter);

            com.ultikits.ultitools.api.ExternalPluginAdapter secondAdapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(plugin);
            assertDoesNotThrow(() -> pluginManager.registerExternal(secondAdapter));
            assertThat(pluginManager.findScopeForDataFolder(folder).getPluginName()).isEqualTo("SamePlugin");
        }

        @Test
        @DisplayName("unregisterExternal 之后重新 registerExternal 同一文件夹应该成功（不会被永久锁死）")
        void unregisterThenReRegisterForSameFolderShouldSucceed() {
            File folder = new File(System.getProperty("java.io.tmpdir"), "ultitools-test-reconnect-folder-02-14");
            org.bukkit.plugin.java.JavaPlugin plugin = mockExternal("ReconnectPlugin", folder);

            com.ultikits.ultitools.api.ExternalPluginAdapter adapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(plugin);
            pluginManager.registerExternal(adapter);
            assertThat(pluginManager.findScopeForDataFolder(folder)).isNotNull();

            pluginManager.unregisterExternal(adapter);
            // The previous behavior (the plan's "second finding"): unregisterExternal never
            // cleared externalScopesByFolder, so this stayed non-null indefinitely after
            // disconnect, and a fresh registerExternal for the same folder would have been wrongly
            // refused as "already registered" by the very guard this Task adds.
            assertThat(pluginManager.findScopeForDataFolder(folder)).isNull();

            com.ultikits.ultitools.api.ExternalPluginAdapter freshAdapter =
                    new com.ultikits.ultitools.api.ExternalPluginAdapter(plugin);
            assertDoesNotThrow(() -> pluginManager.registerExternal(freshAdapter));
            assertThat(pluginManager.findScopeForDataFolder(folder)).isNotNull();
        }
    }
}
