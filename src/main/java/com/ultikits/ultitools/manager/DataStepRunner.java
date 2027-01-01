package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.EntityJsonReader;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.api.ExternalPluginAdapter;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.logging.Logger;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;
import org.sqlite.jdbc4.JDBC4Connection;

record DataStepRunner(String owner, DataScope scope, List<DataConversion<?, ?>> steps) {
    private static final Logger LOG = Logger.getLogger(DataStepRunner.class.getName());

    static void run(PluginHost host, DataScope scope, DataStore store) {
        Object token = host.ownerToken();
        Object entry = token instanceof ExternalPluginAdapter adapter ? adapter.getJavaPlugin() : token;
        var framework = UltiTools.getInstance();
        var changes = framework == null ? null : framework.getModuleFileTransactions();
        if (token instanceof UltiToolsPlugin && changes != null) {
            changes.requireDataReady(scope.getPluginName());
        }
        var plan = DataStepPlan.read(entry, scope);
        String owner = (token instanceof ExternalPluginAdapter ? "plugin:" : "module:") + scope.getPluginName();
        var runner = new DataStepRunner(owner, scope, plan);
        if (store instanceof MysqlDataStore mysql) {
            var session = new MysqlDataSteps(runner, mysql.getDataSource(scope));
            int completed = session.probe();
            if (completed < plan.size()) {
                runner.requireRestartIfReplacing(host, entry);
                session.apply(completed);
            }
            return;
        }
        runner.runLocal(host, entry, store);
    }

    private void runLocal(PluginHost host, Object entry, DataStore store) {
        int done;
        StoredData data;
        if (store instanceof SQLiteDataStore) {
            done = probe();
            data = new StoredData(scope.getPluginName(), scope.getVersion(), !(host.ownerToken() instanceof ExternalPluginAdapter),
                    SQLiteDataStore.databaseFile(scope).toPath().toAbsolutePath().normalize());
        } else if (store instanceof JsonStore json) {
            data = json.dataForSteps(scope, false);
            done = probeJson(json, data.path());
        } else {
            if (!steps.isEmpty()) {
                throw new IllegalStateException("Unsupported store for data steps for " + host.name());
            }
            return;
        }
        if (done < steps.size()) {
            requireRestartIfReplacing(host, entry);
            var framework = UltiTools.getInstance();
            var changes = framework.getModuleFileTransactions();
            var binding = host.ownerToken() instanceof UltiToolsPlugin module && changes != null
                    ? changes.dataStepBinding(module) : null;
            var backup = framework.getDataSnapshots().beforeSteps(data, steps.stream().map(s -> s.id).toList(),
                    done, binding != null);
            if (binding != null) {
                binding.accept(backup.directory().getFileName().toString().substring("saved-".length()));
            }
            apply(store, done, data.path());
            if (binding == null) {
                backup.finish();
            }
        }
    }

    private void requireRestartIfReplacing(PluginHost host, Object entry) {
        if (entry instanceof UltiToolsPlugin module && replacing(host, module)) {
            throw new IllegalStateException("Restart to apply pending data steps for " + owner);
        }
    }

    private int probeJson(JsonStore store, Path root) {
        Path history = root.resolve(StepRecord.TABLE);
        try {
            store.dataForSteps(scope, true);
            if (!Files.exists(history) && !Files.notExists(history)) {
                throw new IOException("Cannot inspect " + history);
            }
        } catch (IOException | com.ultikits.ultitools.exceptions.DataAccessException e) {
            if (!steps.isEmpty() || Files.exists(history)) {
                throw new IllegalStateException("Cannot read data steps for " + owner, e);
            }
            LOG.warning("Could not check for data step history for " + owner + ": " + e.getMessage());
            return 0;
        }
        if (Files.notExists(history) && store.usedFiles().stream().noneMatch(data -> root.equals(data.path()))) {
            return 0;
        }
        return jsonPrefix(records(store));
    }

    private int jsonPrefix(DataOperator<StepRecord> records) {
        readable(records);
        var rows = records.getAll().stream().sorted(Comparator.comparingInt(StepRecord::ordinal)).toList();
        for (int i = 0; i < rows.size(); i++) {
            rows.get(i).check(this, i + 1);
        }
        return rows.size();
    }

    private static void readable(DataOperator<?> table) {
        var ids = table.unreadableIds();
        if (!ids.isEmpty()) {
            throw new IllegalStateException("Found unreadable JSON rows " + ids);
        }
    }

    private static boolean replacing(PluginHost host, UltiToolsPlugin module) {
        String main = ModuleRegistration.registrationMainClass(module);
        return host.manager().getPluginList().stream().anyMatch(old -> old.getPluginName().equalsIgnoreCase(host.name())
                || main.equals(ModuleRegistration.registrationMainClass(old)));
    }

