package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Index;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.zaxxer.hikari.HikariDataSource;

@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class RelationalSchemaUpgradeTest {

    @Table("upgrade_row")
    @Index(value = "world", name = "upgrade_world")
    public static class Row extends BaseDataEntity<String> {
        @Column("name") String name;
        @Column("world") String location;
        @Column(value = "region", type = "VARCHAR(32) NOT NULL DEFAULT 'spawn'") String region;
    }

    @Table("upgrade_row")
    public static class RequiredRow extends BaseDataEntity<String> {
        @Column(value = "world", type = "TEXT NOT NULL") String world;
    }

    @BeforeAll
    static void setupServer() {
        if (Bukkit.getServer() == null) {
            Server server = mock(Server.class);
            when(server.getLogger()).thenReturn(mock(Logger.class));
            when(server.getVersion()).thenReturn("MockBukkit (MC: 1.21.11)");
            when(server.getBukkitVersion()).thenReturn("1.21.11-R0.1-SNAPSHOT");
            Bukkit.setServer(server);
        }
    }

    @Test
    void warnsOnceAboutOldValuesOnlyWhenAddingColumnsToRowsWithAnUnmappedColumn(@TempDir File directory)
            throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(directory); var log = new DeclaredIndexTest.Warnings()) {
            oldTable(pool);
            new SQLiteDataOperator<>(pool, Row.class);
            new SQLiteDataOperator<>(pool, Row.class);
            assertThat(log.messages).singleElement().asString().contains("upgrade_row", "world", "region", "legacy");
        }
    }

    @Test
    void noRenameHintForAnEmptyTableOrAnOrdinaryAddition(@TempDir File directory) throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(directory); var log = new DeclaredIndexTest.Warnings()) {
            var sql = oldTable(pool);
            sql.update("DELETE FROM upgrade_row");
            new SQLiteDataOperator<>(pool, Row.class);
            sql.update("DROP TABLE upgrade_row");
            sql.update("CREATE TABLE upgrade_row (id TEXT PRIMARY KEY, name TEXT)");
            sql.update("INSERT INTO upgrade_row VALUES ('old', 'first')");
            new SQLiteDataOperator<>(pool, Row.class);
            assertThat(log.messages).isEmpty();
        }
    }

    @Test
    void sqliteUpgrade(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            assertThat(upgradeAndReadLegacyValue(pool, () -> new SQLiteDataOperator<>(pool, Row.class)))
                    .isEqualTo("keep");
        }
    }

    @Test
    void mysqlUpgrade() throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString())) {
            assertThat(upgradeAndReadLegacyValue(pool, () -> new MysqlDataOperator<>(pool, Row.class)))
                    .isEqualTo("keep");
        }
    }

    static QueryRunner oldTable(DataSource pool) throws SQLException {
        QueryRunner sql = new QueryRunner(pool);
        sql.update("CREATE TABLE upgrade_row (id VARCHAR(255) PRIMARY KEY, name TEXT, legacy TEXT)");
        sql.update("INSERT INTO upgrade_row VALUES ('old', 'first', 'keep')");
        return sql;
    }

    static String upgradeAndReadLegacyValue(HikariDataSource pool,
                                            Supplier<AbstractRelationalDataOperator<Row>> open)
            throws SQLException {
        QueryRunner sql = oldTable(pool);
        var operator = open.get();
        Row added = new Row();
        added.location = "nether";
        added.region = "east";
        operator.insert(added);
        Row old = operator.getById("old");
        assertThat(old.location).isNull();
        assertThat(old.region).isEqualTo("spawn");
        old.location = "overworld";
        assertThat(operator.updateCounted(old)).isOne();

        var reopened = open.get();
        assertThat(reopened.getById("old").location).isEqualTo("overworld");
        assertThat(reopened.getById(added.getId()).location).isEqualTo("nether");
        return sql.query("SELECT legacy FROM upgrade_row WHERE id = 'old'", new ScalarHandler<>());
    }

    @Test
    void requiredColumnNeedsDefault(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            QueryRunner sql = oldTable(pool);
            assertThatThrownBy(() -> new SQLiteDataOperator<>(pool, RequiredRow.class))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("upgrade_row")
                    .hasMessageContaining("world").hasMessageContaining("DEFAULT");
            assertThat(sql.query("SELECT name FROM upgrade_row", new ScalarHandler<String>())).isEqualTo("first");
        }
    }

    @Test
    void failedAlterNamesColumnAndPreservesCause(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            new QueryRunner(pool).update("CREATE VIEW upgrade_row AS SELECT 1 AS id, 'old' AS name, 'east' AS region");
            assertThatThrownBy(() -> new SQLiteDataOperator<>(pool, Row.class))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("upgrade_row")
                    .hasMessageContaining("world").hasCauseInstanceOf(SQLException.class);
        }
    }

    /** Wraps a pool so {@code action} runs once, after the columns were read and before the first addition. */
    static DataSource beforeFirstAlter(DataSource pool, Callable<?> action) {
        return intercept(DataSource.class, pool, action, new AtomicBoolean(true));
    }

    private static <I> I intercept(Class<I> type, I target, Callable<?> action, AtomicBoolean pending) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
            if (args != null && args[0] instanceof String sql && sql.startsWith("ALTER TABLE")
                    && pending.getAndSet(false)) {
                action.call();
            }
            try {
                Object result = method.invoke(target, args);
                if (result instanceof Connection connection && type == DataSource.class) {
                    return intercept(Connection.class, connection, action, pending);
                }
                return method.getReturnType() == Statement.class
                        ? intercept(Statement.class, (Statement) result, action, pending) : result;
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }));
    }

    static void openAfterRivalAddsColumns(DataSource pool,
                                          Function<DataSource, AbstractRelationalDataOperator<Row>> open)
            throws SQLException {
        QueryRunner sql = oldTable(pool);
        AtomicInteger races = new AtomicInteger();
        var operator = open.apply(beforeFirstAlter(pool, () -> {
            races.incrementAndGet();
            sql.update("ALTER TABLE upgrade_row ADD COLUMN world VARCHAR(255)");
            return sql.update("ALTER TABLE upgrade_row ADD COLUMN region VARCHAR(32) DEFAULT 'rival'");
        }));
        assertThat(races).hasValue(1);
        Row old = operator.getById("old");
        assertThat(old.name).isEqualTo("first");
        assertThat(old.region).isEqualTo("rival");
        old.location = "nether";
        assertThat(operator.updateCounted(old)).isOne();
        assertThat(operator.getById("old").location).isEqualTo("nether");
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared helper.
    void sqliteOpensWhenAnotherServerAddsTheColumnFirst(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            openAfterRivalAddsColumns(pool, source -> new SQLiteDataOperator<>(source, Row.class));
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared helper.
    void mysqlOpensWhenAnotherServerAddsTheColumnFirst() throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString())) {
            openAfterRivalAddsColumns(pool, source -> new MysqlDataOperator<>(source, Row.class));
        }
    }

    @Table("upgrade_row")
    @Index(value = "points", name = "upgrade_points")
    public static class NumericRow extends BaseDataEntity<String> {
        @Column("points") int points;
    }

    /** The entity declares text, but the other server created an INT column. Only the latter is indexed. */
    static void openAfterRivalAddsNumericColumn(DataSource pool) throws SQLException {
        QueryRunner sql = oldTable(pool);
        try (var warnings = new DeclaredIndexTest.Warnings()) {
            new MysqlDataOperator<>(beforeFirstAlter(pool,
                    () -> sql.update("ALTER TABLE upgrade_row ADD COLUMN points INT")), NumericRow.class);
            assertThat(warnings.messages).isEmpty();
            sql.update("ALTER TABLE upgrade_row DROP COLUMN points");
            // Control: the same entity does warn when its own text column is the one added.
            new MysqlDataOperator<>(pool, NumericRow.class);
            assertThat(warnings.messages).satisfiesExactly(
                    hint -> assertThat(hint).contains("Unmapped columns", "legacy"),
                    index -> assertThat(index).contains("numeric fields stored as text"));
        }
    }

    @Test
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // Assertions run in the shared helper.
    void indexCheckUsesTheColumnTypeAnotherServerCreated() throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString())) {
            openAfterRivalAddsNumericColumn(pool);
        }
    }

    @Test
    void failedAlterSurvivesAFailedSecondInspection(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            oldTable(pool);
            DataSource source = beforeFirstAlter(pool, () -> {
                pool.close();
                throw new SQLException("connection lost");
            });
            assertThatThrownBy(() -> new SQLiteDataOperator<>(source, Row.class))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("upgrade_row.world")
                    .cause().hasMessageContaining("ALTER TABLE")
                    .satisfies(failure -> assertThat(failure.getSuppressed()).hasSize(1));
        }
    }

    @Table("upgrade_row")
    public static class PartialRow extends BaseDataEntity<String> {
        @Column(value = "world", type = "VARCHAR(32) CHECK (world IS NULL OR name IS NOT NULL)") String world;
        @Column(value = "region", type = "TEXT NOT NULL /* default later */") String region;
    }

    @Test
    void retryKeepsFirstAdditionAfterSecondFails(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            QueryRunner sql = oldTable(pool);
            assertThatThrownBy(() -> new SQLiteDataOperator<>(pool, PartialRow.class))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("upgrade_row.region")
                    .hasMessageContaining("DEFAULT");
            sql.update("UPDATE upgrade_row SET world = 'kept'");
            Row old = new SQLiteDataOperator<>(pool, Row.class).getById("old");
            assertThat(old.name).isEqualTo("first");
            assertThat(old.location).isEqualTo("kept");
            assertThat(old.region).isEqualTo("spawn");
        }
    }

    @Table("upgrade_row")
    public static class EnumRow extends BaseDataEntity<String> {
        @Column(value = "world", type = "ENUM('regular','default') NOT NULL") String world;
    }

    @Test
    void enumLiteralIsNotADefaultClause() throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString())) {
            oldTable(pool);
            assertThatThrownBy(() -> new MysqlDataOperator<>(pool, EnumRow.class))
                    .isInstanceOf(DataAccessException.class).hasMessageContaining("upgrade_row.world")
                    .hasMessageContaining("DEFAULT");
        }
    }

    @Table("upgrade_row")
    public static class StateRow extends BaseDataEntity<String> {
        @Column("État") String previous;
        @Column("état") String current;
    }

    @Test
    void sqliteDistinguishesNonAsciiColumnNames(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            QueryRunner sql = oldTable(pool);
            sql.update("ALTER TABLE upgrade_row ADD COLUMN État TEXT DEFAULT 'old'");
            var operator = new SQLiteDataOperator<>(pool, StateRow.class);
            StateRow row = new StateRow();
            row.previous = "first";
            row.current = "second";
            operator.insert(row);
            StateRow loaded = operator.getById(row.getId());
            assertThat(loaded.previous).isEqualTo("first");
            assertThat(loaded.current).isEqualTo("second");
            assertThat(operator.getById("old").previous).isEqualTo("old");
            assertThat(operator.getById("old").current).isNull();
        }
    }

    @Table("upgrade_row")
    public static class TreeStateRow extends BaseDataEntity<String> {
        @Column("État") JsonElement previous;
        @Column("état") String current;
    }

    @Test
    void sqliteTreeAndTextColumnsKeepDistinctNames(@TempDir File directory) throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.realSqlite(directory)) {
            oldTable(pool).update("ALTER TABLE upgrade_row ADD COLUMN État TEXT DEFAULT 'old'");
            var operator = new SQLiteDataOperator<>(pool, TreeStateRow.class);
            operator.update("état", "true", "old");
            TreeStateRow loaded = operator.getById("old");
            assertThat(loaded).extracting(row -> row.previous, row -> row.current)
                    .containsExactly(new JsonPrimitive("old"), "true");
        }
    }

    @Table("upgrade_row")
    public static class InvisibleRow extends BaseDataEntity<String> {
        @Column(value = "world", type = "VARCHAR(32) INVISIBLE") String world;
    }

    @Test
    void invisibleColumnSurvivesReopen() throws SQLException {
        try (HikariDataSource pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString())) {
            assertThat(reopenAndReadInvisibleWorld(pool)).isEqualTo("nether");
        }
    }

    static String reopenAndReadInvisibleWorld(HikariDataSource pool) throws SQLException {
        var operator = new MysqlDataOperator<>(pool, InvisibleRow.class);
        InvisibleRow row = new InvisibleRow();
        row.world = "nether";
        operator.insert(row);
        new MysqlDataOperator<>(pool, InvisibleRow.class);
        return new QueryRunner(pool).query("SELECT world FROM upgrade_row", new ScalarHandler<>());
    }

    @Table("anchor_row")
    public static class Anchor extends BaseDataEntity<String> {
        @Column("name") String name;
    }

    @Test
    void retainedOperatorWarnsOnceAcrossSqliteTransactions(@TempDir File directory) throws Exception {
        SQLiteDataStore store = new SQLiteDataStore();
        DataScope scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(directory);
        when(scope.owns(Anchor.class)).thenReturn(true);
        when(scope.owns(Row.class)).thenReturn(true);
        try (var warnings = new DeclaredIndexTest.Warnings()) {
            var anchor = store.getOperator(scope, Anchor.class);
            oldTable(store.getDataSource(scope)).update("CREATE INDEX upgrade_world ON anchor_row(name)");
            var retained = anchor.transaction(() -> store.getOperator(scope, Row.class));
            anchor.transaction(() -> retained.getById("old"));
            assertThat(retained.getById("old").region).isEqualTo("spawn");
            assertThat(warnings.messages).satisfiesExactly(
                    hint -> assertThat(hint).contains("Unmapped columns", "legacy"),
                    index -> assertThat(index).contains("upgrade_world", "creation failed"));
        } finally {
            store.destroyAllOperators();
        }
    }

    @Test
    void firstUpgradeJoinsSqliteTransactionAndRetriesAfterRollback(@TempDir File directory) throws Exception {
        SQLiteDataStore store = new SQLiteDataStore();
        DataScope scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(directory);
        when(scope.owns(Anchor.class)).thenReturn(true);
        when(scope.owns(Row.class)).thenReturn(true);
        try {
            var anchor = store.getOperator(scope, Anchor.class);
            QueryRunner sql = oldTable(store.getDataSource(scope));
            var retained = new AtomicReference<DataOperator<Row>>();
            IllegalStateException rollback = new IllegalStateException("rollback");
            assertThatThrownBy(() -> anchor.transaction(() -> {
                anchor.getAll();
                anchor.insert(new Anchor());
                var rows = store.getOperator(scope, Row.class);
                retained.set(rows);
                rows.update("world", "temporary", "old");
                throw rollback;
            })).isSameAs(rollback);
            assertThat(anchor.getAll()).isEmpty();
            assertThatThrownBy(() -> sql.query("SELECT world FROM upgrade_row", new ScalarHandler<String>()))
                    .isInstanceOf(SQLException.class).hasMessageContaining("no such column");
            String indexCount = "SELECT count(*) FROM sqlite_master WHERE type = 'index' AND name = 'upgrade_world'";
            assertThat(sql.query(indexCount, new ScalarHandler<Number>()).intValue()).isZero();
            assertThat(retained.get().getById("old").region).isEqualTo("spawn");
            assertThat(sql.query(indexCount, new ScalarHandler<Number>()).intValue()).isOne();
            var reopened = store.getOperator(scope, Row.class);
            assertThat(reopened).isNotSameAs(retained.get());
            assertThat(reopened.getById("old").location).isNull();
        } finally {
            store.destroyAllOperators();
        }
    }
}
