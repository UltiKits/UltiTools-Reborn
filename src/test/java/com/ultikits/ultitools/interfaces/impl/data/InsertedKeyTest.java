package com.ultikits.ultitools.interfaces.impl.data;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.NullIdRowsTest.DerivedIdEntity;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;

class InsertedKeyTest {
    @TempDir Path directory;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void forwardingManagerRollsBackToThePreviousBinding(boolean hasPrevious) throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile())) {
            var rows = new SQLiteDataOperator<>(pool, DerivedIdEntity.class);
            var manager = new DataSourceTransactionManager(pool);
            var forwarding = (JdbcTransactionManager) Proxy.newProxyInstance(
                    JdbcTransactionManager.class.getClassLoader(), new Class<?>[]{JdbcTransactionManager.class},
                    (proxy, method, args) -> method.invoke(manager, args));
            rows.setTransactionManager(forwarding);
            var row = new DerivedIdEntity("a", "original");
            if (hasPrevious) {
                rows.insert(row);
            } else {
                rows.insert(new DerivedIdEntity("a", "original"));
            }

            row.setId("b");
            forwarding.begin();
            try {
                rows.insert(row);
            } finally {
                forwarding.rollback();
            }

            rows.insert(new DerivedIdEntity("b", "replacement"));
            if (!hasPrevious) {
                row.setId("a");
            }
            row.setName("retry");
            rows.update(row);
            assertThat(rows.getById("b").getName()).isEqualTo("replacement");
            assertThat(rows.getById("a").getName()).isEqualTo("retry");
        }
    }

    @Test
    void sameInstanceKeepsIndependentKeysInTwoDatabases() throws Exception {
        try (var first = RelationalTestEngines.realSqlite(directory.toFile());
             var second = RelationalTestEngines.realSqlite(Files.createDirectory(directory.resolve("second")).toFile())) {
            var a = new SQLiteDataOperator<>(first, DerivedIdEntity.class);
            var b = new SQLiteDataOperator<>(second, DerivedIdEntity.class);
            var row = new DerivedIdEntity("a", "original");
            a.insert(new DerivedIdEntity("b", "other"));
            a.insert(row);
            row.setId("b");
            b.insertAll(List.of(row));

            row.setId("a");
            row.setName("changed");
            a.update(row);
            assertThat(a.getById("b").getName()).isEqualTo("other");
            assertThat(a.getById("a").getName()).isEqualTo("changed");
            assertThat(b.getById("b").getName()).isEqualTo("original");
            b.updateAll(List.of(row));
            assertThat(b.getById("b").getName()).isEqualTo("changed");
        }
    }

    @Test
    void autoCommitUsesTheBoundKeyForConditionalUpdatesAcrossOperators() {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile())) {
            var rows = new SQLiteDataOperator<>(pool, DerivedIdEntity.class);
            var row = new DerivedIdEntity("a&b", "original");
            rows.insert(row);
            rows.insert(new DerivedIdEntity("b", "other"));
            row.setId("b");
            row.setName("changed");
            var writer = new SQLiteDataOperator<>(pool, DerivedIdEntity.class);
            assertThat(writer.updateIf(row)).isTrue();
            assertThat(rows.getById("b").getName()).isEqualTo("other");
            assertThat(rows.getAll()).extracting(DerivedIdEntity::getName)
                    .containsExactlyInAnyOrder("changed", "other");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void committedInsertKeepsItsKeyWithoutReloading(boolean batch) throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile())) {
            var rows = new SQLiteDataOperator<>(pool, DerivedIdEntity.class);
            var manager = new DataSourceTransactionManager(pool);
            rows.setTransactionManager(manager);
            var row = new DerivedIdEntity("a", "original");
            rows.insert(new DerivedIdEntity("b", "other"));
            manager.begin();
            if (batch) {
                rows.insertAll(List.of(row));
            } else {
                rows.insert(row);
            }
            manager.commit();

            row.setId("b");
            row.setName("changed");
            if (batch) {
                rows.updateAll(List.of(row));
            } else {
                rows.update(row);
            }
            assertThat(rows.getById("b").getName()).isEqualTo("other");
            assertThat(rows.getById("a").getName()).isEqualTo("changed");
            assertThat(rows.getById("a").getId()).isEqualTo("b");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rollbackDiscardsTheKeyAfterAnUpdateInTheTransaction(boolean batch) throws Exception {
        try (var pool = RelationalTestEngines.realSqlite(directory.toFile())) {
            var rows = new SQLiteDataOperator<>(pool, DerivedIdEntity.class);
            var manager = new DataSourceTransactionManager(pool);
            rows.setTransactionManager(manager);
            rows.insert(new DerivedIdEntity("b", "other"));
            var row = new DerivedIdEntity("a", "original");
            manager.begin();
            try {
                if (batch) {
                    rows.insertAll(List.of(row));
                } else {
                    rows.insert(row);
                }
                row.setId("b");
                row.setName("pending");
                if (batch) {
                    rows.updateAll(List.of(row));
                } else {
                    rows.update(row);
                }
                assertThat(rows.getById("b").getName()).isEqualTo("other");
                assertThat(rows.getById("a").getName()).isEqualTo("pending");
            } finally {
                manager.rollback();
            }
            rows.insert(new DerivedIdEntity("a", "replacement"));
            row.setName("retry");
            if (batch) {
                rows.updateAll(List.of(row));
            } else {
                rows.update(row);
            }
            assertThat(rows.getById("a").getName()).isEqualTo("replacement");
            assertThat(rows.getById("b").getName()).isEqualTo("retry");
        }
    }
}
