package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonSyntaxException;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;

class RelationalJsonColumnTest {
    record Point(int x, int y) {}

    @Table("json_column_row")
    static class Row extends BaseDataEntity<String> {
        @Column("tag_list") List<String> tags;
        @Column("counts") Map<String, Integer> counts;
        @Column("pos") Point position;
        @Column("label") String label;
        @Column("created") LocalDateTime created;
    }

    static class Label<T> extends BaseDataEntity<String> {
        @Column("label") T label;
    }

    @Table("text_label")
    static class TextLabel extends Label<String> {
        @Column("description") StringBuilder description;
    }

    @Table("integer_row")
    static class IntegerRow extends BaseDataEntity<String> {
        @Column(value = "balance", type = "INTEGER") int balance;
        @Column("quantity") int quantity;
    }

    @Test
    void integerOverflow(@TempDir File folder) throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(folder)) {
            var rows = new SQLiteDataOperator<>(pool, IntegerRow.class);
            IntegerRow row = new IntegerRow();
            rows.insert(row);
            assertThatThrownBy(() -> rows.update("balance", 2147483648L, row.getId()))
                    .isInstanceOf(DataAccessException.class).hasNoCause();
            try (var connection = pool.getConnection(); var statement = connection.createStatement()) {
                statement.executeUpdate("UPDATE integer_row SET balance = 2147483648");
            }
            assertThatThrownBy(() -> rows.getById(row.getId())).isInstanceOf(DataAccessException.class)
                    .hasCauseInstanceOf(JsonSyntaxException.class);
        }
    }

    @Test
    void integerDecimalText(@TempDir File folder) {
        try (var pool = RelationalTestEngines.realSqlite(folder)) {
            var rows = new SQLiteDataOperator<>(pool, IntegerRow.class);
            IntegerRow row = new IntegerRow();
            rows.insert(row);
            rows.update("quantity", "42.0", row.getId());
            assertThat(rows.getById(row.getId()).quantity).isEqualTo(42);
        }
    }

    @Test
    void scalarBuilder(@TempDir File folder) {
        try (var pool = RelationalTestEngines.realSqlite(folder)) {
            var rows = new SQLiteDataOperator<>(pool, TextLabel.class);
            TextLabel row = new TextLabel();
            row.description = new StringBuilder("[1,2]");
            rows.insert(row);
            assertThat(rows.getById(row.getId()).description.toString()).isEqualTo("[1,2]");
            rows.delById(row.getId());
            assertThat(rows.getAll()).isEmpty();
        }
    }

    @Test
    void scalarGenericString(@TempDir File folder) {
        try (var pool = RelationalTestEngines.realSqlite(folder)) {
            var rows = new SQLiteDataOperator<>(pool, TextLabel.class);
            TextLabel row = new TextLabel();
            row.label = "[VIP] Bob";
            rows.insert(row);
            assertThat(rows.getById(row.getId()).label).isEqualTo("[VIP] Bob");
        }
    }

    @Test
    void sqlite(@TempDir File folder) {
        try (var pool = RelationalTestEngines.realSqlite(folder)) {
            Row loaded = roundTrip(new SQLiteDataOperator<>(pool, Row.class));
            assertThat(loaded.tags).containsExactly("x", "y");
        }
    }

    @Test
    void mysqlMode() {
        try (var pool = RelationalTestEngines.h2MysqlMode("json_" + UUID.randomUUID())) {
            Row loaded = roundTrip(new MysqlDataOperator<>(pool, Row.class));
            assertThat(loaded.tags).containsExactly("x", "y");
        }
    }

    static Row roundTrip(DataOperator<Row> rows) {
        Row missing = new Row();
        rows.insert(missing);
        assertThat(rows.getById(missing.getId()).tags).isNull();

        Row populated = new Row();
        populated.tags = List.of("x", "y");
        populated.counts = Map.of("k", 1);
        populated.position = new Point(1, 2);
        populated.label = "[1,2]";
        populated.created = LocalDateTime.of(2026, 1, 2, 3, 4);
        rows.insert(populated);
        Row loaded = rows.getById(populated.getId());
        assertThat(loaded.counts).isEqualTo(populated.counts);
        assertThat(loaded.position).isEqualTo(populated.position);
        assertThat(loaded.label).isEqualTo(populated.label);
        assertThat(loaded.created).isEqualTo(populated.created);

        Row empty = new Row();
        empty.tags = List.of();
        empty.counts = Map.of();
        rows.insert(empty);
        assertThat(rows.getById(empty.getId()).tags).isEmpty();
        assertThat(rows.getById(empty.getId()).counts).isEmpty();
        assertThat(rows.page(1, 10)).hasSize(3);
        rows.delById(populated.getId());
        assertThat(rows.getAll()).hasSize(2);
        return loaded;
    }
}
