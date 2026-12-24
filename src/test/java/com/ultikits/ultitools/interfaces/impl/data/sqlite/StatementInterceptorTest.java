package com.ultikits.ultitools.interfaces.impl.data.sqlite;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.manager.DataScope;

class StatementInterceptorTest {
    @TempDir Path directory;
    private final SQLiteDataStore store = new SQLiteDataStore();
    private SQLiteDataOperator<Row> rows;

    @Table("intercepted_rows")
    public static class Row extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
    }

    /** Records each operation, and refuses the one named. */
    private static final class Recorder implements StatementInterceptor {
        private final List<String> seen = new ArrayList<>();
        private String refused;

        @Override
        public <T> T around(Connection connection, String sql, Call<T> call) throws SQLException {
            String verb = sql.split(" ")[0];
            seen.add(verb);
            if (verb.equals(refused)) {
                throw new SQLException("refused", "08006");
            }
            return call.run();
        }
    }

    @BeforeEach
    void open() {
        DataScope scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(directory.toFile());
        rows = (SQLiteDataOperator<Row>) store.getOperatorUnchecked(scope, Row.class);
    }

    @AfterEach
    void close() {
        store.destroyAllOperators();
    }

    @Test
    void runsAroundStatementsBatchesCommitAndRollback() {
        var recorder = new Recorder();
        rows.intercept(recorder);

        rows.insertAll(List.of(new Row()));
        assertThat(recorder.seen).containsExactly("INSERT", "COMMIT");
        recorder.seen.clear();
        assertThatThrownBy(() -> rows.transaction(() -> {
            rows.getById("absent");
            throw new IllegalStateException("stop");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(recorder.seen).containsExactly("SELECT", "ROLLBACK");

        recorder.refused = "COMMIT";
        assertThatThrownBy(() -> rows.insertAll(List.of(new Row()))).isInstanceOf(DataAccessException.class);
        rows.intercept(null);
        recorder.seen.clear();
        assertThat(rows.getById("absent")).isNull();
        assertThat(rows.getAll()).hasSize(1);
        assertThat(recorder.seen).isEmpty();
    }

    @Test
    void refusesAnOperatorWithoutTheStoresPool() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("own.db"));
        var own = new SQLiteDataOperator<>(source, Row.class);
        assertThatThrownBy(() -> own.intercept(new Recorder())).isInstanceOf(IllegalStateException.class);
    }
}
