package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.AbstractRelationalDataOperator;
import com.ultikits.ultitools.manager.PluginManager;
import com.ultikits.ultitools.testutil.PoolStateAssertions;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.manager.DataScope;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import lombok.EqualsAndHashCode;

/**
 * SQLiteDataStore 完整测试类
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SQLiteDataStore 测试")
class SQLiteDataStoreTest {


    @TempDir
    File tempDir;

    @Mock
    private UltiTools mockUltiTools;

    @Mock
    private UltiToolsPlugin mockPlugin;

    @Mock
    private PluginManager mockPluginManager;

    private MockedStatic<UltiTools> ultiToolsStaticMock;

    @EqualsAndHashCode(callSuper = true)
    @Table("test_data")
    public static class TestDataEntity extends BaseDataEntity<String> {
        @Column("name")
        private String name;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
    }

    @EqualsAndHashCode(callSuper = true)
    @Table("another_data")
    public static class AnotherDataEntity extends BaseDataEntity<String> {
        @Column("value")
        private int value;

        public int getValue() { return value; }
        public void setValue(int value) { this.value = value; }
    }

    @EqualsAndHashCode(callSuper = true)
    @Table("third_data")
    public static class ThirdDataEntity extends BaseDataEntity<String> {
        @Column("label")
        private String label;

        public String getLabel() { return label; }
        public void setLabel(String label) { this.label = label; }
    }

    public static class NoTableAnnotationEntity extends BaseDataEntity<String> {}

    @EqualsAndHashCode(callSuper = true)
    @Table("unowned_entity")
    public static class UnownedEntity extends BaseDataEntity<String> {}

    @BeforeEach
    void setUp() {
        ultiToolsStaticMock = mockStatic(UltiTools.class);
        ultiToolsStaticMock.when(UltiTools::getInstance).thenReturn(mockUltiTools);
        when(mockUltiTools.getDataFolder()).thenReturn(tempDir);
        // dataOperatorMap is instance-scoped since Task 2 (SILENT-03) - each test constructs its own
        // fresh SQLiteDataStore(), so there is no shared static cache left to clear here anymore.

        // Tests mint a real DataScope from the requesting plugin and these entity-owner stubs.
        when(mockUltiTools.getPluginManager()).thenReturn(mockPluginManager);
        when(mockPluginManager.findOwningPlugin(any())).thenAnswer(inv -> mockPlugin.getPluginName());
    }

    @AfterEach
    void tearDown() {
        if (ultiToolsStaticMock != null) {
            ultiToolsStaticMock.close();
        }
    }

    @Test
    @DisplayName("usedFiles names the files that this store opened or could not open, and no other")
    void usedFiles() throws Exception {
        File shop = new File(tempDir, "MyShop");
        File own = new File(tempDir, "OwnFiles");
        Files.createDirectories(own.toPath());
        Files.writeString(own.toPath().resolve("data.db"), "opened by its plugin alone");
        Files.createDirectories(tempDir.toPath().resolve("sqliteDB"));
        Files.writeString(tempDir.toPath().resolve("sqliteDB/broken.db"), "not a database ".repeat(1000));
        SQLiteDataStore store = new SQLiteDataStore();
        List<String> announced = new ArrayList<>();
        store.beforeOpening(data -> announced.add(data.plugin() + " " + Files.exists(data.path())));
        try {
            store.getOperator(newDataScope("wallet", tempDir, TestDataEntity.class), TestDataEntity.class);
            store.getOperator(newDataScope("MyShop", shop, TestDataEntity.class), TestDataEntity.class);
            assertThatThrownBy(() -> store.getOperator(newDataScope("broken", tempDir, TestDataEntity.class), TestDataEntity.class))
                    .isInstanceOf(RuntimeException.class);
            // Wiring a plugin's transactions resolves its file without opening it.
            store.transactionManagerFor(newDataScope("OwnFiles", own, TestDataEntity.class));

            assertThat(store.usedFiles()).containsExactlyInAnyOrder(
                    new StoredData("wallet", null, true, tempDir.toPath().toAbsolutePath().resolve("sqliteDB/wallet.db")),
                    new StoredData("broken", null, true, tempDir.toPath().toAbsolutePath().resolve("sqliteDB/broken.db")),
                    new StoredData("MyShop", null, false, shop.toPath().toAbsolutePath().resolve("data.db")));
            store.getOperator(newDataScope("wallet", tempDir, ThirdDataEntity.class), ThirdDataEntity.class);
            assertThat(announced).as("once each, before the file is opened or created")
                    .containsExactly("wallet false", "MyShop false", "broken true");
        } finally {
            store.destroyAllOperators();
        }
    }

    private static DataScope newDataScope(String name, File folder, Class<?>... owned) throws ReflectiveOperationException {
        var constructor = DataScope.class.getDeclaredConstructor(String.class, File.class, Set.class);
        constructor.setAccessible(true);
        return constructor.newInstance(name, folder, Set.of(owned));
    }

    @Test
    void firstLookupAfterReadJoinsTransaction() {
        when(mockPlugin.getPluginName()).thenReturn("read-first");
        var scope = pluginScope(mockPlugin);
        SQLiteDataStore store = new SQLiteDataStore();
        try {
            var first = store.getOperator(scope, TestDataEntity.class);
            first.transaction(() -> {
                assertThat(first.getAll()).isEmpty();
                store.getOperator(scope, ThirdDataEntity.class).insert(new ThirdDataEntity());
            });
            assertThat(store.getOperator(scope, ThirdDataEntity.class).getAll()).hasSize(1);
        } finally {
            store.destroyAllOperators();
        }
    }

    @Test
    void firstLookupAfterWriteRollsBackAndCanBeRetried() {
        when(mockPlugin.getPluginName()).thenReturn("write-first");
        var scope = pluginScope(mockPlugin);
        SQLiteDataStore store = new SQLiteDataStore();
        try {
            var first = store.getOperator(scope, TestDataEntity.class);
            var manager = store.transactionManagerFor(scope);
            DataOperator<ThirdDataEntity> second;
            manager.begin();
            try {
                first.insert(new TestDataEntity());
                second = store.getOperator(scope, ThirdDataEntity.class);
                second.insert(new ThirdDataEntity());
                assertThat(second.getAll()).hasSize(1);
            } finally {
                manager.rollback();
            }
            assertThat(first.getAll()).isEmpty();
            manager.begin();
            try {
                assertThat(second.getAll()).isEmpty();
                second.insert(new ThirdDataEntity());
            } finally {
                manager.rollback();
            }
            assertThat(second.getAll()).isEmpty();
            var retry = store.getOperator(scope, ThirdDataEntity.class);
            assertThat(retry.getAll()).isEmpty();
            retry.insert(new ThirdDataEntity());
            assertThat(retry.getAll()).hasSize(1);
        } finally {
            store.destroyAllOperators();
        }
    }

    @Test
    void transactionalIdRepairLogsPendingCommit() throws Exception {
        when(mockPlugin.getPluginName()).thenReturn("legacy-ids");
        var scope = pluginScope(mockPlugin);
        SQLiteDataStore store = new SQLiteDataStore();
        Logger logger = Logger.getLogger(AbstractRelationalDataOperator.class.getName());
        Handler capture = mock(Handler.class);
        logger.addHandler(capture);
        try {
            try (var connection = store.getDataSource(scope).getConnection();
                 var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE third_data (id TEXT PRIMARY KEY, label TEXT)");
                statement.execute("INSERT INTO third_data (label) VALUES ('legacy')");
            }
            var manager = store.transactionManagerFor(scope);
            manager.begin();
            try {
                var rows = store.getOperator(scope, ThirdDataEntity.class);
                assertThat(rows.getAll().getFirst().getId()).isNotNull();
            } finally {
                manager.rollback();
            }
            verify(capture).publish(argThat(record -> record.getMessage().contains("third_data")
                    && record.getMessage().contains("pending transaction commit")));
        } finally {
            logger.removeHandler(capture);
            store.destroyAllOperators();
        }
    }

    private DataSource createH2DataSource() {
        HikariConfig config = new HikariConfig();
        // Use H2 in MySQL compatibility mode for backtick support
        config.setJdbcUrl("jdbc:h2:mem:sqlitestoretest" + System.nanoTime() + ";DB_CLOSE_DELAY=-1;MODE=MySQL");
        config.setUsername("sa");
        // 刻意不调用 setPassword：内存库首次连接时就以「无口令」创建，
        // 传一个空字符串反而会被静态分析当成硬编码口令（Codacy/Opengrep 的
        // Semgrep_java_password_rule-HardcodePassword）。这里没有凭据可言。
        return new HikariDataSource(config);
    }

    @Nested
    @DisplayName("getOperator 测试")
    class GetOperatorTests {

        @Test
        @DisplayName("应该成功获取带 @Table 注解的实体的 DataOperator")
        void shouldGetOperatorForAnnotatedEntity() {
            // Arrange - dataOperatorMap is instance-scoped and keyed by a private composite type
            // since Task 2 (SILENT-03), so this drives the real getOperator() path with
            // HikariConfig/HikariDataSource/SQLiteDataOperator construction mocked out, so the test
            // needs no real driver or database file - see PoolStateTests.
            when(mockPlugin.getPluginName()).thenReturn("annotated-entity-plugin");
            SQLiteDataStore store = new SQLiteDataStore();

            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedDataSource = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {
                // Act
                DataOperator<TestDataEntity> operator = store.getOperator(pluginScope(mockPlugin), TestDataEntity.class);

                // Assert
                assertThat(operator).isNotNull();
                assertThat(mockedOperator.constructed()).hasSize(1);
                assertThat(operator).isSameAs(mockedOperator.constructed().get(0));
            }
        }

        @Test
        @DisplayName("#823: the pool takes its connections only from the busy-wait data source, with no dead URL or driver settings")
        void poolIsConfiguredOnlyThroughTheBusyWaitDataSource() {
            when(mockPlugin.getPluginName()).thenReturn("pool-config-plugin");
            SQLiteDataStore store = new SQLiteDataStore();

            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedDataSource = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {
                store.getOperator(pluginScope(mockPlugin), TestDataEntity.class);

                assertThat(mockedConfig.constructed()).hasSize(1);
                HikariConfig config = mockedConfig.constructed().get(0);
                // Hikari ignores jdbcUrl and driverClassName once a data source is set, so setting
                // them would be configuration that silently has no effect.
                verify(config).setDataSource(any(SQLiteBusyDataSource.class));
                verify(config, never()).setJdbcUrl(any());
                verify(config, never()).setDriverClassName(any());
            }
        }

        @Test
        @DisplayName("GATE-05 group two (08-21): should throw DataAccessException when the entity has no @Table annotation")
        void shouldThrowExceptionForEntityWithoutTableAnnotation() {
            // Arrange
            SQLiteDataStore store = new SQLiteDataStore();

            // Act & Assert
            // GATE-05 group two (08-21): tightened from RuntimeException to the typed
            // DataAccessException this site now throws, plus its DATA_ENTITY_INVALID code.
            assertThatThrownBy(() -> store.getOperator(pluginScope(mockPlugin), NoTableAnnotationEntity.class))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("No Table annotation is presented!")
                .extracting(t -> ((DataAccessException) t).getErrorCode())
                .isEqualTo(ErrorCode.DATA_ENTITY_INVALID);
        }

        @Test
        @DisplayName("应该返回缓存的 DataOperator 实例")
        void shouldReturnCachedOperator() {
            // Arrange
            when(mockPlugin.getPluginName()).thenReturn("cached-operator-plugin");
            SQLiteDataStore store = new SQLiteDataStore();

            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedDataSource = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {
                // Act
                DataOperator<TestDataEntity> operator1 = store.getOperator(pluginScope(mockPlugin), TestDataEntity.class);
                DataOperator<TestDataEntity> operator2 = store.getOperator(pluginScope(mockPlugin), TestDataEntity.class);

                // Assert
                assertThat(operator1).isSameAs(operator2);
                assertThat(mockedOperator.constructed()).hasSize(1);
            }
        }

        @Test
        @DisplayName("应该为不同的实体类返回不同的 DataOperator")
        void shouldReturnDifferentOperatorsForDifferentEntities() {
            // Arrange
            when(mockPlugin.getPluginName()).thenReturn("different-entities-plugin");
            SQLiteDataStore store = new SQLiteDataStore();

            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedDataSource = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {
                // Act
                DataOperator<TestDataEntity> operator1 = store.getOperator(pluginScope(mockPlugin), TestDataEntity.class);
                DataOperator<AnotherDataEntity> operator2 = store.getOperator(pluginScope(mockPlugin), AnotherDataEntity.class);

                // Assert
                assertThat(operator1).isNotSameAs(operator2);
                assertThat(mockedOperator.constructed()).hasSize(2);
                // Both entity classes are backed by the same .db file (same plugin) -> one pool.
                assertThat(mockedDataSource.constructed()).hasSize(1);
            }
        }
    }

    @Nested
    @DisplayName("连接池状态测试 (Wave 0 gap 1, SILENT-03)")
    class PoolStateTests {

        /**
         * Pins the pool-per-file defect described in 02-VALIDATION.md's Wave 0 requirements: before SILENT-03,
         * the internal module path ({@code UltiToolsPlugin#getDataOperator}) cached by entity class only, so each new entity
         * class for the same plugin (same backing .db file) triggers its own {@code new
         * HikariConfig()}/{@code new HikariDataSource(config)} pair. Both are intercepted with
         * {@code mockConstruction} so the SQLite JDBC driver is never touched: the test counts pool
         * constructions without depending on a real driver or creating a database file. Real-driver
         * behaviour is covered by the {@code Relational*Test} classes.
         * <p>
         * RED at HEAD (before Task 2's fix): 3 entity classes -&gt; 3 pool constructions. GREEN after
         * Task 2 re-keys the pool map by backing-file path with {@code computeIfAbsent}.
         */
        @Test
        @DisplayName("同一 .db 文件的多个实体类应该只创建一个连接池")
        void shouldShareOnePoolAcrossEntitiesInSameFile() {
            when(mockPlugin.getPluginName()).thenReturn("pool-state-plugin");
            SQLiteDataStore store = new SQLiteDataStore();

            // SQLiteDataOperator's constructor eagerly runs a CREATE TABLE against the DataSource it
            // is given; mocking its construction too keeps this test about pool *count*, not about
            // whether a mocked DataSource can serve a real connection.
            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedConstruction = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {
                store.getOperator(pluginScope(mockPlugin), TestDataEntity.class);
                store.getOperator(pluginScope(mockPlugin), AnotherDataEntity.class);
                store.getOperator(pluginScope(mockPlugin), ThirdDataEntity.class);

                assertThat(mockedConstruction.constructed())
                        .as("expected 1 pool for 3 entity classes backed by the same .db file, found %d",
                                mockedConstruction.constructed().size())
                        .hasSize(1);
            }
        }

        /**
         * Pins the empty-body {@code destroyAllOperators()} defect: at HEAD it does nothing, so pools
         * it is handed stay open. Seeds the pool map reflectively with real, H2-backed pools (not
         * SQLite - the driver is unavailable in tests) so this observes real
         * {@link com.zaxxer.hikari.HikariPoolMXBean} state via {@link PoolStateAssertions}, not merely
         * the absence of a thrown exception.
         * <p>
         * RED at HEAD (before Task 2's fix): pools remain open. GREEN after Task 2 makes teardown
         * actually close what it holds.
         */
        @Test
        @DisplayName("destroyAllOperators 应该关闭它持有的每一个连接池")
        @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert")
        void destroyAllOperatorsShouldCloseEveryPool() throws Exception {
            SQLiteDataStore store = new SQLiteDataStore();
            HikariDataSource poolA = (HikariDataSource) createH2DataSource();
            HikariDataSource poolB = (HikariDataSource) createH2DataSource();

            Field poolMapField = SQLiteDataStore.class.getDeclaredField("dataSourceMap");
            poolMapField.setAccessible(true); // NOPMD
            @SuppressWarnings("unchecked")
            Map<String, DataSource> poolMap = (Map<String, DataSource>) poolMapField.get(store);
            poolMap.put("fileA", poolA);
            poolMap.put("fileB", poolB);

            try {
                store.destroyAllOperators();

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

        /**
         * Same defect as {@link #shouldShareOnePoolAcrossEntitiesInSameFile()}, but through a real,
         * live pool instead of a construction count -- pre-seeds a real H2-backed pool at the exact
         * canonical path {@code getOperator} will resolve to for this plugin, so {@code poolFor}'s
         * {@code computeIfAbsent} finds it already cached and never attempts a real
         * {@code jdbc:sqlite:} connection. This lets {@link SQLiteDataOperator} run its real {@code
         * CREATE TABLE} against the pool, and lets {@link PoolStateAssertions#assertTotalConnections}
         * assert against genuine {@link com.zaxxer.hikari.HikariPoolMXBean} state, per this plan's
         * acceptance criteria.
         */
        @Test
        @DisplayName("同一 .db 文件的多个实体类应该共享同一个连接池的真实连接")
        void shouldReportRealPoolConnectionsSharedAcrossEntities() throws Exception {
            when(mockPlugin.getPluginName()).thenReturn("real-pool-plugin");
            File dataFolder = new File(tempDir, "sqliteDB");
            dataFolder.mkdirs();
            String dbPath = new File(dataFolder, "real-pool-plugin.db").getCanonicalPath();

            HikariConfig config = new HikariConfig();
            config.setJdbcUrl("jdbc:h2:mem:realpooltest" + System.nanoTime() + ";DB_CLOSE_DELAY=-1;MODE=MySQL");
            config.setUsername("sa");
            config.setMinimumIdle(0);
            config.setMaximumPoolSize(10);
            HikariDataSource realPool = new HikariDataSource(config);

            SQLiteDataStore store = new SQLiteDataStore();
            Field poolMapField = SQLiteDataStore.class.getDeclaredField("dataSourceMap");
            poolMapField.setAccessible(true); // NOPMD
            @SuppressWarnings("unchecked")
            Map<String, DataSource> poolMap = (Map<String, DataSource>) poolMapField.get(store);
            poolMap.put(dbPath, realPool);

            try {
                // Each getOperator() call runs a CREATE TABLE that borrows a connection from the pool
                // and returns it; sequential (non-concurrent) borrow/return cycles against the same
                // pool settle on one physical connection, so this observes real
                // HikariPoolMXBean.getTotalConnections() state - not a construction count and not the
                // absence of a thrown exception.
                DataOperator<TestDataEntity> op1 = store.getOperator(pluginScope(mockPlugin), TestDataEntity.class);
                DataOperator<AnotherDataEntity> op2 = store.getOperator(pluginScope(mockPlugin), AnotherDataEntity.class);
                DataOperator<ThirdDataEntity> op3 = store.getOperator(pluginScope(mockPlugin), ThirdDataEntity.class);

                assertThat(op1).isNotNull();
                assertThat(op2).isNotNull();
                assertThat(op3).isNotNull();
                assertThat(poolMap).hasSize(1);
                PoolStateAssertions.assertTotalConnections(realPool, 1);
            } finally {
                poolMap.remove(dbPath);
                realPool.close();
            }
        }
    }

    @Nested
    @DisplayName("getStoreType 测试")
    class GetStoreTypeTests {

        @Test
        @DisplayName("应该返回 sqlite")
        void shouldReturnSqlite() {
            // Arrange
            SQLiteDataStore store = new SQLiteDataStore();

            // Act
            String storeType = store.getStoreType();

            // Assert
            assertThat(storeType).isEqualTo("sqlite");
        }
    }

    /**
     * getOperator(DataScope, Class) 所有权测试（D-14/D-17）。{@code SQLiteDataStore} 没有覆写
     * 这个新方法（不在本计划的 files_modified 范围内），所以这里验证的是它从 {@code DataStore}
     * 接口继承来的 default 方法本身在真实存储实现上依然生效——不是只在 stub 上生效。
     * <p>
     * {@link com.ultikits.ultitools.manager.DataScope#forExternal} 对 {@code manager} 包之外
     * 是包私有的（D-17 的不可伪造凭证设计），因此这里通过反射构造 scope，与
     * {@code PluginManagerClassScanningTest} 里访问私有方法的既有做法一致。
     */
    @Nested
    @DisplayName("getOperator(DataScope, Class) 所有权测试 (D-14, 继承自 DataStore 的 default 方法)")
    class GetOperatorDataScopeTests {

        @Test
        @DisplayName("继承的 default 方法应该拒绝未拥有的实体")
        void shouldRefuseUnownedEntity() throws ReflectiveOperationException {
            SQLiteDataStore store = new SQLiteDataStore();
            com.ultikits.ultitools.manager.DataScope scope =
                    buildScope("Requester", java.util.Collections.emptySet());

            assertThatThrownBy(() -> store.getOperator(scope, TestDataEntity.class))
                    .isInstanceOf(DataAccessException.class)
                    .extracting(e -> ((DataAccessException) e).getErrorCode())
                    .isEqualTo(ErrorCode.ENTITY_NOT_OWNED);
        }

        @Test
        @DisplayName("继承的 default 方法应该为拥有的实体返回一个真实可用的操作器")
        void shouldReturnWorkingOperatorForOwnedEntity() throws ReflectiveOperationException {
            SQLiteDataStore store = new SQLiteDataStore();
            com.ultikits.ultitools.manager.DataScope scope =
                    buildScope("Owner", java.util.Collections.singleton(TestDataEntity.class));

            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedDataSource = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {
                DataOperator<TestDataEntity> operator = store.getOperator(scope, TestDataEntity.class);

                assertThat(operator).isNotNull();
                assertThat(mockedOperator.constructed()).hasSize(1);
                assertThat(operator).isSameAs(mockedOperator.constructed().get(0));
            }
        }

        /**
         * 02-13 (CR-01/CR-03): {@code buildScope}'s folder is always {@code tempDir}, which {@code
         * setUp()} also stubs as {@code mockUltiTools.getDataFolder()} -- i.e. every scope this
         * nested class builds is, by {@code dbPathFor(DataScope)}'s own internal/external
         * disambiguation, an INTERNAL scope. Before 02-13, {@code getOperator(DataScope, Class)}'s
         * default body delegated to the public {@code getOperator(File, Class)} overload using
         * {@code scope.getDataFolder()} directly -- which is the SAME shared core folder for every
         * internal scope, so two different internal plugins would have resolved to the SAME {@code
         * .db} file (02-07's stated regression, reopened as CR-01's security bypass). 02-13 routes
         * through {@code getOperatorUnchecked}, which resolves via {@code dbPathForPlugin(scope
         * .getPluginName())} instead -- this pins that two internal plugins still get separate
         * files.
         */
        @Test
        @DisplayName("两个内部 scope（不同插件名）不应该退化成共享同一个 .db 文件（02-07 回归防护，CR-01/02-13）")
        void twoInternalScopesShouldNotCollapseOntoOneFile() throws ReflectiveOperationException {
            SQLiteDataStore store = new SQLiteDataStore();
            com.ultikits.ultitools.manager.DataScope scopeA =
                    buildScope("InternalPluginA", java.util.Collections.singleton(TestDataEntity.class));
            com.ultikits.ultitools.manager.DataScope scopeB =
                    buildScope("InternalPluginB", java.util.Collections.singleton(TestDataEntity.class));

            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedDataSource = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {
                DataOperator<TestDataEntity> operatorA = store.getOperator(scopeA, TestDataEntity.class);
                DataOperator<TestDataEntity> operatorB = store.getOperator(scopeB, TestDataEntity.class);

                assertThat(operatorA).isNotSameAs(operatorB);
                assertThat(mockedDataSource.constructed())
                        .as("two internal plugins must each get their own connection pool/file, not share one")
                        .hasSize(2);
            }
        }
    }

    /** Scope refusal must not create pools or operators. */
    @Nested
    @DisplayName("所有权校验测试 (D-14/D-18, 02-12 Task 2)")
    class OwnershipTests {

        @Test
        @DisplayName("getOperator(DataScope, Class) 应该拒绝未拥有的实体，且不产生任何连接池或缓存副作用")
        void shouldRefuseUnownedEntityViaScopeWithNoSideEffects() {
            when(mockPlugin.getPluginName()).thenReturn("unowned-test-plugin");
            SQLiteDataStore store = new SQLiteDataStore();

            try (MockedConstruction<HikariConfig> mockedConfig = mockConstruction(HikariConfig.class);
                 MockedConstruction<HikariDataSource> mockedDataSource = mockConstruction(HikariDataSource.class);
                 MockedConstruction<SQLiteDataOperator> mockedOperator = mockConstruction(SQLiteDataOperator.class)) {

                var unrelatedScope = buildScope(mockPlugin.getPluginName(), java.util.Set.of());
                assertThatThrownBy(() -> store.getOperator(unrelatedScope, UnownedEntity.class))
                        .isInstanceOf(DataAccessException.class)
                        .extracting(e -> ((DataAccessException) e).getErrorCode())
                        .isEqualTo(ErrorCode.ENTITY_NOT_OWNED);

                assertThat(mockedDataSource.constructed())
                        .as("a refused call must not have built a connection pool")
                        .isEmpty();
                assertThat(mockedOperator.constructed())
                        .as("a refused call must not have built an operator")
                        .isEmpty();
            }
        }

    }

    @Test
    void shutdownReportsRuntimeFailuresWithoutInterruptingTheCaller() {
        IllegalStateException first = new IllegalStateException("first");
        IllegalStateException later = new IllegalStateException("later");

        assertThat(shutdown(first, later)).isNull();
        assertThat(first.getSuppressed()).containsExactly(later);
    }

    @Test
    void shutdownDoesNotHideAnErrorBehindARuntimeFailure() {
        IllegalStateException first = new IllegalStateException("first");
        AssertionError error = new AssertionError("later");

        assertThat(shutdown(first, error)).isSameAs(error);
        assertThat(error.getSuppressed()).containsExactly(first);
    }

    @Test
    void shutdownContinuesAfterRepeatedError() {
        AssertionError first = new AssertionError("first");
        IllegalStateException later = new IllegalStateException("later");

        assertThat(shutdown(first, first, later)).isSameAs(first);
        assertThat(first.getSuppressed()).containsExactly(later);
    }

    @Test
    void shutdownPrefersFirstVmError() {
        IllegalStateException first = new IllegalStateException("first");
        InternalError fatal = new InternalError("fatal");
        InternalError later = new InternalError("later");

        assertThat(shutdown(first, fatal, later)).isSameAs(fatal);
        assertThat(fatal.getSuppressed()).containsExactly(first, later);
    }

    private Throwable shutdown(Throwable... failures) {
        SQLiteDataStore store = new SQLiteDataStore();
        var scope = buildScope("a", Set.of(TestDataEntity.class));
        try (var pools = mockConstruction(HikariDataSource.class);
             var operators = mockConstruction(SQLiteDataOperator.class)) {
            var operator = store.getOperator(scope, TestDataEntity.class);
            var manager = store.transactionManagerFor(scope);
            var source = store.getDataSource(scope);
            assertThat(store.getDataSource(scope)).isSameAs(source);
            assertThat(store.getOperator(scope, TestDataEntity.class)).isSameAs(operator);
            assertThat(store.transactionManagerFor(scope)).isSameAs(manager);
            for (String name : List.of("b", "c", "d")) {
                store.getDataSource(buildScope(name, Set.of()));
            }

            // Assign failures by call order because pool iteration order is unspecified.
            List<HikariDataSource> calls = new ArrayList<>();
            for (var pool : pools.constructed()) {
                doAnswer(invocation -> {
                    calls.add(pool);
                    if (calls.size() <= failures.length) {
                        throw failures[calls.size() - 1];
                    }
                    return null;
                }).when(pool).close();
            }

            Throwable thrown = catchThrowable(store::destroyAllOperators);
            assertThat(calls).hasSize(4).containsExactlyInAnyOrderElementsOf(pools.constructed());
            store.destroyAllOperators();
            assertThat(calls).hasSize(4);
            // Inspect the caches directly because a closed store must not rebuild them.
            assertThat(store).hasFieldOrPropertyWithValue("dataSourceMap", Map.of())
                    .hasFieldOrPropertyWithValue("dataOperatorMap", Map.of())
                    .hasFieldOrPropertyWithValue("transactionManagerMap", Map.of());
            assertThatThrownBy(() -> store.getDataSource(scope)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> store.getOperator(scope, TestDataEntity.class))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> store.transactionManagerFor(scope)).isInstanceOf(DataAccessException.class);
            assertThat(pools.constructed()).hasSize(4);
            return thrown;
        }
    }

    /** Build a real ownership scope without exposing a new production factory. */
    private com.ultikits.ultitools.manager.DataScope pluginScope(UltiToolsPlugin plugin) {
        java.util.Set<Class<?>> owned = new java.util.HashSet<>();
        for (Class<?> entity : new Class<?>[]{TestDataEntity.class, AnotherDataEntity.class, ThirdDataEntity.class, NoTableAnnotationEntity.class}) {
            if (java.util.Objects.equals(plugin.getPluginName(), mockPluginManager.findOwningPlugin(entity))) {
                owned.add(entity);
            }
        }
        return buildScope(plugin.getPluginName(), owned);
    }

    @SuppressWarnings("PMD.AvoidAccessibilityAlteration")
    private com.ultikits.ultitools.manager.DataScope buildScope(String pluginName, java.util.Set<Class<?>> owned) {
        try {
            var factory = com.ultikits.ultitools.manager.DataScope.class.getDeclaredMethod(
                    "forExternal", String.class, File.class, java.util.Set.class);
            factory.setAccessible(true);
            return (com.ultikits.ultitools.manager.DataScope) factory.invoke(null, pluginName, tempDir, owned);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Cannot construct test DataScope", e);
        }
    }
}
