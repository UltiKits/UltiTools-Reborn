package com.ultikits.ultitools.testkit.doubles;

import java.util.HashMap;
import java.util.Map;

import org.jetbrains.annotations.ApiStatus;
import org.sqlite.SQLiteDataSource;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Experimental in-memory database for unit tests, usable by module authors and external plugin
 * developers without starting UltiTools:
 * <pre>{@code
 * try (var database = new TestDatabase()) {
 *     var service = new HomeService(database.operator(Home.class));
 *     ...
 * }
 * }</pre>
 * The operators are the framework's own SQLite operators, so conditions, transactions, generated ids
 * and entity callbacks behave as they do on SQLite. This does not show how JSON or MySQL behaves.
 *
 * <p>All operators of one instance share one database, and so one transaction; instances are
 * separate. The database has a single connection: work on another thread waits while a transaction
 * is open, and fails after five seconds.
 *
 * @since 7.10.0
 */
@ApiStatus.Experimental
public final class TestDatabase implements AutoCloseable {
    private final HikariDataSource connections;
    private final TransactionManager transactions;
    private final Map<Class<?>, DataOperator<?>> operators = new HashMap<>();

    /** Creates an empty database. */
    public TestDatabase() {
        var sqlite = new SQLiteDataSource();
        sqlite.setUrl("jdbc:sqlite::memory:");
        var config = new HikariConfig();
        config.setDataSource(sqlite);
        // The database lives in its connection, so there must be exactly one and it must never be replaced.
        config.setMaximumPoolSize(1);
        config.setMaxLifetime(0);
        config.setIdleTimeout(0);
        config.setConnectionTimeout(5_000);
        connections = new HikariDataSource(config);
        transactions = new DataSourceTransactionManager(connections);
    }

    /**
     * Returns the operator for an entity class, creating its table on the first call.
     *
     * @param entity a class annotated with {@code @Table}
     * @param <T>    the entity type
     * @return the same operator for every call with this class
     */
    @SuppressWarnings("unchecked")
    public synchronized <T extends BaseDataEntity<String>> DataOperator<T> operator(Class<T> entity) {
        return (DataOperator<T>) operators.computeIfAbsent(entity, ignored -> {
            var operator = new SQLiteDataOperator<>(connections, entity);
            operator.setTransactionManager(transactions);
            return operator;
        });
    }

    /** Discards the database. Its operators cannot be used afterwards. */
    @Override
    public void close() {
        connections.close();
    }
}
