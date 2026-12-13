package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;

class StoredNullTest {
    @TempDir
    Path directory;

    @Table("stored_nulls")
    public static class Row extends BaseDataEntity<String> {
        @Column("note")
        private String note = "default";

        @Column("rank_value")
        private Integer rankValue = 1;

        private String legacy = "local";

        @Column("attempts")
        private int attempts = 7;
    }

    @Table("tree_rows")
    public static class TreeRow extends BaseDataEntity<String> {
        @Column("info")
        private JsonObject info = new JsonObject();

        @Column("items")
        private JsonArray items = new JsonArray();
    }

    @Test
    void jsonTreeFieldsCanBeClearedAndReopened() throws IllegalAccessException {
        String path = directory.resolve("trees").toString();
        var operator = new SimpleJsonDataOperator<>(path, TreeRow.class);
        String id = checkTreeRoundTrip(operator);
        operator.update("info", null, id);
        operator.flush();
        assertTreesNull(new SimpleJsonDataOperator<>(path, TreeRow.class).getById(id));
    }

    @Test
    void sqliteReadsNullTreeFields() throws IllegalAccessException {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile())) {
            String id = checkTreeRoundTrip(new SQLiteDataOperator<>(pool, TreeRow.class));
            assertThat(id).isNotBlank();
        }
    }

    @Test
    void mysqlReadsNullTreeFields() throws IllegalAccessException {
        try (var pool = RelationalTestEngines.h2MysqlMode("tree_rows")) {
            String id = checkTreeRoundTrip(new MysqlDataOperator<>(pool, TreeRow.class));
            assertThat(id).isNotBlank();
        }
    }

    private String checkTreeRoundTrip(DataOperator<TreeRow> operator) throws IllegalAccessException {
        TreeRow row = new TreeRow();
        row.info = null;
        row.items = null;
        operator.insert(row);
        assertTreesNull(operator.getById(row.getId()));

        TreeRow existing = new TreeRow();
        operator.insert(existing);
        existing.info = null;
        existing.items = null;
        operator.update(existing);
        assertTreesNull(operator.getById(existing.getId()));
        return existing.getId();
    }

    private void assertTreesNull(TreeRow row) {
        assertThat(row.info).isNull();
        assertThat(row.items).isNull();
    }

    @Test
    void oldColumnsCannotOverwriteUnmappedFields() throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile());
             var connection = pool.getConnection();
             var statement = connection.createStatement()) {
            var operator = new SQLiteDataOperator<>(pool, Row.class);
            Row row = new Row();
            operator.insert(row);
            statement.execute("ALTER TABLE stored_nulls ADD COLUMN legacy VARCHAR(32)");
            assertThat(operator.getById(row.getId()).legacy).isEqualTo("local");
        }
    }

    @Test
    void sqlite() throws IllegalAccessException {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile())) {
            String id = checkRoundTrip(new SQLiteDataOperator<>(pool, Row.class));
            assertThat(id).isNotBlank();
        }
    }

    @Test
    void mysqlOperator() throws IllegalAccessException {
        try (var pool = RelationalTestEngines.h2MysqlMode("stored_nulls")) {
            String id = checkRoundTrip(new MysqlDataOperator<>(pool, Row.class));
            assertThat(id).isNotBlank();
        }
    }

    private SimpleJsonDataOperator<Row> openJson() {
        return new SimpleJsonDataOperator<>(directory.resolve("rows").toString(), Row.class);
    }

    @Test
    void jsonSurvivesReopen() throws IllegalAccessException {
        var operator = openJson();
        String id = checkRoundTrip(operator);
        operator.flush();
        assertUpdated(openJson().getById(id));
    }

    @Test
    void missingJsonFieldsAndNullPrimitivesKeepInitializers() throws IOException {
        Path rows = Files.createDirectory(directory.resolve("rows"));
        Files.writeString(rows.resolve("old.json"), "{\"id\":\"old\",\"attempts\":null}");
        Row row = openJson().getById("old");
        assertThat(row.note).isEqualTo("default");
        assertThat(row.rankValue).isOne();
        assertThat(row.attempts).isEqualTo(7);
    }

    private String checkRoundTrip(DataOperator<Row> operator) throws IllegalAccessException {
        Row row = new Row();
        row.note = null;
        row.rankValue = null;
        operator.insert(row);
        String id = row.getId();
        Row loaded = operator.getById(id);
        assertCleared(loaded);
        loaded.attempts++;
        operator.update(loaded);
        assertUpdated(operator.getById(id));

        Row existing = new Row();
        operator.insert(existing);
        existing.note = null;
        existing.rankValue = null;
        operator.update(existing);
        assertCleared(operator.getById(existing.getId()));
        return id;
    }

    private void assertUpdated(Row row) {
        assertCleared(row);
        assertThat(row.attempts).isEqualTo(8);
    }

    private void assertCleared(Row row) {
        assertThat(row.note).isNull();
        assertThat(row.rankValue).isNull();
    }
}
