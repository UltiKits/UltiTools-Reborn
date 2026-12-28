package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.impl.data.DeclaredIndexTest.Warnings;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;

/** A stored MySQL column narrower than the entity declares is reported and never changed (#1850). */
class NarrowColumnTest {
    private static final String TABLE = "narrow_trade";

    @Table(TABLE)
    public static class Trade extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column(value = "payload", type = "LONGTEXT")
        private String payload;
        @Column(value = "amount", type = "BIGINT NOT NULL DEFAULT 0")
        private long amount;
        @Column("note")
        private String note;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "text | LONGTEXT", "tinytext | TEXT", "mediumtext | longtext not null", "varchar(64) | VARCHAR(255)",
        "char(16) | VARCHAR ( 36 ) DEFAULT 'x'", "varchar(255) | TEXT", "tinytext | VARCHAR(255)",
        "binary(16) | VARBINARY(32)", "char(16) | CHAR(36)", "blob | MEDIUMBLOB", "varbinary(255) | BLOB",
        "int | BIGINT", "int(11) | BIGINT(20)", "tinyint(1) | INTEGER", "int unsigned | BIGINT",
        "smallint unsigned | INT", "tinyint unsigned | SMALLINT UNSIGNED",
        "decimal(10,2) | DECIMAL(20,2)", "decimal(20,2) | DECIMAL(22,4)", "decimal(8,0) | DECIMAL",
        "float | DOUBLE", "float | DOUBLE PRECISION",
        "decimal(10,2) unsigned | DECIMAL(10,2)", "decimal(10,2) unsigned | DECIMAL(20,2) UNSIGNED", "double unsigned | DOUBLE"})
    void reportsColumnsTheDeclaredTypeWouldOnlyWiden(String stored, String declared) {
        assertThat(ColumnWidth.isNarrower(stored, declared)).isTrue();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "longtext | TEXT", "text | TEXT", "text | VARCHAR(255)", "varchar(255) | VARCHAR(255) CHARACTER SET utf8mb4",
        "varchar(255) | TINYTEXT", "text | VARCHAR(16383)", "longblob | BLOB",
        "bigint | INT", "bigint | INT UNSIGNED", "int(10) unsigned zerofill | INT ZEROFILL",
        "bigint | BIGINT COMMENT 'unsigned'", "decimal(20,4) | DECIMAL(16,2)", "decimal(10,0) | DECIMAL",
        "double | FLOAT",
        // Each type holds values the other lacks, so running the statement could lose stored data.
        "varchar(100) | TINYTEXT", "int unsigned | INT", "int | INT UNSIGNED", "decimal(20,2) | DECIMAL(20,4)",
        "decimal(10,2) | DECIMAL(20,2) UNSIGNED", "decimal(10,2) | DECIMAL(20,2) ZEROFILL", "float | DOUBLE UNSIGNED",
        "float | DOUBLE PRECISION UNSIGNED", "varbinary(16) | BINARY(32)", "binary(16) | BINARY(32)",
        "varchar(16) | CHAR(36)", "char(36) | VARCHAR(36)",
        // Another kind, a type MySQL picks by length, or a type without a width: nothing is claimed.
        "varchar(255) | BIGINT", "int | VARCHAR(255)", "text | LONGBLOB", "tinytext | TEXT(100)",
        "tinyint(1) | BOOLEAN", "json | LONGTEXT", "text | JSON", "datetime | TIMESTAMP(6)", "'' | TEXT",
        "enum('a','b') | VARCHAR(255)", "float(7,2) | DOUBLE(10,2)"})
    void staysSilentUnlessTheDeclaredTypeOnlyAddsRoom(String stored, String declared) {
        assertThat(ColumnWidth.isNarrower(stored, declared)).isFalse();
    }

    // H2 reports INTEGER for INT, so the default build covers the warning without a MySQL server.
    @Test
    void namesTheColumnTheEntityAndTheStatementOnEachOpen() throws SQLException {
        try (var pool = RelationalTestEngines.h2MysqlMode(UUID.randomUUID().toString()); var warnings = new Warnings()) {
            var sql = new QueryRunner(pool);
            sql.update("CREATE TABLE " + TABLE + "(id VARCHAR(255) PRIMARY KEY, payload LONGTEXT, amount INT, note VARCHAR(255))");
            var trades = new MysqlDataOperator<>(pool, Trade.class);
            assertThat(warnings.messages).singleElement().asString().contains(TABLE + ".amount", "INTEGER",
                    Trade.class.getName(), "ALTER TABLE `" + TABLE + "` MODIFY COLUMN `amount` BIGINT NOT NULL");
            trades.insert(new Trade());
            assertThat(trades.getAll()).hasSize(1);
            new MysqlDataOperator<>(pool, Trade.class);
            assertThat(warnings.messages).hasSize(2);
        }
    }

    @Test
    void sqliteDoesNotEnforceLengthsSoItNeverWarns(@TempDir File directory) throws SQLException {
        try (var pool = RelationalTestEngines.realSqlite(directory); var warnings = new Warnings()) {
            new QueryRunner(pool).update("CREATE TABLE " + TABLE + "(id TEXT PRIMARY KEY, payload VARCHAR(5), amount INT, note TEXT)");
            var trades = new SQLiteDataOperator<>(pool, Trade.class);
            Trade trade = new Trade();
            trade.payload = "x".repeat(70_000);
            trades.insert(trade);
            assertThat(trades.getById(trade.getId()).payload).hasSize(70_000);
            assertThat(warnings.messages).isEmpty();
        }
    }

    @Table(TABLE)
    public static class Coupon extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;

        @Column(value = "code", type = "VARCHAR(128) UNIQUE")
        private String code;
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
        "VARCHAR(128) UNIQUE | VARCHAR(128)", "VARCHAR(8) unique key NOT NULL | VARCHAR(8) NOT NULL",
        "BIGINT PRIMARY KEY COMMENT 'x' | BIGINT COMMENT 'x'", "INT /* UNIQUE */ UNIQUE | INT /* UNIQUE */",
        "TEXT COMMENT 'UNIQUE (KEY'  | TEXT COMMENT 'UNIQUE (KEY'", "ENUM('KEY') | ENUM('KEY')",
        "INT DEFAULT 0 | INT DEFAULT 0", "INT COMMENT 'open UNIQUE | INT COMMENT 'open UNIQUE"})
    void theStatementLeavesOutKeysAndNothingElse(String declared, String printed) {
        assertThat(AbstractRelationalDataOperator.withoutKeys(declared)).isEqualTo(printed);
    }

    @Nested
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql {
        @Test
        void onlyUnmappedRequiredColumnsWarnOnMysql() throws SQLException {
            try (var pool = RelationalTestEngines.realMysql(); var warnings = new Warnings()) {
                RelationalTestEngines.dropTableIfExists(pool, TABLE);
                var sql = new QueryRunner(pool);
                sql.update("CREATE TABLE " + TABLE + "(id VARCHAR(255) UNIQUE, code VARCHAR(128), "
                        + "sequence_id INT PRIMARY KEY AUTO_INCREMENT, previous_code INT NOT NULL, "
                        + "optional INT, filled INT NOT NULL DEFAULT 7, "
                        + "derived INT GENERATED ALWAYS AS (filled + 1) STORED NOT NULL) CHARSET utf8mb4");
                new MysqlDataOperator<>(pool, Coupon.class);
                new MysqlDataOperator<>(pool, Coupon.class);
                assertThat(warnings.messages).singleElement().asString()
                        .contains(TABLE, Coupon.class.getName(), "previous_code", "MODIFY COLUMN", "NULL")
                        .doesNotContain("sequence_id", "optional", "filled", "derived");
                assertThat(sql.query("SELECT IS_NULLABLE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()"
                        + " AND TABLE_NAME = ? AND COLUMN_NAME = 'previous_code'", new ScalarHandler<String>(), TABLE))
                        .isEqualTo("NO");
            }
        }

        @Test
        void tablesTheFrameworkCreatesDoNotWarn() throws SQLException {
            try (var pool = RelationalTestEngines.realMysql(); var warnings = new Warnings()) {
                RelationalTestEngines.dropTableIfExists(pool, TABLE);
                new MysqlDataOperator<>(pool, Trade.class);
                new MysqlDataOperator<>(pool, Trade.class);
                assertThat(warnings.messages).isEmpty();
            }
        }

        @Test
        void warnsWithoutChangingTheTableAndTheLoggedStatementFixesIt() throws Exception {
            try (var pool = RelationalTestEngines.realMysql(); var warnings = new Warnings()) {
                RelationalTestEngines.dropTableIfExists(pool, TABLE);
                var sql = new QueryRunner(pool);
                sql.update("CREATE TABLE " + TABLE + "(id VARCHAR(36) PRIMARY KEY, payload TEXT, amount INT NOT NULL, "
                        + "note VARCHAR(255)) CHARSET utf8mb4");
                var trades = new MysqlDataOperator<>(pool, Trade.class);
                assertThat(warnings.messages).hasSize(3)
                        .anyMatch(message -> message.contains(TABLE + ".id is varchar(36)"))
                        .anyMatch(message -> message.contains(TABLE + ".payload is text"))
                        .anyMatch(message -> message.contains(TABLE + ".amount is int"));
                assertThat(columnType(sql, "payload")).isEqualTo("text");
                assertThat(columnType(sql, "amount")).isEqualTo("int");

                Trade trade = new Trade();
                trades.insert(trade);
                trade.payload = "secret".repeat(12_000);
                String refusal = "Data too long for column 'payload'";
                refused(() -> trades.update(trade), refusal);
                refused(() -> trades.updateIf(trade), refusal);
                refused(() -> trades.updateAll(List.of(trade)), refusal);
                refused(() -> trades.modify(trade.getId(), row -> {
                    row.payload = trade.payload;
                    return true;
                }), refusal);
                refused(() -> trades.update("payload", trade.payload, trade.getId()), refusal);
                Trade other = new Trade();
                other.payload = trade.payload;
                refused(() -> trades.insert(other), refusal);
                refused(() -> trades.insertIfAbsent(other), refusal);
                refused(() -> trades.insertAll(List.of(other)), refusal);
                refused(() -> trades.insertAll(List.of(new Trade(), other)), refusal);
                refused(() -> trades.update("amount", 1L << 40, trade.getId()), "Out of range value for column 'amount'");

                for (String message : List.copyOf(warnings.messages)) {
                    sql.update(message.substring(message.indexOf("ALTER TABLE")));
                }
                warnings.messages.clear();
                var widened = new MysqlDataOperator<>(pool, Trade.class);
                assertThat(warnings.messages).isEmpty();
                trade.amount = 1L << 40;
                widened.update(trade);
                assertThat(widened.getById(trade.getId()).payload).isEqualTo(trade.payload);
            }
        }

        @Test
        void theLoggedStatementKeepsOneUniqueIndex() throws SQLException {
            try (var pool = RelationalTestEngines.realMysql(); var warnings = new Warnings()) {
                RelationalTestEngines.dropTableIfExists(pool, TABLE);
                var sql = new QueryRunner(pool);
                sql.update("CREATE TABLE " + TABLE + "(id VARCHAR(255) PRIMARY KEY, code VARCHAR(64) UNIQUE)");
                new MysqlDataOperator<>(pool, Coupon.class);
                String message = warnings.messages.getFirst();
                sql.update(message.substring(message.indexOf("ALTER TABLE")));
                assertThat(columnType(sql, "code")).isEqualTo("varchar(128)");
                assertThat(sql.query("SELECT COUNT(*) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA = DATABASE() "
                        + "AND TABLE_NAME = ? AND COLUMN_NAME = 'code' AND NON_UNIQUE = 0",
                        new ScalarHandler<Number>(), TABLE).intValue()).isOne();
            }
        }

        private static void refused(org.assertj.core.api.ThrowableAssert.ThrowingCallable write, String reason) {
            assertThatThrownBy(write).isInstanceOf(DataAccessException.class).hasMessageContaining(TABLE)
                    .hasMessageContaining(reason).hasMessageNotContaining("secret").hasCauseInstanceOf(SQLException.class);
        }

        private static String columnType(QueryRunner sql, String column) throws SQLException {
            return sql.query("SELECT COLUMN_TYPE FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() "
                    + "AND TABLE_NAME = ? AND COLUMN_NAME = ?", new ScalarHandler<String>(), TABLE, column);
        }
    }
}
