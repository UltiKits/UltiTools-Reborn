package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.zaxxer.hikari.HikariDataSource;

class RelationalJsonTreeTest {
    @Table("tree_rows")
    static class Row extends BaseDataEntity<String> {
        @Column(value = "object_data", type = "TEXT")
        JsonObject objectData = new JsonObject();
        @Column("items")
        JsonArray items;
        @Column("scalar")
        JsonPrimitive scalar;
        @Column("payload")
        JsonElement payload;
        @Column("null_node")
        JsonNull nullNode;
        @Column("literal")
        String literal;
    }

    @Nested
    class Sqlite extends Contract {
        @BeforeEach
        void open(@TempDir File directory) {
            pool = RelationalTestEngines.realSqlite(directory);
            operator = new SQLiteDataOperator<>(pool, Row.class);
        }
    }

    @Nested
    class Mysql extends Contract {
        @BeforeEach
        void open() {
            pool = RelationalTestEngines.h2MysqlMode("tree_" + UUID.randomUUID());
            operator = new MysqlDataOperator<>(pool, Row.class);
        }
    }

    abstract class Contract {
        HikariDataSource pool;
        DataOperator<Row> operator;

        @AfterEach
        void close() {
            pool.close();
        }

        @Test
        void legacyTextSurvivesResave() throws Exception {
            for (String text : new String[]{"#ff0000", "  Alex  ", "TRUE", "null trailing", ""}) {
                Row row = insertLegacy("payload", text);
                Row loaded = operator.getById(row.getId());
                operator.update(loaded);
                assertThat(operator.getById(row.getId()).payload).isEqualTo(new JsonPrimitive(text));
            }
        }

        private Row insertLegacy(String column, String text) throws Exception {
            Row row = new Row();
            operator.insert(row);
            try (var connection = pool.getConnection();
                 var statement = connection.prepareStatement(
                         column.equals("payload") ? "UPDATE tree_rows SET payload = ? WHERE id = ?"
                                 : "UPDATE tree_rows SET scalar = ? WHERE id = ?")) {
                statement.setString(1, text);
                statement.setString(2, row.getId());
                statement.executeUpdate();
            }
            return row;
        }

        @Test
        void singleColumnStrings() throws Exception {
            Row row = new Row();
            operator.insert(row);
            for (String text : new String[]{"he said \"hi\"", "C:\\Users\\Bob", "C:\\temp", "true"}) {
                operator.update("scalar", text, row.getId());
                assertThat(operator.getById(row.getId()).scalar).isEqualTo(new JsonPrimitive(text));
            }
            operator.update("`ScAlAr`", "false", row.getId());
            assertThat(operator.getById(row.getId()).scalar).isEqualTo(new JsonPrimitive("false"));
        }

        @Test
        void legacyRawAndEscapedStrings() throws Exception {
            for (String text : new String[]{"C:\\Users\\Bob", "he said \"hi\""}) {
                Row row = insertLegacy("scalar", text);
                assertThat(operator.getById(row.getId()).scalar).isEqualTo(new JsonPrimitive(text));
                String escaped = new JsonPrimitive(text).toString();
                row = insertLegacy("scalar", escaped.substring(1, escaped.length() - 1));
                assertThat(operator.getById(row.getId()).scalar).isEqualTo(new JsonPrimitive(text));
            }
        }

        @Test
        void equalityIncludesLegacyAndNewStrings() throws Exception {
            Row legacy = insertLegacy("scalar", "red");
            Row quoted = insertLegacy("scalar", "\"red\"");
            Row current = new Row();
            current.scalar = new JsonPrimitive("red");
            operator.insert(current);
            assertThat(operator.getAll(WhereCondition.eq("scalar", "red")))
                    .extracting(Row::getId).containsExactlyInAnyOrder(legacy.getId(), quoted.getId(), current.getId());

            operator.update("scalar", "true", current.getId());
            assertThat(operator.getAll(WhereCondition.eq("scalar", "true")))
                    .extracting(Row::getId).containsExactly(current.getId());
        }

        @Test
        void defaultColumnStillFitsLongStrings() {
            Row row = new Row();
            row.scalar = new JsonPrimitive("x".repeat(254));
            operator.insert(row);
            assertThat(operator.getById(row.getId()).scalar).isEqualTo(row.scalar);
        }

        @Test
        void checkTrees() throws IllegalAccessException {
            Row row = new Row();
            row.items = new JsonArray();
            row.items.add(true);
            row.items.add(JsonNull.INSTANCE);
            row.nullNode = JsonNull.INSTANCE;
            row.objectData.add("missing", JsonNull.INSTANCE);
            row.objectData.add("nested", row.items);
            row.payload = row.objectData;
            row.scalar = new JsonPrimitive("true");
            row.literal = row.objectData.toString();
            operator.insert(row);

            Row loaded = operator.getById(row.getId());
            assertThat(loaded.objectData).isEqualTo(row.objectData);
            assertThat(loaded.items).isEqualTo(row.items);
            assertThat(loaded.payload).isEqualTo(row.payload);
            assertThat(loaded.scalar).isEqualTo(row.scalar);
            assertThat(loaded.literal).isEqualTo(row.literal);
            assertThat(loaded.nullNode).isSameAs(JsonNull.INSTANCE);

            row.objectData = null;
            row.nullNode = null;
            row.items = null;
            row.scalar = new JsonPrimitive(42);
            row.payload = new JsonPrimitive(false);
            operator.update(row);
            loaded = operator.getById(row.getId());
            assertThat(loaded.objectData).isNull();
            assertThat(loaded.nullNode).isNull();
            assertThat(loaded.items).isNull();
            assertThat(loaded.scalar).isEqualTo(row.scalar);
            assertThat(loaded.payload).isEqualTo(row.payload);

            operator.update("scalar", "old text", row.getId());
            assertThat(operator.getById(row.getId()).scalar).isEqualTo(new JsonPrimitive("old text"));
        }
    }
}
