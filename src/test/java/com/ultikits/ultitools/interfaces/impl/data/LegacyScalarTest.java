package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.zaxxer.hikari.HikariDataSource;

class LegacyScalarTest {
    @TempDir
    Path directory;

    enum Shade { RED, BLUE }

    @Table("scalar_row")
    static class Row extends BaseDataEntity<String> {
        @Column("owner_id")
        UUID owner = UUID.randomUUID();
        @Column("created_at")
        LocalDateTime created = LocalDateTime.parse("2025-03-01T12:34:56.123");
        @Column("shade")
        Shade shade = Shade.RED;
        @Column("label")
        String label = "\"RED\"";
    }

    private HikariDataSource open(boolean sqlite) {
        return sqlite ? RelationalTestEngines.realSqlite(directory.toFile())
                : RelationalTestEngines.h2MysqlMode("scalar_" + UUID.randomUUID());
    }

    private AbstractRelationalDataOperator<Row> operator(boolean sqlite, HikariDataSource pool) {
        return sqlite ? new SQLiteDataOperator<>(pool, Row.class) : new MysqlDataOperator<>(pool, Row.class);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void quotedConditions(boolean sqlite) throws Exception {
        try (var pool = open(sqlite); var connection = pool.getConnection();
                var statement = connection.createStatement()) {
            var rows = operator(sqlite, pool);
            Row row = new Row();
            rows.insert(row);
            String legacy = "UPDATE scalar_row SET owner_id = '\"" + row.owner
                    + "\"', created_at = '\"" + row.created + "\"', shade = '\"RED\"'";
            statement.executeUpdate(legacy);
            var expected = new WhereCondition[] {WhereCondition.eq("owner_id", row.owner),
                    WhereCondition.eq("created_at", row.created), WhereCondition.eq("shade", Shade.RED)};
            for (WhereCondition condition : expected) {
                assertThat(rows.exist(condition)).as(condition.getColumn()).isTrue();
            }
            assertThat(rows.exist(WhereCondition.eq("label", "RED"))).isFalse();
            assertThat(rows.exist(WhereCondition.eq("shade", Shade.BLUE))).isFalse();
            assertThat(rows.getAll(expected)).singleElement().usingRecursiveComparison().isEqualTo(row);
            row.label = "changed";
            assertThat(rows.updateIf(row, expected)).isTrue();
            assertThat(rows.exist(expected)).isTrue();
            statement.executeUpdate(legacy);
            rows.del(expected);
            assertThat(rows.getById(row.getId())).isNull();
        }
    }
}