    int probe() {
        var file = SQLiteDataStore.databaseFile(scope).toPath();
        if (Files.notExists(file)) {
            return 0;
        }
        boolean found = false;
        try (var db = open(file.toRealPath())) {
            found = exists(db, StepRecord.TABLE);
            return found ? prefix(db) : 0;
        } catch (IOException | SQLException error) {
            if (found || !steps.isEmpty()) {
                throw new IllegalStateException("Cannot read data steps for " + owner, error);
            }
            LOG.warning("Could not check for data step history for " + owner + ": " + error.getMessage());
            return 0;
        }
    }

    private Connection open(Path file) throws SQLException {
        var config = new SQLiteConfig();
        config.resetOpenMode(SQLiteOpenMode.CREATE);
        // Recovery of a hot rollback journal needs a writer. Never create a missing database.
        boolean journal = !Files.notExists(file.resolveSibling(file.getFileName() + "-journal"));
        if (!journal || steps.isEmpty()) {
            config.setReadOnly(true);
        }
        // Read-only WAL connections can create sidecars. Immutable mode would miss an existing WAL.
        boolean clean = !journal && Files.notExists(file.resolveSibling(file.getFileName() + "-wal"));
        String url = file.toUri().toASCIIString() + (clean ? "?immutable=1" : "");
        return new JDBC4Connection("jdbc:sqlite:" + url, url, config.toProperties());
    }

    private static boolean exists(Connection db, String table) throws SQLException {
        try (var query = db.prepareStatement("SELECT type FROM sqlite_schema WHERE name = ? COLLATE NOCASE")) {
            query.setString(1, table);
            try (var row = query.executeQuery()) {
                if (!row.next()) {
                    return false;
                }
                if (!"table".equals(row.getString(1))) {
                    throw new IllegalStateException("Expected a table at " + table);
                }
                return true;
            }
        }
    }

    // SQLite has one database per host. A different owner here indicates a mismatched file.
    private int prefix(Connection db) throws SQLException {
        return prefix(db, false);
    }

    int prefix(Connection db, boolean shared) throws SQLException {
        String filter = shared ? " WHERE CAST(owner AS BINARY) = CAST(? AS BINARY) OR id LIKE ?" : "";
        try (var query = db.prepareStatement("SELECT id,format,owner,ordinal_no,step_id,table_name FROM "
                + StepRecord.TABLE + filter + " ORDER BY ordinal_no")) {
            if (shared) {
                query.setString(1, owner);
                query.setString(2, StepRecord.key(owner, 1).substring(0, 65) + "%");
            }
            return readPrefix(query);
        }
    }

    private int readPrefix(java.sql.PreparedStatement query) throws SQLException {
        int index = 0;
        try (var rows = query.executeQuery()) {
            while (rows.next()) {
                int position = index + 1;
                if (index >= steps.size() || !steps.get(index).matches(rows.getString(5), rows.getString(6))
                        || !"1".equals(rows.getString(2)) || !owner.equals(rows.getString(3))
                        || !Integer.toString(position).equals(rows.getString(4))
                        || !StepRecord.key(owner, position).equals(rows.getString(1))) {
                    throw new IllegalStateException("Unknown or invalid data step " + rows.getString(5)
                            + " at " + position + " for " + owner + ". Restore matching code and data.");
                }
                index++;
            }
        }
        return index;
    }

    private DataOperator<StepRecord> records(DataStore store) {
        var internal = new DataScope(scope.getPluginName(), scope.getDataFolder(), Set.of(StepRecord.class),
                null, scope.getVersion());
        return store.getOperator(internal, StepRecord.class);
    }

    private void apply(DataStore store, int done, Path root) {
        var records = records(store);
        for (int index = done; index < steps.size(); index++) {
            int position = index + 1;
            var step = steps.get(index);
            // Within one start the same class wrote and reads these fields. They can be absent if every row was skipped.
            boolean known = steps.subList(done, index).stream().anyMatch(earlier -> earlier.to == step.from);
            try {
                var counts = records.writeTransaction(() -> store instanceof SQLiteDataStore sqlite
                        ? commit(sqlite, records, step, position)
                        : commitJson(store, records, step, position, root.resolve(step.table), known));
                LOG.info(owner + " completed data step " + step.id + " " + counts);
            } catch (Exception error) {
                throw new IllegalStateException(owner + " stopped at step " + position + " (" + step.id
                        + "). Fix the cause and restart or restore matching code and data. " + error.getMessage(), error);
            }
        }
    }

