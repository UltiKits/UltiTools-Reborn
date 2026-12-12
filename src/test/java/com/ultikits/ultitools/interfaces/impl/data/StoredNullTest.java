package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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
            checkRoundTrip(new SQLiteDataOperator<>(pool, Row.class));
        }
    }

    @Test
    void mysqlOperator() throws IllegalAccessException {
        try (var pool = RelationalTestEngines.h2MysqlMode("stored_nulls")) {
            checkRoundTrip(new MysqlDataOperator<>(pool, Row.class));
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
        assertCleared(openJson().getById(id));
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
        assertCleared(operator.getById(id));

        Row existing = new Row();
        operator.insert(existing);
        existing.note = null;
        existing.rankValue = null;
        operator.update(existing);
        assertCleared(operator.getById(existing.getId()));
        return id;
    }

    private void assertCleared(Row row) {
        assertThat(row.note).isNull();
        assertThat(row.rankValue).isNull();
    }
}
