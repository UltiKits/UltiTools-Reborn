package com.ultikits.ultitools.testkit.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.bukkit.plugin.java.JavaPlugin;
import org.mockbukkit.mockbukkit.ServerMock;

import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.StatementInterceptor;
import com.ultikits.ultitools.testkit.data.StorageFaults;

/** The failures planned for the databases of one in-process server. */
final class StorageFaultPlan implements StorageFaults {
    /** The write statements that the framework's operators send. */
    private static final Pattern WRITE =
            Pattern.compile("(INSERT INTO|UPDATE|DELETE FROM) ([^\\s(]+).*", Pattern.DOTALL);

    private final List<UltiToolsPlugin> modules;
    private final ServerMock server;
    private final Map<Object, Database> databases = new IdentityHashMap<>();

    StorageFaultPlan(List<UltiToolsPlugin> modules, ServerMock server) {
        this.modules = modules;
        this.server = server;
    }

    @Override
    public <T extends BaseDataEntity<String>> Writes on(Class<T> entity) {
        DataAccessException refusal = null;
        for (Object plugin : Stream.concat(modules.stream(), Stream.of(server.getPluginManager().getPlugins())).toList()) {
            try {
                if (plugin instanceof UltiToolsPlugin module) {
                    return writes(module, module.getDataOperator(entity), entity);
                }
                if (plugin instanceof JavaPlugin external && UltiToolsAPI.isConnected(external)) {
                    return writes(external, UltiToolsAPI.getDataOperator(external, entity), entity);
                }
            } catch (DataAccessException failure) {
                if (failure.getErrorCode() != ErrorCode.ENTITY_NOT_OWNED) {
                    throw failure;
                }
                refusal = failure;
            }
        }
        throw InProcessDiagnostic.STORAGE_FAULT_TARGET.failure(
                "No listed module or connected external plugin owns " + entity.getName() + ".", refusal);
    }

    private <T extends BaseDataEntity<String>> Writes writes(Object owner, DataOperator<T> operator, Class<T> entity) {
        if (!(operator instanceof SQLiteDataOperator<T> sqlite)) {
            throw InProcessDiagnostic.STORAGE_FAULT_TARGET.failure(entity.getName() + " is not stored in SQLite.", null);
        }
        Database database;
        synchronized (databases) {
            database = databases.computeIfAbsent(owner, ignored -> new Database());
        }
        sqlite.intercept(database);
        return new TableWrites(database, entity.getSimpleName(), entity.getAnnotation(Table.class).value());
    }

    /** Ends every plan and returns those that never took effect. */
    List<String> drain() {
        synchronized (databases) {
            return databases.values().stream().flatMap(database -> database.drain().stream()).toList();
        }
    }

    // SQLite ignores the case of ASCII letters in table names.
    private static String key(String table) {
        return table.toLowerCase(Locale.ROOT);
    }

    private record TableWrites(Database database, String entity, String table) implements Writes {
        @Override
        public Fault insert() {
            return fault("insert", "INSERT INTO");
        }

        @Override
        public Fault update() {
            return fault("update", "UPDATE");
        }

        @Override
        public Fault delete() {
            return fault("delete", "DELETE FROM");
        }

        @Override
        public Fault commit() {
            return fault("commit", StatementInterceptor.COMMIT);
        }

        private Fault fault(String name, String verb) {
            return new Fault() {
                @Override
                public void failWith(SQLException failure) {
                    plan("failWith", false, failure);
                }

                @Override
                public void applyThenFailWith(SQLException failure) {
                    plan("applyThenFailWith", true, failure);
                }

                private void plan(String method, boolean applied, SQLException failure) {
                    database.add(new Planned("on(%s).%s().%s(...)".formatted(entity, name, method), verb, key(table),
                            applied, Objects.requireNonNull(failure, "failure")));
                }
            };
        }
    }

    private record Planned(String description, String verb, String table, boolean applied, SQLException failure) { }

    private static final class Database implements StatementInterceptor {
        private final List<Planned> plans = new ArrayList<>();
        // Tables written by the open transaction of each connection.
        private final Map<Connection, Set<String>> written = new WeakHashMap<>();

        private synchronized void add(Planned planned) {
            plans.add(planned);
        }

        @SuppressWarnings("PMD.UnusedPrivateMethod") // called by StorageFaultPlan#drain
        private synchronized List<String> drain() {
            var unused = plans.stream().map(Planned::description).toList();
            plans.clear();
            return unused;
        }

        @Override
        public <T> T around(Connection connection, String sql, Call<T> call) throws SQLException {
            Planned planned = next(connection, sql);
            if (planned == null) {
                return call.run();
            }
            if (planned.applied) {
                try {
                    call.run();
                } catch (SQLException refusal) {
                    // The caller lost the answer, so it cannot see that the database refused the write.
                    planned.failure.addSuppressed(refusal);
                }
            }
            throw planned.failure;
        }

        private synchronized Planned next(Connection connection, String sql) throws SQLException {
            if (COMMIT.equals(sql) || ROLLBACK.equals(sql)) {
                var tables = written.remove(connection);
                return tables == null ? null : take(sql, tables, false);
            }
            var write = WRITE.matcher(sql);
            if (!write.matches()) {
                return null;
            }
            String table = key(write.group(2));
            boolean transaction = !connection.getAutoCommit();
            if (transaction) {
                written.computeIfAbsent(connection, ignored -> new HashSet<>()).add(table);
            }
            return take(write.group(1), Set.of(table), transaction);
        }

        private Planned take(String verb, Set<String> tables, boolean uncommitted) {
            for (var planned : plans) {
                // A write in an open transaction is not stored yet, so it cannot be "applied".
                if (planned.verb.equals(verb) && tables.contains(planned.table) && !(planned.applied && uncommitted)) {
                    plans.remove(planned);
                    return planned;
                }
            }
            return null;
        }
    }
}