    private <O extends BaseDataEntity<String>, N extends BaseDataEntity<String>> DataConversion.Counts commitJson(
            DataStore store, DataOperator<StepRecord> records, DataConversion<O, N> step, int position, Path path, boolean known) {
        if (jsonPrefix(records) != position - 1) {
            throw new IllegalStateException("Data step history changed");
        }
        var counts = new DataConversion.Counts(0, 0);
        if (!Files.notExists(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                throw new IllegalStateException("Expected a JSON table at " + path);
            }
            var from = store.getOperator(scope, step.from);
            var to = store.getOperator(scope, step.to);
            readable(from);
            readable(to);
            var rows = from.getAll();
            if (!known) {
                checkSource((SimpleJsonDataOperator<O>) from, step, rows);
            }
            counts = step.apply(from, to, rows.size(), null);
        }
        records.insert(new StepRecord(owner, position, step));
        if (jsonPrefix(records) != position) {
            throw new IllegalStateException("Missing completion record");
        }
        return counts;
    }

    private <O extends BaseDataEntity<String>, N extends BaseDataEntity<String>> DataConversion.Counts commit(
            SQLiteDataStore store, DataOperator<StepRecord> records,
            DataConversion<O, N> step, int position) throws SQLException {
        Connection db = store.transactionManagerFor(scope).getConnection();
        int completed = prefix(db);
        if (completed >= position) {
            return new DataConversion.Counts(0, 0);
        }
        if (completed != position - 1) {
            throw new IllegalStateException("Data step history changed");
        }
        var counts = new DataConversion.Counts(0, 0);
        if (exists(db, step.table)) {
            long expected = checkSource(db, step);
            counts = step.apply(view(store, step.from), view(store, step.to), expected, db);
        }
        records.insert(new StepRecord(owner, position, step));
        if (prefix(db) != position) {
            throw new IllegalStateException("Missing completion record");
        }
        return counts;
    }

    private <T extends BaseDataEntity<String>> DataOperator<T> view(SQLiteDataStore store, Class<T> type) {
        return ScopedValue.where(DataScope.STEP_VIEW, type).call(() -> store.getOperator(scope, type));
    }

    private static List<Field> requiredFields(DataConversion<?, ?> step) {
        return Arrays.stream(ReflectionUtil.getFields(step.from)).filter(field -> field.isAnnotationPresent(Column.class)
                && !field.isAnnotationPresent(DataSteps.OptionalColumn.class)).toList();
    }

    private static IllegalStateException missing(DataConversion<?, ?> step, String column, String detail) {
        return new IllegalStateException("Missing historical column " + step.table + "." + column + detail
                + ". Authors: mark a later addition with @DataSteps.OptionalColumn."
                + " Server owners: install the intermediate version first.");
    }

    /** Without this, a source class that only matches the SQL columns reads 0 or null from every row. */
    private static <O extends BaseDataEntity<String>> void checkSource(SimpleJsonDataOperator<O> from,
            DataConversion<O, ?> step, List<O> rows) {
        var ids = rows.stream().map(BaseDataEntity::getId).filter(Objects::nonNull).toList();
        for (var field : requiredFields(step)) {
            String column = field.getAnnotation(Column.class).value();
            if (!ids.isEmpty() && !"id".equalsIgnoreCase(column)
                    && ids.stream().allMatch(id -> from.absentForStep(id, field))) {
                throw missing(step, column, ": no JSON row has '" + EntityJsonReader.jsonName(field)
                        + "'. JSON uses the Java field name or @SerializedName, not @Column");
            }
        }
    }

    static long checkSource(Connection db, DataConversion<?, ?> step) throws SQLException {
        var columns = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try (var query = db.createStatement();
             var rows = query.executeQuery("SELECT * FROM `" + step.table + "` WHERE 1 = 0")) {
            var metadata = rows.getMetaData();
            for (int column = 1; column <= metadata.getColumnCount(); column++) {
                columns.add(metadata.getColumnName(column));
            }
        }
        for (var field : requiredFields(step)) {
            String column = field.getAnnotation(Column.class).value();
            if (!columns.contains(column)) {
                throw missing(step, column, "");
            }
        }
        // Table names are restricted to ASCII identifiers at declaration.
        try (var query = db.createStatement();
             var rows = query.executeQuery("SELECT count(*), count(DISTINCT id) FROM `" + step.table + "`")) {
            long total = rows.next() ? rows.getLong(1) : -1;
            if (total < 0 || total != rows.getLong(2)) {
                throw new IllegalStateException("Missing or duplicate id in " + step.table);
            }
            return total;
        }
    }
}
