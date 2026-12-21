package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.File;
import java.net.SocketTimeoutException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import javax.sql.DataSource;

import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.handlers.ColumnListHandler;
import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Index;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;

public class DeclaredIndexTest {
    @TempDir File directory;

    @Table("homes")
    static class Legacy extends BaseDataEntity<String> {
        @Column("owner_id") String owner;
    }

    @Table("homes")
    @Index("owner_id")
    @Index(value = {"world", "owner_id"}, name = "homes_world_owner")
    static class Home extends Legacy {
        @Column("world") String location;
    }

    @Test
    void upgradeBuildsOrderedIndexesAfterAddingColumnsAndKeepsThemOnRemoval() throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var sql = new QueryRunner(pool);
            var old = new SQLiteDataOperator<>(pool, Legacy.class);
            sql.update("INSERT INTO homes VALUES ('1','1'),('2','2')");
            assertThat(plan(sql)).contains("SCAN homes");
            var homes = new SQLiteDataOperator<>(pool, Home.class);
            assertThat(plan(sql)).contains("SEARCH homes USING INDEX");
            assertThat(homes.getAll(WhereCondition.eq("owner_id", "1"))).hasSize(1);
            assertThat(sql.query("SELECT name FROM pragma_index_info('homes_world_owner') ORDER BY seqno",
                    new ColumnListHandler<String>())).containsExactly("world", "owner_id");
            assertThat(sql.query("SELECT name FROM pragma_index_list('homes') WHERE origin = 'c'",
                    new ColumnListHandler<String>())).hasSize(2).allMatch(name -> name.length() <= 64);
            var before = schemaVersion(sql);
            new SQLiteDataOperator<>(pool, Home.class);
            new SQLiteDataOperator<>(pool, Legacy.class);
            assertThat(schemaVersion(sql)).isEqualTo(before);
            assertThat(old.getAll()).hasSize(2);
        }
    }

    private static String plan(QueryRunner sql) throws SQLException {
        return sql.query("EXPLAIN QUERY PLAN SELECT * FROM homes WHERE owner_id = ?",
                new ScalarHandler<>(4), "1");
    }

    private static int schemaVersion(QueryRunner sql) throws SQLException {
        return sql.query("PRAGMA schema_version", new ScalarHandler<Number>()).intValue();
    }

    @Test
    void sameNameDifferentOrderWarnsAndLeavesTheIndexAndDataUsable() throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(directory); var warnings = new Warnings()) {
            var sql = new QueryRunner(pool);
            sql.update("CREATE TABLE homes(id TEXT PRIMARY KEY, owner_id TEXT, world TEXT)");
            sql.update("CREATE INDEX HOMES_WORLD_OWNER ON homes(owner_id, world)");
            var rows = new SQLiteDataOperator<>(pool, Home.class);
            rows.insert(new Home());
            assertThat(rows.getAll()).hasSize(1);
            assertThat(warnings.messages).singleElement().asString().contains("homes", "world", "owner_id", "keeping");
            assertThat(sql.query("SELECT name FROM pragma_index_info('HOMES_WORLD_OWNER') ORDER BY seqno",
                    new ColumnListHandler<String>())).containsExactly("owner_id", "world");
        }
    }

    @Table("homes")
    @Index("owner")
    @Index({})
    @Index(value = "owner_id", name = "not an identifier")
    @Index(value = "owner_id", name = "busy_name")
    @Index("owner_id")
    static class Invalid extends Legacy {}

    @Test
    void badDeclarationsAndDatabaseNameConflictDoNotBlockOtherIndexes() throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(directory); var warnings = new Warnings()) {
            var sql = new QueryRunner(pool);
            sql.update("CREATE TABLE elsewhere(id TEXT)");
            sql.update("CREATE INDEX busy_name ON elsewhere(id)");
            var rows = new SQLiteDataOperator<>(pool, Invalid.class);
            assertThat(rows.getAll()).isEmpty();
            assertThat(warnings.messages).hasSize(4).allMatch(message -> message.contains("homes"));
            assertThat(plan(sql)).contains("SEARCH homes USING INDEX");
        }
    }

    @Test
    void jsonIgnoresEvenInvalidDeclarations() {
        try (var warnings = new Warnings()) {
            var rows = new SimpleJsonDataOperator<>(new File(directory, "homes").getPath(), Invalid.class);
            var row = new Invalid();
            row.owner = "alex";
            rows.insert(row);
            assertThat(rows.getById(row.getId()).owner).isEqualTo("alex");
            assertThat(warnings.messages).isEmpty();
        }
    }

    @Table("homes")
    @Index("owner_id")
    static class Single extends Legacy {}

    @Test
    void failedMetadataLookupDoesNotAttemptBlindCreation() throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(directory); var warnings = new Warnings()) {
            DataSource source = mock(DataSource.class);
            when(source.getConnection()).thenAnswer(call -> {
                Connection wrapped = mock(Connection.class, delegatesTo(pool.getConnection()));
                org.mockito.Mockito.doThrow(new SQLException("metadata unavailable")).when(wrapped).getMetaData();
                return wrapped;
            });
            var rows = new SQLiteDataOperator<>(source, Single.class);
            assertThat(rows.getAll()).isEmpty();
            assertThat(warnings.messages).singleElement().asString().contains("homes", "owner_id", "metadata unavailable");
            assertThat(plan(new QueryRunner(pool))).contains("SCAN homes");
        }
    }

    @Test
    void mysqlIndexFinishedAfterReadTimeoutIsRecognizedOnRestart() throws SQLException {
        try (var pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString())) {
            verifyLateCompletion(pool);
        }
    }

    public static void verifyLateCompletion(DataSource pool) throws SQLException {
        try (var warnings = new Warnings()) {
            List<String> attempts = new ArrayList<>();
            DataSource source = timeOutIndexBuild(pool, attempts);
            var first = new MysqlDataOperator<>(source, Single.class);
            assertThat(first.getAll()).isEmpty();
            assertThat(warnings.messages).singleElement().asString().contains("homes", "owner_id", "timed out");
            assertThat(attempts).hasSize(1);
            // The server finishes the captured DDL after the caller has already seen a timeout.
            new QueryRunner(pool).update(attempts.getFirst());
            var restarted = new MysqlDataOperator<>(source, Single.class);
            assertThat(restarted.getAll()).isEmpty();
            assertThat(attempts).hasSize(1);
            assertThat(warnings.messages).hasSize(1);
        }
    }

    private static DataSource timeOutIndexBuild(DataSource pool, List<String> attempts) throws SQLException {
        DataSource source = mock(DataSource.class);
        when(source.getConnection()).thenAnswer(call -> {
            Connection connection = mock(Connection.class, delegatesTo(pool.getConnection()));
            doAnswer(prepare -> {
                var statement = mock(PreparedStatement.class);
                doAnswer(execute -> {
                    attempts.add(prepare.getArgument(0, String.class));
                    throw new SQLException("Read timed out", "08S01", new SocketTimeoutException());
                }).when(statement).executeUpdate();
                return statement;
            }).when(connection).prepareStatement(startsWith("CREATE INDEX"));
            return connection;
        });
        return source;
    }

    @Table("wide_indexes")
    @Index("note")
    @Index("payload")
    @Index({"owner_id", "world", "region", "location"})
    @Index(value = {"world", "owner_id"}, name = "wide_lookup")
    static class Wide extends Legacy {
        @Column(value = "note", type = "TEXT") String note;
        @Column(value = "payload", type = "JSON") String payload;
        @Column("world") String world;
        @Column("region") String region;
        @Column("location") String location;
    }

    public static void verifyMysqlLimits(DataSource pool) throws SQLException {
        try (var warnings = new Warnings()) {
            var rows = new MysqlDataOperator<>(pool, Wide.class);
            assertThat(rows.getAll()).isEmpty();
            assertThat(warnings.messages).hasSize(3).allMatch(message -> message.contains("wide_indexes"));
            assertThat(warnings.messages).anyMatch(message -> message.contains("note") && message.contains("TEXT"))
                    .anyMatch(message -> message.contains("payload") && message.contains("JSON"))
                    .anyMatch(message -> message.contains("location") && message.contains("1020"));
            var sql = new QueryRunner(pool);
            assertThat(sql.query("SELECT COLUMN_NAME FROM information_schema.STATISTICS "
                    + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'wide_indexes' "
                    + "AND INDEX_NAME = 'wide_lookup' ORDER BY SEQ_IN_INDEX", new ColumnListHandler<String>()))
                    .containsExactly("world", "owner_id");
        }
    }

    private static class Warnings extends Handler implements AutoCloseable {
        final List<String> messages = new ArrayList<>();
        private final Logger logger = Logger.getLogger("com.ultikits.ultitools.interfaces.impl.data");

        Warnings() {
            logger.addHandler(this);
        }

        @Override
        public void publish(LogRecord record) {
            if (Level.WARNING.equals(record.getLevel())) {
                messages.add(record.getMessage());
            }
        }

        @Override
        public void flush() {
            // publish() appends directly to the in-memory list.
        }

        @Override
        public void close() {
            logger.removeHandler(this);
        }
    }
}
