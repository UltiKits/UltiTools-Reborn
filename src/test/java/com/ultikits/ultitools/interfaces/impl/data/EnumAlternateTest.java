package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;

class EnumAlternateTest {
    @TempDir
    Path directory;

    enum Shade {
        PRIOR, @SerializedName("previous") PREVIOUS,
        @SerializedName("\"first\"") QUOTED,
        @SerializedName("first") FIRST,
        @SerializedName(value = "mixed", alternate = {"a&b", "c<d", "x&y", "first", "old", "prior"}) MIXED,
        @SerializedName("old") OTHER,
        @SerializedName("x\\u0026y") LITERAL
    }

    @Table("alternate_row")
    static class Row extends BaseDataEntity<String> {
        @Column("shade")
        Shade shade = Shade.MIXED;
    }

    @Test
    void caseInsensitiveH2() {
        try (var pool = RelationalTestEngines.h2MysqlMode("case_" + UUID.randomUUID() + ";IGNORECASE=TRUE")) {
            var rows = new MysqlDataOperator<>(pool, Row.class);
            assertExactMatches(rows);
            assertEquals(2, rows.getAll().size());
        }
    }

    @Test
    void caseInsensitiveSqlite() throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile());
                var connection = pool.getConnection(); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE alternate_row (id TEXT PRIMARY KEY, shade TEXT COLLATE NOCASE)");
            var rows = new SQLiteDataOperator<>(pool, Row.class);
            assertExactMatches(rows);
            assertEquals(2, rows.getAll().size());
        }
    }

    static void assertExactMatches(AbstractRelationalDataOperator<Row> rows) {
        for (Shade current : new Shade[] {Shade.PRIOR, Shade.PREVIOUS}) {
            Row row = new Row();
            row.shade = current;
            rows.insert(row);
            var match = WhereCondition.eq("shade", "mixed");
            assertThat(rows.getById(row.getId()).shade).isEqualTo(current);
            assertThat(rows.exist(match)).isFalse();
            row.shade = Shade.MIXED;
            assertThat(rows.updateIf(row, match)).isFalse();
            rows.del(match);
            assertThat(rows.getById(row.getId()).shade).isEqualTo(current);
            assertThat(rows.exist(WhereCondition.eq("shade", current))).isTrue();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void quotedAliasesAfterColumnUpdate(boolean sqlite) throws Exception {
        try (var pool = sqlite ? RelationalTestEngines.realSqlite(directory.toFile())
                : RelationalTestEngines.h2MysqlMode("quoted_" + UUID.randomUUID())) {
            AbstractRelationalDataOperator<Row> rows = sqlite
                    ? new SQLiteDataOperator<>(pool, Row.class) : new MysqlDataOperator<>(pool, Row.class);
            Row row = new Row();
            rows.insert(row);
            rows.update("shade", Shade.MIXED, row.getId());
            var match = WhereCondition.eq("shade", Shade.MIXED);
            assertThat(rows.getById(row.getId()).shade).isEqualTo(Shade.MIXED);
            assertThat(rows.exist(match)).isTrue();
            try (var connection = pool.getConnection();
                    var seed = connection.prepareStatement("UPDATE alternate_row SET shade = ?")) {
                seed.setString(1, "\"a\\u0026b\"");
                seed.executeUpdate();
                assertThat(rows.exist(WhereCondition.eq("shade", "a&b"))).isTrue();
                assertThat(rows.getById(row.getId()).shade).isEqualTo(Shade.MIXED);
                assertThat(rows.updateIf(row, match)).isTrue();
                seed.executeUpdate();
                rows.del(match);
                assertThat(rows.getById(row.getId())).isNull();

                Row literal = new Row();
                rows.insert(literal);
                seed.setString(1, "\"first\"");
                seed.executeUpdate();
                rows.del(WhereCondition.eq("shade", Shade.FIRST));
                assertThat(rows.getById(literal.getId()).shade).isEqualTo(Shade.QUOTED);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void currentNamesWinRegardlessOfDeclarationOrder(boolean sqlite) {
        try (var pool = sqlite ? RelationalTestEngines.realSqlite(directory.toFile())
                : RelationalTestEngines.h2MysqlMode("current_" + UUID.randomUUID())) {
            AbstractRelationalDataOperator<Row> rows = sqlite
                    ? new SQLiteDataOperator<>(pool, Row.class) : new MysqlDataOperator<>(pool, Row.class);
            for (Shade current : new Shade[] {Shade.OTHER, Shade.FIRST}) {
                Row row = new Row();
                row.shade = current;
                rows.insert(row);
                var match = WhereCondition.eq("shade", "mixed");
                assertThat(rows.getById(row.getId()).shade).isEqualTo(current);
                row.shade = Shade.MIXED;
                assertThat(rows.updateIf(row, match)).isFalse();
                rows.del(match);
                assertThat(rows.getById(row.getId()).shade).isEqualTo(current);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void renamedAliases(boolean sqlite) throws Exception {
        try (var pool = sqlite ? RelationalTestEngines.realSqlite(directory.toFile())
                : RelationalTestEngines.h2MysqlMode("alternate_" + UUID.randomUUID())) {
            AbstractRelationalDataOperator<Row> rows = sqlite
                    ? new SQLiteDataOperator<>(pool, Row.class) : new MysqlDataOperator<>(pool, Row.class);
            Row row = new Row();
            rows.insert(row);
            try (var connection = pool.getConnection();
                    var seed = connection.prepareStatement("UPDATE alternate_row SET shade = ? WHERE id = ?")) {
                seed.setString(2, row.getId());
                var match = WhereCondition.eq("shade", Shade.MIXED);
                for (String stored : new String[] {"a\\u0026b", "a&b", "c\\u003cd", "c<d", "x&y"}) {
                    seed.setString(1, stored);
                    seed.executeUpdate();
                    assertThat(rows.getById(row.getId()).shade).as(stored).isEqualTo(Shade.MIXED);
                    assertThat(rows.getAll(match)).hasSize(1);
                    assertThat(rows.exist(WhereCondition.eq("shade", "mixed"))).isTrue();
                    assertThat(rows.updateIf(row, match)).isTrue();
                }
                seed.setString(1, "x\\u0026y");
                seed.executeUpdate();
                assertThat(rows.getById(row.getId()).shade).isEqualTo(Shade.LITERAL);
                assertThat(rows.updateIf(row, match)).isFalse();
                rows.del(match);
                assertThat(rows.getById(row.getId())).isNotNull();
                seed.setString(1, "c\\u003cd");
                seed.executeUpdate();
                rows.del(match);
                assertThat(rows.getById(row.getId())).isNull();
            }
        }
    }
}
