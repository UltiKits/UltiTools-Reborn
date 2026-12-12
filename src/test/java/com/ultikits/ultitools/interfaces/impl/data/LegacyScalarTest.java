package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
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

    enum Shade {
        RED, BLUE,
        @SerializedName("\"gold\"") GOLD,
        @SerializedName("red&blue") MIXED,
        @SerializedName("literal\\n") LITERAL
    }

    enum Tint {
        RED,
        @SerializedName("\"RED\"") QUOTED,
        @SerializedName("red&blue") MIXED,
        @SerializedName("red\\u0026blue") ESCAPED
    }

    @JsonAdapter(CodeAdapter.class)
    enum Code { SMALL, LARGE }

    static class CodeAdapter extends TypeAdapter<Code> {
        @Override
        public void write(JsonWriter out, Code value) throws IOException {
            out.value(value == Code.SMALL ? 2 : 123);
        }

        @Override
        public Code read(JsonReader in) throws IOException {
            return in.nextInt() == 2 ? Code.SMALL : Code.LARGE;
        }
    }

    @Table("scalar_row")
    static class Row extends BaseDataEntity<String> {
        @Column("owner_id")
        UUID owner = UUID.randomUUID();
        @Column("created_at")
        LocalDateTime created = LocalDateTime.parse("2025-03-01T12:34:56.123");
        @Column("shade")
        Shade shade = Shade.RED;
        @Column("tint")
        Tint tint;
        @Column("code")
        Code code = Code.SMALL;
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

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void escapedAliases(boolean sqlite) throws Exception {
        try (var pool = open(sqlite); var connection = pool.getConnection();
                var statement = connection.createStatement()) {
            var rows = operator(sqlite, pool);
            Row row = new Row();
            row.shade = Shade.MIXED;
            rows.insert(row);
            assertThat(rows.getById(row.getId()).shade).isEqualTo(Shade.MIXED);
            try (var result = statement.executeQuery("SELECT shade FROM scalar_row")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString(1)).isEqualTo("red&blue");
            }

            try (var update = connection.prepareStatement("UPDATE scalar_row SET shade = ?")) {
                update.setString(1, "red\\u0026blue");
                update.executeUpdate();
            }
            assertThat(rows.getById(row.getId()).shade).isEqualTo(Shade.MIXED);
            assertThat(rows.exist(WhereCondition.eq("shade", Shade.MIXED))).isTrue();
            row.shade = Shade.LITERAL;
            rows.update(row);
            assertThat(rows.getById(row.getId()).shade).isEqualTo(Shade.LITERAL);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void numericEnumAdapter(boolean sqlite) {
        try (var pool = open(sqlite)) {
            var rows = operator(sqlite, pool);
            Row small = new Row();
            Row large = new Row();
            large.code = Code.LARGE;
            rows.insert(small);
            rows.insert(large);
            assertThat(rows.getAll(WhereCondition.eq("code", "123")))
                    .extracting(row -> row.code).containsExactly(Code.LARGE);
            var condition = WhereCondition.eq("code", Code.LARGE);
            assertThat(rows.getAll(condition)).extracting(row -> row.code).containsExactly(Code.LARGE);
            rows.del(condition);
            assertThat(rows.getAll(WhereCondition.eq("code", Code.SMALL)))
                    .extracting(row -> row.code).containsExactly(Code.SMALL);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void literalAliasesWinOverLegacySpellings(boolean sqlite) {
        try (var pool = open(sqlite)) {
            var rows = operator(sqlite, pool);
            assertDistinct(rows, Tint.RED, "RED", Tint.QUOTED);
            assertDistinct(rows, Tint.MIXED, Tint.MIXED, Tint.ESCAPED);
        }
    }

    private void assertDistinct(AbstractRelationalDataOperator<Row> rows, Tint target,
                                Object value, Tint literal) {
        Row first = new Row();
        first.tint = target;
        Row second = new Row();
        second.tint = literal;
        rows.insert(first);
        rows.insert(second);
        assertThat(rows.getById(second.getId()).tint).isEqualTo(literal);
        var condition = WhereCondition.eq("tint", value);
        assertThat(rows.getAll(condition)).extracting(row -> row.tint).containsExactly(target);
        second.label = "changed";
        assertThat(rows.updateIf(second, condition)).isFalse();
        rows.del(condition);
        assertThat(rows.getById(first.getId())).isNull();
        assertThat(rows.getById(second.getId()).tint).isEqualTo(literal);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void quotedAliasRoundTrips(boolean sqlite) {
        try (var pool = open(sqlite)) {
            var rows = operator(sqlite, pool);
            Row row = new Row();
            row.shade = Shade.GOLD;
            rows.insert(row);
            assertThat(rows.getById(row.getId()).shade).isEqualTo(Shade.GOLD);
        }
    }
}
