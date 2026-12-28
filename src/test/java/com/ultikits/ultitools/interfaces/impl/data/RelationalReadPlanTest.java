package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.File;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import javax.sql.DataSource;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;

class RelationalReadPlanTest {
    // Independent oracle for the old whole-row streaming conversion, including the numeric
    // tokens returned by JDBC (a Float widened to a double differs from its decimal text).
    private static final Gson LEGACY = new GsonBuilder().serializeNulls()
            .registerTypeAdapter(LocalDateTime.class, (JsonDeserializer<LocalDateTime>)
                    (value, type, context) -> LocalDateTime.parse(value.getAsString())).create();

    @TempDir File directory;

    enum State { ACTIVE }

    @Table("read_plan")
    static class Row extends BaseDataEntity<String> {
        @Column("amount") int amount = 7;
        @Column("wide") long wide;
        @Column("weight") float weight;
        @Column("precise") double precise;
        @Column("player_id") UUID player;
        @Column("event_time") LocalDateTime time;
        @Column("state_code") State state;
        @Column("counts") List<Integer> counts;
        @Column("payload") JsonElement payload;
        @Column("optional_value") Integer optional = 1;
    }

    @SuppressWarnings("PMD.CheckResultSet") // Stubs the cursor sequence. The handler consumes next().
    static ResultSet cursor(Boolean... remaining) throws java.sql.SQLException {
        ResultSet rs = mock(ResultSet.class);
        when(rs.next()).thenReturn(true, remaining);
        return rs;
    }

    @Test
    void matchesStreamingReaderAcrossJdbcTypes() throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var rows = new SQLiteDataOperator<>(pool, Row.class);
            ResultSet rs = cursor(false);
            ResultSetMetaData metadata = mock(ResultSetMetaData.class);
            when(rs.getMetaData()).thenReturn(metadata);
            String[] labels = {"ID", "amount", "wide", "weight", "precise", "player_id",
                    "event_time", "state_code", "counts", "optional_value", "payload"};
            String[] names = {"id", "amount", "wide", "weight", "precise", "player",
                    "time", "state", "counts", "optional"};
            Object[] values = {"key", "42.0", 9007199254740993L, 1.234567890123E18, 0.1f,
                    UUID.randomUUID().toString(), "2025-06-30T23:59:59.123456789", "ACTIVE", "[1,42.0]", null};
            JsonObject row = new JsonObject();
            when(metadata.getColumnCount()).thenReturn(labels.length);
            for (int i = 0; i < labels.length; i++) {
                when(metadata.getColumnLabel(i + 1)).thenReturn(labels[i]);
                if (i < values.length) {
                    when(rs.getObject(i + 1)).thenReturn(values[i]);
                    row.add(names[i], names[i].equals("counts") ? JsonParser.parseString((String) values[i])
                            : LEGACY.toJsonTree(values[i]));
                }
            }
            when(rs.getString(labels.length)).thenReturn("null");
            Row expected = LEGACY.fromJson(LEGACY.toJson(row), Row.class);
            Row actual = rows.getListHandler().handle(rs).getFirst();
            assertThat(actual).usingRecursiveComparison().ignoringFields("payload").isEqualTo(expected);
            assertThat(actual.payload).isSameAs(JsonNull.INSTANCE);
            assertThat(actual.wide).isEqualTo(9007199254740993L);
            assertThat(actual.precise).isEqualTo(0.1d);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"2147483648", "-2147483649", "3.5"})
    void nestedIntegerFailuresMatchStreamingReader(String invalid) throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var rows = new SQLiteDataOperator<>(pool, Row.class);
            Row row = new Row();
            rows.insert(row);
            assertThatThrownBy(() -> rows.update("counts", "[" + invalid + "]", row.getId()))
                    .isInstanceOf(DataAccessException.class).hasNoCause();
            try (var connection = pool.getConnection();
                 var statement = connection.prepareStatement("UPDATE read_plan SET counts = ?")) {
                statement.setString(1, "[" + invalid + "]");
                statement.executeUpdate();
            }
            assertThatThrownBy(() -> LEGACY.fromJson("{\"counts\":[" + invalid + "]}", Row.class))
                    .isInstanceOf(JsonSyntaxException.class);
            assertThatThrownBy(() -> rows.getById(row.getId())).isInstanceOf(DataAccessException.class)
                    .hasCauseInstanceOf(JsonSyntaxException.class);
        }
    }

    @Table("read_plan")
    static class Replacement extends BaseDataEntity<String> {
        @Column("amount") String text;
    }

    @Test
    void replacingTheOperatorRebuildsItsFieldAndSqlPlan() {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var first = new SQLiteDataOperator<>(pool, Row.class);
            Row initial = new Row();
            first.insert(initial);
            var replacement = new SQLiteDataOperator<>(pool, Replacement.class);
            assertThat(replacement.getById(initial.getId()).text).isEqualTo("7");
            Replacement next = new Replacement();
            next.text = "42.0";
            replacement.insert(next);
            assertThat(first.getById(next.getId()).amount).isEqualTo(42);
        }
    }

    @Test
    void emptyResultSkipsColumnBinding() throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var handler = new SQLiteDataOperator<>(pool, Row.class).getListHandler();
            ResultSet empty = mock(ResultSet.class);
            assertThat(handler.handle(empty)).isEmpty();
            verify(empty, never()).getMetaData();
        }
    }

    @Test
    void bindsEachLabelOncePerResultSetIncludingTrees() throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            var handler = new SQLiteDataOperator<>(pool, Row.class).getListHandler();
            for (int id : List.of(1, 2)) {
                ResultSet rs = cursor(true, true, false);
                ResultSetMetaData metadata = mock(ResultSetMetaData.class);
                when(rs.getMetaData()).thenReturn(metadata);
                when(metadata.getColumnCount()).thenReturn(2);
                when(metadata.getColumnLabel(id)).thenReturn("id");
                when(metadata.getColumnLabel(3 - id)).thenReturn("payload");
                when(rs.getObject(id)).thenReturn("a", "b", "c");
                when(rs.getString(3 - id)).thenReturn("{}", null, "null");
                var results = handler.handle(rs);
                assertThat(results).extracting(Row::getId).containsExactly("a", "b", "c");
                assertThat(results).extracting(row -> row.payload)
                        .containsExactly(new JsonObject(), null, JsonNull.INSTANCE);
                verify(rs).getMetaData();
                verify(metadata).getColumnLabel(1);
                verify(metadata).getColumnLabel(2);
            }
        }
    }

    @Test
    void existenceUsesOneBoundedProbe() throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory)) {
            DataSource source = mock(DataSource.class);
            when(source.getConnection()).thenAnswer(call -> pool.getConnection());
            var rows = new SQLiteDataOperator<>(source, Row.class);
            rows.insert(new Row());
            Connection connection = mock(Connection.class, delegatesTo(pool.getConnection()));
            doReturn(connection).when(source).getConnection();
            assertThat(rows.exist(WhereCondition.eq("amount", 7))).isTrue();
            verify(connection).prepareStatement("SELECT 1 FROM read_plan WHERE amount = ? LIMIT 1");
        }
    }
}
