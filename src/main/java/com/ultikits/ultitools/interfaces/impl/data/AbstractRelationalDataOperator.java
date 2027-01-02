package com.ultikits.ultitools.interfaces.impl.data;

import java.io.IOException;
import java.io.StringReader;
import java.lang.reflect.Field;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import javax.sql.DataSource;

import org.apache.commons.dbutils.DbUtils;
import org.apache.commons.dbutils.QueryRunner;
import org.apache.commons.dbutils.ResultSetHandler;
import org.apache.commons.dbutils.handlers.ColumnListHandler;
import org.apache.commons.dbutils.handlers.ScalarHandler;
import org.jetbrains.annotations.ApiStatus;

import com.google.common.collect.MapMaker;
import com.google.common.primitives.Primitives;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSyntaxException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Index;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.compat.ScopedValue;
import com.ultikits.ultitools.entities.Comparison;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.TransactionManager;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataSourceTransactionManager;
import com.ultikits.ultitools.utils.BasicTypeUtil;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Abstract base class for relational database data operators.
 * <p>
 * This class extracts common logic from MySQL and SQLite implementations,
 * providing a unified implementation for CRUD operations. Only the
 * database-specific SQL dialect differences need to be overridden.
 *
 * @param <T> the entity type
 * @author wisdomme
 * @since 6.2.0
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // ORM maps private @Column fields to SQL
public abstract class AbstractRelationalDataOperator<T extends BaseDataEntity<String>>
        implements DataOperator<T>, RowCountingDelete {

    private static final Logger LOGGER = Logger.getLogger(AbstractRelationalDataOperator.class.getName());
    // A retained SQLite operator opens a temporary operator on each new transaction.
    // Keep its warnings across those rechecks only, never across independent opens.
    private static final ScopedValue<Set<String>> RECHECK_WARNINGS = ScopedValue.newInstance();

    private record RowKey(String id, boolean loaded, Map<String, Object> names) {}
    private record TableState(Map<BaseDataEntity<?>, RowKey> storedIds, Set<String> reportedNames) {}

    // Operators wrap the same pool separately. Share keys only within that pool and table.
    // Weak identity keys keep neither the original pool nor mutable entities alive.
    private static final Map<DataSource, Map<String, TableState>> KEYS_BY_SOURCE =
            new MapMaker().weakKeys().makeMap();
    private final Map<BaseDataEntity<?>, RowKey> storedIds;
    private final Set<String> reportedNames;
    private final Set<String> textColumns;
    private static final Pattern UNTRIMMED_TEXT = Pattern.compile(
            "(?i)^\\s*(?:VARCHAR|CHARACTER VARYING|(?:TINY|MEDIUM|LONG)?TEXT|JSON)");
    private static final String ID_COLUMN = "id";
    private static final int INSERT_IF_ABSENT_ATTEMPTS = 3;
    private static final Pattern TEXT_TYPE = Pattern.compile("(?i)^\\s*(?:VARCHAR|CHAR|TEXT)");
    /** An object or a list with, possibly, a number too large for a double: 200 digits or an exponent of three. */
    private static final Pattern LARGE_NUMBER = Pattern.compile("(?s)[\\[{].*(?:[eE]\\+?\\d{3}|\\d{200})");
    private static final Pattern REFUSED_COLUMN =
            Pattern.compile("(?:Data too long|Out of range value) for column '[^']*'");
    /** Alias of the row-identifier column {@link #backfillNullIds} selects next to the entity's own. */
    private static final String BACKFILL_ROWID = "ultitools_backfill_rowid";
    /**
     * The escape character of the {@code LIKE} that INCLUDE, STARTSWITH and ENDSWITH render; see
     * {@link #sqlOperatorFor} for why it is not a backslash.
     */
    private static final char LIKE_ESCAPE = '!';
    /**
     * Default Gson has no bundled adapter for {@code java.time.LocalDateTime}: its reflective
     * fallback tries to reach {@code LocalDateTime}'s private fields, which JDK 9+'s module
     * system refuses without {@code --add-opens java.base/java.time}, throwing
     * {@code JsonIOException} at the first non-null {@code @Column}-mapped {@code LocalDateTime}
     * value (02-08 -- {@code AuditableDataEntity#createdAt}/{@code updatedAt} were always
     * {@code null} before this plan, so the per-field {@link #insert} / {@link #update} JSON
     * fallback below never reached this type until the lifecycle hooks started populating it).
     * Serializes to/from {@link LocalDateTime#toString()}'s ISO-8601 form, which
     * {@link LocalDateTime#parse(CharSequence)} reads back exactly.
     */
    private static final Gson GSON = new GsonBuilder()
            .serializeNulls()
            .registerTypeAdapter(LocalDateTime.class, (JsonSerializer<LocalDateTime>) (src, type, context) ->
                    src == null ? JsonNull.INSTANCE : new JsonPrimitive(src.toString()))
            .registerTypeAdapter(LocalDateTime.class, (JsonDeserializer<LocalDateTime>) (json, type, context) ->
                    json.isJsonNull() ? null : LocalDateTime.parse(json.getAsString()))
            .create();
    /** Keeps a non-finite number in the tree, so that it can be found. */
    private static final Gson TREES = GSON.newBuilder().serializeSpecialFloatingPointValues().create();

    private final EntityJsonReader<T> entityReader;
    protected final Class<T> type;
    protected final DataSource dataSource;
    protected final String tableName;
    protected final QueryRunner queryRunner;
    protected TransactionManager transactionManager;
    // A directly constructed operator has no store manager. Its automatic delete batches
    // still need a connection bound to the calling thread, including inside callbacks.
    private final DataSourceTransactionManager standaloneDeletes;
    /**
     * The entity's own {@code @Column} names, reflected once at construction. The allow-list
     * {@link #validateColumn(String)} checks every WHERE-clause column identifier against
     * before it is concatenated into SQL text (T-02-SQLI-1).
     */
    private final Set<String> knownColumns;
    /**
     * The Java type of the field behind each {@code @Column} name, reflected once at construction in
     * the same pass as {@link #knownColumns} (which is its key set). {@link #appendConditions} passes
     * it to {@link #orderedComparisonOperand(String, Class)} for {@code GREATER} and {@code LESS}.
     */
    private final Map<String, Class<?>> columnTypes;
    // Owned by this operator only. Replacing the operator also replaces its fields, adapters and SQL.
    private final List<ColumnMapping> columns;
    private final Map<String, ReadColumn> readColumns;
    private final String readWriteTable;
    private final String selectSql;
    private final String selectByIdSql;
    private final int idIndex;
    private final String insertSql;
    private final String insertTuple;
    private final String updateSetSql;
    private final String updateSql;
    private final Function<JsonObject, T> rowReader;
    private final String enumBinaryType;
    private final UniqueIndexes uniqueIndexes;
    private final Map<String, Map<String, Object>> enumAliases = new HashMap<>();

    /**
     * Keep DDL and transactional operators on the session owning a MySQL advisory lock.
     * The caller releases the lock and closes or evicts the underlying session.
     * @since 7.17.0
     */
    @ApiStatus.Internal
    @ApiStatus.Experimental
    public static DataSource pinnedSession(DataSource pool, Connection session) {
        return new TransactionAwareDataSource(pool, () -> null) {
            @Override
            public Connection getConnection() {
                return new NonClosingConnectionProxy(session);
            }

            @Override
            public Connection getConnection(String username, String password) {
                return getConnection();
            }
        };
    }

    /**
     * Creates a new data operator.
     *
     * @param dataSource the data source to use
     * @param type the entity class
     */
    protected AbstractRelationalDataOperator(DataSource dataSource, Class<T> type) {
        this(dataSource, type, null, null);
    }

    /** Allows SQLite schema initialization to join the store's current transaction. */
    @ApiStatus.Internal
    protected AbstractRelationalDataOperator(DataSource dataSource, Class<T> type, TransactionManager manager,
                                             Runnable ensureSchema) {
        this.transactionManager = manager;
        this.standaloneDeletes = new DataSourceTransactionManager(dataSource);
        this.type = type;
        this.entityReader = new EntityJsonReader<>(type);
        Index[] indexes = type.getDeclaredAnnotationsByType(Index.class);
        Set<String> warnings = RECHECK_WARNINGS.orElse(indexes.length == 0 ? Set.of() : ConcurrentHashMap.newKeySet());
        Runnable recheck = ensureSchema == null || indexes.length == 0 ? ensureSchema
                : () -> ScopedValue.where(RECHECK_WARNINGS, warnings).run(ensureSchema);
        // Wrap for transaction awareness — when TransactionManager has an active
        // transaction, getConnection() returns the transaction's connection instead
        // of a fresh auto-commit one.
        this.dataSource = new TransactionAwareDataSource(dataSource, () -> {
            if (recheck != null) {
                recheck.run();
            }
            return queryManager();
        });
        // D-10: TimeoutAwareQueryRunner reads the active transaction's remaining-time budget
        // fresh on every statement via currentTimeoutDeadlineNanos() -- this operator outlives
        // any single transaction, and transactionManager itself can be swapped out.
        var runner = new TimeoutAwareQueryRunner(this.dataSource, this::currentTimeoutDeadlineNanos);
        this.queryRunner = runner;
        Table tableAnnotation = ReflectionUtil.getAnnotation(type, Table.class);
        if (tableAnnotation == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Entity class " + type.getName() + " must have @Table annotation");
        }
        this.tableName = tableAnnotation.value();
        TableState state = KEYS_BY_SOURCE.computeIfAbsent(dataSource, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(tableName, ignored -> new TableState(new MapMaker().weakKeys().makeMap(), new HashSet<>()));
        this.storedIds = state.storedIds;
        this.reportedNames = state.reportedNames;
        this.columns = List.copyOf(getColumnMappings());
        this.readWriteTable = DataScope.isStepView(type) ? "`" + tableName + "`" : tableName;
        this.selectSql = "SELECT * FROM " + readWriteTable;
        this.selectByIdSql = selectSql + " WHERE id = ?";
        String names = columns.stream().map(c -> "`" + c.columnName + "`").collect(Collectors.joining(", "));
        this.insertTuple = "(" + String.join(", ", Collections.nCopies(columns.size(), "?")) + ")";
        this.insertSql = "INSERT INTO " + tableName + " (" + names + ") VALUES " + insertTuple;
        this.updateSetSql = "UPDATE " + tableName + " SET " + columns.stream()
                .map(c -> "`" + c.columnName + "` = ?").collect(Collectors.joining(", "));
        this.updateSql = updateSetSql + " WHERE id = ?";
        this.columnTypes = buildColumnTypes();
        this.knownColumns = columnTypes.keySet();
        this.idIndex = columns.stream().map(ColumnMapping::columnName).toList().indexOf(ID_COLUMN);
        GsonBuilder reader = GSON.newBuilder();
        columnTypes.forEach((column, fieldType) -> {
            if (fieldType.isEnum()) {
                Map<String, Object> aliases = EnumAliases.spellings(fieldType, GSON, reader);
                if (!aliases.isEmpty()) {
                    enumAliases.put(column, aliases);
                }
            }
        });
        this.readColumns = buildReadColumns();
        this.rowReader = buildRowReader(reader);
        this.enumBinaryType = initializeTable();
        List<String> required = new ArrayList<>();
        var definitions = reconcileColumns(required);
        if (this instanceof SQLiteDataOperator<?> && definitions.size() > readColumns.size()) {
            required = requiredInSqlite();
        }
        EntityWarnings.requiredColumns(type, state, tableName, required, this instanceof MysqlDataOperator<?>);
        this.textColumns = definitions.entrySet().stream().filter(e -> UNTRIMMED_TEXT.matcher(e.getValue()).find())
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        warnNarrowColumns(definitions);
        boolean checkTypes = indexes.length > 0 && this instanceof MysqlDataOperator<?>;
        Set<String> numericText = checkTypes ? numericTextColumns(definitions) : Set.of();
        new DeclaredIndexes(runner, tableName, knownColumns, this::columnKey, warnings, numericText).reconcile(indexes);
        this.uniqueIndexes = new UniqueIndexes(runner, tableName, this::columnKey, this instanceof MysqlDataOperator<?>);
        uniqueIndexes.ensure(UniqueKey.declaredOn(type, tableName));
    }

    private Function<JsonObject, T> buildRowReader(GsonBuilder reader) {
        // A nested or custom adapter can call nextInt/nextLong anywhere in a row. Preserve
        // both the original token stream and its unmodified numeric adapters in that case.
        if (type.isAnnotationPresent(JsonAdapter.class) || !readColumns.values().stream().allMatch(ReadColumn::treeSafe)) {
            Gson legacy = enumAliases.isEmpty() ? GSON : reader.create();
            return row -> legacy.fromJson(GSON.toJson(row), type);
        }
        for (Class<?> integer : List.of(int.class, Integer.class, long.class, Long.class)) {
            reader.registerTypeAdapter(integer, (JsonDeserializer<Number>)
                    (json, target, context) -> readInteger(json, integer));
        }
        Gson direct = reader.create();
        return row -> direct.fromJson(row, type);
    }

    private Map<String, Class<?>> buildColumnTypes() {
        Map<String, Class<?>> types = new LinkedHashMap<>();
        for (ColumnMapping column : columns) {
            types.put(column.columnName, column.field.getType());
        }
        return Collections.unmodifiableMap(types);
    }

    /**
     * Refuses a column identifier that is not among the entity's own reflected {@code @Column}
     * mappings, before it can be concatenated into SQL text (T-02-SQLI-1). Called from
     * {@link #appendConditions} on behalf of all four relational WHERE builders.
     *
     * @param column the column name from a caller-supplied {@link WhereCondition}
     * @throws DataAccessException if {@code column} is not a known column of {@link #type}
     */
    private void validateColumn(String column) {
        if (!knownColumns.contains(column)) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Unknown column '" + column + "' for entity " + type.getName()
                            + " -- it is not among the entity's @Column mappings.");
        }
    }

    /**
     * Sets the transaction manager for transaction-aware operations.
     *
     * @param transactionManager the transaction manager
     */
    public void setTransactionManager(TransactionManager transactionManager) {
        this.transactionManager = transactionManager;
    }

    /**
     * Supplies {@link #queryRunner}'s per-statement query timeout deadline (D-10): the active
     * transaction's remaining-time budget, or {@code null} when none is configured (no active
     * transaction, or {@code @Transactional(timeout=0)}, the default). Also used directly by
     * {@link #applyStatementTimeout} for the two {@code PreparedStatement} call sites that
     * bypass {@link #queryRunner} entirely. A method reference rather than a field capture, so
     * every call reads {@link #transactionManager}'s *current* value -- this operator outlives
     * any single transaction, and {@link #setTransactionManager} can swap the manager out.
     *
     * @return the active transaction's timeout deadline, or {@code null} if none is configured
     */
    private Long currentTimeoutDeadlineNanos() {
        return transactionManager != null ? transactionManager.getTimeoutDeadlineNanos() : null;
    }

    /**
     * Applies the same per-statement query timeout {@link #queryRunner} (a {@link
     * TimeoutAwareQueryRunner}) would, to a {@link PreparedStatement} built directly against
     * {@link #dataSource} -- the two call sites in {@link #insertAll} and {@link #updateAll}
     * that bypass {@code QueryRunner} entirely. A timeout wired only into {@link #queryRunner}'s
     * path would leave these two batch operations silently ignoring
     * {@code @Transactional(timeout=)}.
     *
     * @param statement the statement to apply the timeout to, already prepared
     * @throws SQLException if the driver rejects the timeout value
     */
    private void applyStatementTimeout(PreparedStatement statement) throws SQLException {
        Long deadlineNanos = currentTimeoutDeadlineNanos();
        if (deadlineNanos != null) {
            statement.setQueryTimeout(TimeoutAwareQueryRunner.remainingSecondsFloored(deadlineNanos));
        }
    }

    /**
     * Initializes the table and selects the binary comparison type for enum aliases.
     */
    private String initializeTable() {
        try (Connection connection = dataSource.getConnection()) {
            String createTableSql = createTableSqlFromClazz(type);
            queryRunner.update(connection, createTableSql);
            return enumAliases.isEmpty() ? null : switch (connection.getMetaData().getDatabaseProductName()) {
                case "SQLite" -> "BLOB";
                case "H2" -> "VARBINARY";
                default -> "BINARY";
            };
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to create table: " + tableName, e);
        }
    }

    /** Use the same identifier rules for schema inspection and mapping result columns. */
    private String columnKey(String name) {
        if (!(this instanceof SQLiteDataOperator<?>)) {
            return name.toLowerCase(Locale.ROOT);
        }
        // SQLite folds only ASCII letters, even in UTF-8 identifiers.
        char[] key = name.toCharArray();
        for (int i = 0; i < key.length; i++) {
            if (key[i] >= 'A' && key[i] <= 'Z') {
                key[i] += 'a' - 'A';
            }
        }
        return new String(key);
    }

    // table_info omits generated columns. A rowid alias is the only primary key with no index.
    private List<String> requiredInSqlite() {
        try {
            return queryRunner.query("SELECT name FROM pragma_table_info(?) WHERE \"notnull\" = 1 "
                    + "AND (dflt_value IS NULL OR upper(dflt_value) = 'NULL') "
                    + "AND (pk = 0 OR EXISTS (SELECT 1 FROM pragma_index_list(?) WHERE origin = 'pk'))",
                    new ColumnListHandler<String>(), tableName, tableName).stream()
                    .filter(name -> !readColumns.containsKey(columnKey(name))).toList();
        } catch (SQLException | UnsupportedOperationException unavailable) {
            return List.of();
        }
    }

    /** Maps each column key to its SQL type, or an empty string on SQLite or when the driver omits the type. */
    private Map<String, String> readTableColumns(List<String> required) throws SQLException {
        // MySQL omits invisible columns from SELECT *, but still rejects adding them twice.
        boolean mysql = this instanceof MysqlDataOperator<?>;
        String sql = mysql ? "SHOW COLUMNS FROM `" + tableName + "`"
                : "SELECT * FROM `" + tableName + "` WHERE 1 = 0";
        return queryRunner.query(sql, rs -> {
            Map<String, String> definitions = new HashMap<>();
            if (mysql) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    String key = columnKey(name);
                    definitions.put(key, Objects.requireNonNullElse(rs.getString(2), ""));
                    if (!readColumns.containsKey(key) && EntityWarnings.requiredInMysql(rs)) {
                        required.add(name);
                    }
                }
            } else {
                ResultSetMetaData metadata = rs.getMetaData();
                for (int i = 1; i <= metadata.getColumnCount(); i++) {
                    definitions.put(columnKey(metadata.getColumnName(i)), "");
                }
            }
            return definitions;
        });
    }

    private Map<String, String> reconcileColumns(List<String> required) {
        Map<String, String> existing;
        try {
            existing = readTableColumns(required);
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to inspect table " + tableName + " for columns " + knownColumns, e);
        }

        List<String> added = new ArrayList<>();
        for (ColumnMapping mapping : columns) {
            String name = mapping.columnName;
            if (existing.containsKey(columnKey(name))) {
                continue;
            }
            String definition = mapping.field.getAnnotation(Column.class).type();
            if (DataScope.isStepView(type) && mapping.field.isAnnotationPresent(DataSteps.OptionalColumn.class)) {
                // A default on a skipped version must not invent historical values.
                definition = withoutKeys(definition, true);
            }
            String target = tableName + "." + name;
            // MySQL can silently fill required columns with implicit values on populated tables.
            if (ID_COLUMN.equalsIgnoreCase(name) || !canAddColumn(definition)) {
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Cannot add " + target + " automatically: expected a nullable non-key column or a DEFAULT");
            }
            try {
                queryRunner.update("ALTER TABLE `" + tableName + "` ADD COLUMN `" + name + "` " + definition);
                existing.put(columnKey(name), definition);
                added.add(name);
            } catch (SQLException e) {
                existing = columnsAfterFailedAddition(name, target, e, required);
            }
        }
        if (!added.isEmpty() && !DataScope.isStepView(type)) {
            warnUnmappedColumns(existing, added);
        }
        return existing;
    }

    private void warnUnmappedColumns(Map<String, String> existing, List<String> added) {
        var extra = existing.keySet().stream().filter(key -> !readColumns.containsKey(key)).sorted().toList();
        try {
            if (!extra.isEmpty() && queryRunner.query("SELECT 1 FROM `" + tableName + "` LIMIT 1", ResultSet::next)) {
                LOGGER.warning("Added columns " + added + " to populated table " + tableName
                        + ". Unmapped columns " + extra + " were retained. Check whether old values need conversion.");
            }
        } catch (SQLException unavailable) {
            LOGGER.log(Level.FINE, "Could not check for existing rows in " + tableName, unavailable);
        }
    }

    /**
     * Another server sharing the table can add the column between the inspection and the ALTER.
     * Decide from the table itself, and return its real definitions instead of the declared ones.
     */
    private Map<String, String> columnsAfterFailedAddition(String name, String target, SQLException failure,
                                                           List<String> required) {
        try {
            required.clear();
            Map<String, String> current = readTableColumns(required);
            if (current.containsKey(columnKey(name))) {
                return current;
            }
        } catch (SQLException e) {
            failure.addSuppressed(e);
        }
        throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "Failed to add column " + target, failure);
    }

    /**
     * Changing a column can lock a large table for a long time and cannot be undone, so only name
     * the statement. SQLite does not enforce declared lengths and always has empty definitions here.
     */
    private void warnNarrowColumns(Map<String, String> definitions) {
        for (ColumnMapping mapping : columns) {
            String stored = Objects.requireNonNullElse(definitions.get(columnKey(mapping.columnName)), "");
            String declared = mapping.field.getAnnotation(Column.class).type();
            if (ColumnWidth.isNarrower(stored, declared)) {
                LOGGER.warning("MySQL column " + tableName + "." + mapping.columnName + " is " + stored + ", but "
                        + type.getName() + " declares " + declared + ". The column cannot hold every value the entity allows. "
                        + "UltiTools does not change it. Stop the server, back up the table and check SHOW CREATE TABLE "
                        + "for column settings to keep, then run: ALTER TABLE `" + tableName + "` MODIFY COLUMN `"
                        + mapping.columnName + "` " + withoutKeys(declared) + ";");
            }
        }
    }

    /** MODIFY COLUMN keeps the indexes of a column, so repeating UNIQUE would build a second one. */
    static String withoutKeys(String definition) {
        return withoutKeys(definition, false);
    }

    private static String withoutKeys(String definition, boolean nullableHistory) {
        StringBuilder kept = new StringBuilder();
        int depth = 0;
        for (int i = 0; i < definition.length();) {
            int start = i;
            char ch = definition.charAt(i++);
            int next = skipCommentOrLiteral(definition, ch, i);
            if (next < 0) {
                return definition;
            }
            if (next != i) {
                i = next;
            } else if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                depth--;
            } else if (Character.isJavaIdentifierPart(ch)) {
                while (i < definition.length() && Character.isJavaIdentifierPart(definition.charAt(i))) {
                    i++;
                }
                String word = definition.substring(start, i).toUpperCase(Locale.ROOT);
                if (nullableHistory && depth == 0 && ("NOT".equals(word) || "DEFAULT".equals(word))) {
                    return kept.toString().strip();
                }
                if (depth == 0 && Set.of("UNIQUE", "PRIMARY", "KEY").contains(word)) {
                    while (i < definition.length() && Character.isWhitespace(definition.charAt(i))) {
                        i++;
                    }
                    continue;
                }
            }
            kept.append(definition, start, i);
        }
        return kept.toString().strip();
    }

    private Set<String> numericTextColumns(Map<String, String> definitions) {
        return knownColumns.stream().filter(name -> Number.class.isAssignableFrom(Primitives.wrap(columnTypes.get(name))))
                .filter(name -> TEXT_TYPE.matcher(definitions.getOrDefault(columnKey(name), "")).find())
                .collect(Collectors.toSet());
    }

    /** Only top-level keywords describe the new column's nullability and default. */
    private static boolean canAddColumn(String definition) {
        int depth = 0;
        boolean afterNot = false;
        boolean required = false;
        boolean hasDefault = false;
        for (int i = 0; i < definition.length();) {
            char ch = definition.charAt(i++);
            int next = skipCommentOrLiteral(definition, ch, i);
            if (next < 0) {
                return false;
            }
            if (next != i) {
                i = next;
                continue;
            }
            if (ch == '(') {
                depth++;
            } else if (ch == ')') {
                if (--depth < 0) {
                    return false;
                }
            } else if (depth == 0 && Character.isJavaIdentifierPart(ch)) {
                int start = i - 1;
                while (i < definition.length() && Character.isJavaIdentifierPart(definition.charAt(i))) {
                    i++;
                }
                String word = definition.substring(start, i);
                required |= afterNot && word.equalsIgnoreCase("NULL");
                hasDefault |= word.equalsIgnoreCase("DEFAULT");
                afterNot = word.equalsIgnoreCase("NOT");
            } else if (depth == 0 && (ch == ',' || ch == ';')) {
                return false;
            }
        }
        return depth == 0 && (!required || hasDefault);
    }

    /** Return the next position, leaving it unchanged for ordinary tokens. Reject unsafe input with -1. */
    private static int skipCommentOrLiteral(String definition, char ch, int start) {
        if (ch == '/' && definition.startsWith("*", start)) {
            int end = definition.indexOf("*/", start + 1);
            if (end < 0 || definition.startsWith("*!", start)) {
                return -1;
            }
            return end + 2;
        }
        if (ch == '#' || (ch == '-' && definition.startsWith("-", start))) {
            int end = start;
            while (end < definition.length() && "\r\n".indexOf(definition.charAt(end)) < 0) {
                end++;
            }
            return end;
        }
        return switch (ch) {
            case '\'', '"', '`' -> skipQuotedText(definition, start, ch);
            case '[' -> skipQuotedText(definition, start, ']');
            default -> start;
        };
    }

    private static int skipQuotedText(String definition, int start, char quote) {
        int end = start;
        while (end < definition.length() && definition.charAt(end) != quote) {
            if (definition.charAt(end++) == '\\') {
                end++;
            }
        }
        return end < definition.length() ? end + 1 : -1;
    }

    private static Map<String, Integer> countCandidateIds(List<String> candidates) {
        Map<String, Integer> occurrences = new HashMap<>();
        for (String id : candidates) {
            if (id != null) {
                occurrences.merge(id, 1, Integer::sum);
            }
        }
        return occurrences;
    }

    /**
     * Gives every row of this operator's table whose {@code id} is {@code NULL} an id that makes it
     * addressable, and logs one line naming the table and the count when there were any (#546,
     * maintainer decision of 2026-09-27).
     * <p>
     * UltiTools-API 6.2.0 did not assign an id in {@link #insert}, and SQLite's generated DDL
     * ({@code PRIMARY KEY (`id`)} with no {@code NOT NULL}) accepted the {@code NULL}, so every row
     * a module inserted without an id on that release was stored with none. Such a row can be read
     * by any other column, but {@code WHERE id = ?} bound to {@code null} matches nothing, so every
     * update or delete of it silently did nothing.
     * <p>
     * Each row gets the id its entity reports through {@code getId()} (an entity may derive it from
     * another column), or a new UUID when it reports none -- but only if an entity read back with
     * that id in the {@code id} column reports it, so callers can still look it up by {@code getId()}. A row
     * no written id would make addressable is left as it is, and one WARNING per table counts them
     * by reason: a derived id that more than one row without an id reports (none of them is
     * written), a derived id another row already holds, and a derived id that is {@code null} or a row that
     * cannot be read as the entity. Only the {@code id} column is written, guarded by {@code id IS NULL} and
     * keyed by the engine's row identifier, all rows in one transaction. A second start writes
     * nothing and logs no INFO line; rows that were left are counted again. A failure rolls the
     * whole repair back and is logged at {@code SEVERE}. If the commit and then the rollback fail, the
     * ids may already be stored, and the record says so (#1972). In every case the table is still usable, and an update
     * or delete through a row without an id is refused rather than silently matching nothing.
     * <p>
     * Called by the subclass whose engine can hold a {@code NULL} id ({@code SQLiteDataOperator});
     * MySQL rejects a {@code NULL} primary key, so its operator never calls it.
     *
     * @param rowIdColumn the engine's row-identifier pseudo-column (SQLite's {@code _rowid_}); a
     *                    constant supplied by the subclass, never caller input
     * @return the number of rows given an id
     * @since 6.3.0
     */
    // PMD.AvoidCatchingThrowable: any failure, an Error included, must roll the assignment back
    // before the connection is released (#634); it is rethrown unchanged.
    @SuppressWarnings({"PMD.AvoidCatchingThrowable", "PMD.CloseResource"})
    protected final int backfillNullIds(String rowIdColumn) {
        String select = "SELECT " + rowIdColumn + " AS " + BACKFILL_ROWID + ", `" + tableName + "`.* FROM `"
                + tableName + "` WHERE `id` IS NULL";
        String update = "UPDATE `" + tableName + "` SET `id` = ? WHERE " + rowIdColumn + " = ? AND `id` IS NULL";
        String held = "SELECT COUNT(*) FROM `" + tableName + "` WHERE `id` = ?";
        int reported = 0;
        int generated = 0;
        int shared = 0;
        int alreadyHeld = 0;
        int unusable = 0;
        Connection conn = null;
        boolean discarded = false;
        boolean commitUnresolved = false;
        try {
            conn = dataSource.getConnection();
            boolean autoCommit = conn.getAutoCommit();
            // On a borrowed transaction, isolate the repair without ending the caller's work.
            Savepoint repair = conn instanceof NonClosingConnectionProxy ? conn.setSavepoint() : null;
            if (repair == null) {
                conn.setAutoCommit(false);
            }
            // #634: auto-commit is restored only after a commit or a rollback that succeeded --
            // switching it on over an open transaction commits it -- otherwise the connection is
            // discarded, so a partial assignment is never stored.
            boolean ended = false;
            try {
                List<Object> rowIds = new ArrayList<>();
                List<String> candidates = new ArrayList<>();
                List<Boolean> fromEntity = new ArrayList<>();
                readRowsWithoutId(conn, select, rowIds, candidates, fromEntity);
                Map<String, Integer> occurrences = countCandidateIds(candidates);
                for (int i = 0; i < rowIds.size(); i++) {
                    String id = candidates.get(i);
                    if (id == null) {
                        unusable++;
                    } else if (occurrences.get(id) > 1) {
                        // Maintainer decision 2026-09-29 ("touch none of those rows, only warn"): a reported id more
                        // than one row shares is written to none of them, or a write made through
                        // one row would reach the other.
                        shared++;
                    } else if (isHeld(conn, held, id) || !assignId(conn, update, id, rowIds.get(i))) {
                        alreadyHeld++;
                    } else if (fromEntity.get(i)) {
                        reported++;
                    } else {
                        generated++;
                    }
                }
                if (repair == null) {
                    commitUnresolved = true;
                    conn.commit();
                    commitUnresolved = false;
                } else {
                    conn.releaseSavepoint(repair);
                }
                ended = true;
            } catch (Throwable failure) {
                try {
                    rollbackIdRepair(conn, repair);
                    ended = true;
                    commitUnresolved = false;
                } catch (Throwable rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                    if (repair != null) {
                        throw new DataAccessException(ErrorCode.TRANSACTION_FAILED,
                                "Could not roll back id repair for " + tableName, failure);
                    }
                }
                throw failure;
            } finally {
                if (repair == null && !(ended && restoreAutoCommit(conn, autoCommit))) {
                    discarded = true;
                    DataSourceTransactionManager.discardConnection(dataSource, conn);
                }
            }
        } catch (SQLException e) {
            LOGGER.log(Level.SEVERE, commitUnresolved
                    ? "Could not confirm that ids were assigned to the rows of table '" + tableName
                    + "' that have none: the commit and the rollback both failed, so the ids may already be stored. "
                    + "The next start checks again and assigns ids only to rows that still have none."
                    : "Could not assign ids to the rows of table '" + tableName
                    + "' that have none; nothing was changed. Rows without an id cannot be updated or deleted "
                    + "until this succeeds on a later start.", e);
            return 0;
        } finally {
            // A discarded connection is not touched again: a pool that evicted it would fail on close.
            if (conn != null && !discarded) {
                try {
                    conn.close();
                } catch (SQLException e) {
                    LOGGER.log(Level.WARNING, "Failed to close the id backfill connection of table '"
                            + tableName + "'", e);
                }
            }
        }
        int repaired = reported + generated;
        if (repaired > 0) {
            String status = conn instanceof NonClosingConnectionProxy ? "ID repair pending transaction commit. " : "";
            LOGGER.info(status + "Assigned an id to " + repaired + " row(s) of table '" + tableName
                    + "' that had none (rows written without an id by UltiTools-API 6.2.0): " + reported
                    + " took the id the entity itself reports, " + generated + " were given a new UUID; "
                    + "only the id column was written.");
        }
        int left = shared + alreadyHeld + unusable;
        if (left > 0) {
            LOGGER.warning(left + " row(s) of table '" + tableName + "' still have no id and were left as "
                    + "they are: " + shared + " share a reported id with another row without an id, "
                    + alreadyHeld + " report an id another row already holds, " + unusable
                    + " report no id or could not be read as " + type.getName() + ". No value written to "
                    + "the id column would make them addressable by getId() alone, so they cannot be "
                    + "updated or deleted by id.");
        }
        return repaired;
    }

    /** Returns whether auto-commit was restored; the outcome of the finished repair stands either way. */
    private boolean restoreAutoCommit(Connection conn, boolean autoCommit) {
        try {
            conn.setAutoCommit(autoCommit);
            return true;
        } catch (SQLException e) {
            LOGGER.log(Level.WARNING, "Failed to restore auto-commit after the id backfill of table '" + tableName
                    + "'; discarding the connection", e);
            return false;
        }
    }

    private static void rollbackIdRepair(Connection conn, Savepoint repair) throws SQLException {
        if (repair == null) {
            conn.rollback();
        } else {
            conn.rollback(repair);
            conn.releaseSavepoint(repair);
        }
    }

    /**
     * Reads every row of {@code select} (row identifier first, then the table's columns) and
     * decides which id, if any, would make it addressable.
     * <p>
     * Backfill preserves lookup by the reported id, which may come from another column.
     * Try a UUID only when the entity reports no id and verify the candidate before writing.
     */
    private void readRowsWithoutId(Connection conn, String select, List<Object> rowIds, List<String> candidates,
                                   List<Boolean> fromEntity) throws SQLException {
        queryRunner.query(conn, select, rs -> {
            if (!rs.next()) {
                return null;
            }
            RowMapper<T> mapper = bindColumns(rs);
            do {
                rowIds.add(rs.getObject(1));
                T entity = readEntity(mapper, rs);
                Object reported = entity == null ? null : entity.getId();
                boolean hasReported = reported != null && !reported.toString().isEmpty();
                String candidate = hasReported ? reported.toString() : UUID.randomUUID().toString();
                candidates.add(entity != null && reportsAs(entity, candidate) ? candidate : null);
                fromEntity.add(hasReported);
            } while (rs.next());
            return null;
        });
    }

    private T readEntity(RowMapper<T> mapper, ResultSet rs) throws SQLException {
        try {
            return mapper.map(rs);
        } catch (DataAccessException e) {
            LOGGER.warning("A row of table '" + tableName + "' without an id could not be read as "
                    + type.getName() + " (" + e.getMessage() + "); it is left without an id.");
            return null;
        }
    }

    /**
     * Whether {@code entity}, read back with {@code candidate} in its {@code id} column, reports
     * {@code candidate} from {@code getId()} -- that is, whether writing it makes the row
     * addressable.
     */
    private boolean reportsAs(T entity, String candidate) {
        JsonObject tree = GSON.toJsonTree(entity).getAsJsonObject();
        // BaseDataEntity's id field is named like its column.
        tree.addProperty(ID_COLUMN, candidate);
        Object reported = entityReader.read(GSON, tree).getId();
        return reported != null && candidate.equals(reported.toString());
    }

    /** Whether a row of this table already holds {@code id} in its id column. */
    private boolean isHeld(Connection conn, String held, String id) throws SQLException {
        Number count = queryRunner.query(conn, held, new ScalarHandler<Number>(), id);
        return count != null && count.longValue() > 0;
    }

    /**
     * Writes {@code id} into the row with this row identifier, on the backfill's own connection
     * (so inside its transaction), if the row still has none. A value another row already holds
     * violates the primary key; that is reported as {@code false} and the row is left without an
     * id, since any other value would not be what its entity reports. The statement fails alone:
     * SQLite rolls back only the failing statement, and the transaction continues.
     */
    private boolean assignId(Connection conn, String update, String id, Object rowId) throws SQLException {
        try {
            return queryRunner.update(conn, update, id, rowId) > 0;
        } catch (SQLException e) {
            if (isConstraintViolation(e)) {
                return false;
            }
            throw e;
        }
    }

    private static boolean isConstraintViolation(SQLException e) {
        String state = e.getSQLState();
        // SQLState class 23 is "integrity constraint violation"; the SQLite driver reports a
        // PRIMARY KEY/UNIQUE failure with no SQLState, but always names the constraint.
        return (state != null && state.startsWith("23"))
                || (e.getMessage() != null && e.getMessage().contains("constraint"));
    }

    /**
     * Refuses an update or delete addressed by a {@code null} id (#546): {@code WHERE id = ?} bound
     * to {@code null} matches no row, so the call used to return normally having changed nothing.
     *
     * @param id        the id the caller addressed the row by
     * @param operation what was attempted, for the message
     * @throws DataAccessException if {@code id} is {@code null}
     */
    private void requireId(Object id, String operation) {
        if (id == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to " + operation + " a row of table '" + tableName + "' (" + type.getName()
                            + ") by a null id: no row can be addressed by it.");
        }
    }

    /**
     * The read handler used by {@link #getAll(WhereCondition...)}, {@link #getLike}, and
     * {@link #page}: fires {@code onLoad()} once per row it materializes. {@link #getById} and
     * {@link #delById} deliberately do *not* go through this handler -- see
     * {@link #getRawListHandler()}.
     */
    protected ResultSetHandler<List<T>> getListHandler() {
        ResultSetHandler<List<T>> raw = getRawListHandler();
        return rs -> {
            List<T> list = raw.handle(rs);
            for (T entity : list) {
                entity.onLoad();
            }
            return list;
        };
    }

    /**
     * The same row-materialization logic as {@link #getListHandler()}, without firing
     * {@code onLoad()}. Used internally by {@link #getById} (which fires {@code onLoad()} itself,
     * exactly once, on the single entity it returns) and {@link #delById} (which needs the
     * entity to fire {@code onDelete()} on, but deleting is not loading).
     */
    private ResultSetHandler<List<T>> getRawListHandler() {
        return rs -> {
            List<T> list = new ArrayList<>();
            if (!rs.next()) {
                return list;
            }
            RowMapper<T> mapper = bindColumns(rs);
            do {
                T entity = mapper.map(rs);
                list.add(entity);
            } while (rs.next());
            return list;
        };
    }

    private static boolean isTypedScalar(Class<?> type) {
        return type == UUID.class || type == LocalDateTime.class || (type != null && type.isEnum());
    }

    private static String readScalar(Class<?> type, String text) {
        // A literal alias can itself contain backslashes or quotes. Prefer an exact match.
        if (type.isEnum() && (text.contains("\\") || text.startsWith("\""))) {
            if (GSON.fromJson(new JsonPrimitive(text), type) != null) {
                return text;
            }
            // Older writes removed only the outer quotes. Match the actual encoded spelling
            // so unknown values and malformed escapes keep their usual enum handling.
            for (Object constant : type.getEnumConstants()) {
                String json = GSON.toJson(constant);
                if (json.equals("\"" + text + "\"")) {
                    return GSON.fromJson(json, String.class);
                }
            }
        }
        return text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")
                ? GSON.fromJson(text, String.class) : text;
    }

    /** Use the getter only when this table has no key from a read or insert. */
    String rowId(BaseDataEntity<String> entity) {
        RowKey stored = storedIds.get(entity);
        return stored == null ? entity.getId() : stored.id();
    }

    /** Materialises the current row of a result set as an entity; see {@link #bindColumns(ResultSet)}. */
    private interface RowMapper<E> {
        E map(ResultSet rs) throws SQLException;
    }

    // Reflection is subclass-first. Use the same field for schema, writes and row decoding.
    private Collection<Field> mappedFields(Class<?> type) {
        Map<String, Field> fields = new LinkedHashMap<>();
        for (Field field : ReflectionUtil.getFields(type)) {
            Column column = field.getAnnotation(Column.class);
            if (column != null) {
                String key = columnKey(column.value());
                Field first = fields.putIfAbsent(key, field);
                if (first != null) {
                    String name = first.getAnnotation(Column.class).value();
                    // SQL treats case variants as one column, but query validation requires exact names.
                    if (ID_COLUMN.equals(key) || !name.equals(column.value())) {
                        throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                                first + " maps column '" + name + "' which conflicts with "
                                        + field + " on column '" + column.value() + "'");
                    }
                }
            }
        }
        return fields.values();
    }

    private record ReadColumn(Field field, Class<?> type, String key, String member, boolean scalar, boolean tree,
                              boolean json, boolean narrow) {
        // Decode every column, but never let an excluded field overwrite a bound member.
        void addTo(JsonObject row, JsonElement value) {
            if (member != null) {
                row.add(member, value);
            }
        }

        boolean treeSafe() {
            return (tree || BasicTypeUtil.isBasicType(type) || isTypedScalar(type))
                    && !field.isAnnotationPresent(JsonAdapter.class) && !type.isAnnotationPresent(JsonAdapter.class);
        }

        JsonElement read(Object raw) {
            // Both the streaming and tree readers accept unsigned byte and short values and wrap them.
            if (narrow && raw != null) {
                JsonElement token = raw instanceof String text ? new JsonPrimitive(text) : readNonText(raw);
                int number = readInteger(token, int.class).intValue();
                int narrowed = Primitives.wrap(type) == Byte.class ? (byte) number : (short) number;
                if (number != narrowed) {
                    throw new JsonSyntaxException("Whole number outside the range of its field");
                }
                return new JsonPrimitive(number);
            }
            Object value = type == boolean.class || type == Boolean.class ? normaliseBoolean(raw, key) : raw;
            if (value instanceof String text) {
                String decoded = scalar ? readScalar(type, text) : text;
                if (json && (decoded.startsWith("[") || decoded.startsWith("{"))) {
                    return JsonParser.parseString(decoded);
                }
                return new JsonPrimitive(decoded);
            }
            return readNonText(value);
        }

        private static JsonElement readNonText(Object value) {
            if (value instanceof Boolean flag) {
                return new JsonPrimitive(flag);
            }
            if (value instanceof Integer || value instanceof Long || (value instanceof Double d && Double.isFinite(d))) {
                return new JsonPrimitive((Number) value);
            }
            // JDBC FLOAT used to pass through Float.toString before widening to double.
            if (value instanceof Float f && Float.isFinite(f)) {
                return JsonParser.parseString(f.toString());
            }
            return value == null ? JsonNull.INSTANCE : GSON.toJsonTree(value);
        }
    }

    private Map<String, ReadColumn> buildReadColumns() {
        var entityType = com.google.common.reflect.TypeToken.of(type);
        Map<String, ReadColumn> result = new HashMap<>();
        for (ColumnMapping column : columns) {
            Field field = column.field;
            String key = columnKey(column.columnName);
            Class<?> raw = entityType.resolveType(field.getGenericType()).getRawType();
            boolean scalar = isTypedScalar(raw) && !enumAliases.containsKey(column.columnName);
            boolean excluded = EntityJsonReader.excludedByDefault(field);
            boolean tree = JsonElement.class.isAssignableFrom(raw) && !excluded;
            boolean json = !ID_COLUMN.equals(key) && !BasicTypeUtil.isBasicType(raw)
                    && !CharSequence.class.isAssignableFrom(raw) && !raw.isEnum();
            boolean narrow = (Primitives.wrap(raw) == Byte.class || Primitives.wrap(raw) == Short.class)
                    && !field.isAnnotationPresent(JsonAdapter.class) && !type.isAnnotationPresent(JsonAdapter.class);
            // Entity adapters own the row format and have always received Java field names.
            String member = field.getName();
            if (!type.isAnnotationPresent(JsonAdapter.class)) {
                member = excluded ? null : EntityJsonReader.jsonName(field);
            }
            result.put(key, new ReadColumn(field, raw, key, member, scalar, tree, json, narrow));
        }
        return result;
    }

    // Gson's tree reader narrows numeric tokens without a bounds check and rejects "42.0".
    // Try exact parsing first, then the streaming adapter for decimal integers and exponents.
    private static Number readInteger(JsonElement json, Class<?> target) {
        if (json.isJsonPrimitive()) {
            String value = json.getAsString();
            try {
                if (target == long.class || target == Long.class) {
                    return Long.parseLong(value);
                }
                return Integer.parseInt(value);
            } catch (NumberFormatException ignored) {
                // Includes decimal integers and exponents.
            }
        }
        return (Number) GSON.fromJson(json.toString(), target);
    }

    private record Binding(int index, ReadColumn column, boolean trimmed) {
        /** MySQL drops trailing spaces from CHAR columns, so an empty character is a stored space. */
        JsonElement read(ResultSet row, String table) throws SQLException {
            Object raw = row.getObject(index);
            if (ConditionValues.isUnreadable(raw, column.type)) {
                throw ConditionValues.notFinite(column.field.getName(), row.getString(ID_COLUMN), table);
            }
            return column.read(trimmed && "".equals(raw) ? " " : raw);
        }
    }

    // Only the field plan belongs to the operator. Each SELECT has its own projection, including
    // id repair, reordered columns and schema changes made after the operator was created.
    @SuppressWarnings("PMD.AvoidCatchingGenericException") // Wrap conversion failures, including user adapters.
    private RowMapper<T> bindColumns(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        List<Binding> values = new ArrayList<>();
        List<Binding> trees = new ArrayList<>();
        int count = meta.getColumnCount();
        for (int index = 1; index <= count; index++) {
            String key = columnKey(meta.getColumnLabel(index));
            ReadColumn column = readColumns.get(key);
            if (column != null && (column.tree || !BACKFILL_ROWID.equals(key))) {
                boolean trimmed = this instanceof MysqlDataOperator<?>
                        && Primitives.wrap(column.type) == Character.class && meta.getColumnType(index) == Types.CHAR;
                (column.tree ? trees : values).add(new Binding(index, column, trimmed));
            }
        }
        return result -> {
            JsonObject row = new JsonObject();
            String id = result.getString(ID_COLUMN);
            String field = null;
            T entity;
            try {
                for (Binding binding : values) {
                    field = binding.column.field.getName();
                    binding.column.addTo(row, binding.read(result, tableName));
                }
                field = null;
                entity = entityReader.read(row, rowReader);
                // Bind trees separately so SQL NULL stays distinct from a stored JSON null node.
                for (Binding binding : trees) {
                    field = binding.column.field.getName();
                    ReflectionUtil.setFieldValue(entity, binding.column.field,
                            readTree(result.getString(binding.index), binding.column.type));
                }
            } catch (DataAccessException failure) {
                throw failure;
            } catch (RuntimeException failure) {
                if (field == null) {
                    String member = entityReader.failingMember(row, rowReader);
                    field = values.stream().map(Binding::column).filter(column -> member != null && member.equals(column.member))
                            .map(column -> column.field.getName()).findFirst().orElse(null);
                }
                throw ConditionValues.unreadable(field, id, tableName, failure);
            }
            var unknown = entityReader.unknownNames(row, entity);
            Map<String, Object> names = Map.of();
            if (!unknown.isEmpty()) {
                names = new ConcurrentHashMap<>();
                for (Binding binding : values) {
                    ReadColumn column = binding.column;
                    JsonElement name = unknown.get(column.field);
                    if (name != null) {
                        names.put(column.key, result.getObject(binding.index));
                        ConditionValues.reportUnknownName(reportedNames, column.field, id, tableName, name.getAsString());
                    }
                }
            }
            storedIds.put(entity, new RowKey(id, true, names));
            return entity;
        };
    }

    private static boolean isTreeScalar(Class<?> type) {
        return type == JsonPrimitive.class || type == JsonElement.class;
    }

    /** Keep bare strings at their original width unless the reader would change their value or type. */
    private static String treeText(JsonElement tree) {
        if (tree instanceof JsonPrimitive primitive && primitive.isString()) {
            String text = primitive.getAsString();
            if (primitive.equals(readTree(text, JsonElement.class))) {
                return text;
            }
        }
        return tree.toString();
    }

    private static JsonElement readTree(String text, Class<?> type) {
        if (text == null) {
            return null;
        }
        // Older entity writes stripped the enclosing quotes from string primitives.
        if (isTreeScalar(type)) {
            JsonElement tree = parseTree(text);
            if (type.isInstance(tree)) {
                return tree;
            }
            // Entity writes escaped the string before stripping its quotes. Column updates
            // could store raw text instead. Decode only escapes the old writer could produce.
            if (text.indexOf('\\') >= 0) {
                String quoted = "\"" + text + "\"";
                JsonElement decoded = parseTree(quoted);
                if (decoded != null && quoted.equals(GSON.toJson(decoded))) {
                    return decoded;
                }
            }
            return new JsonPrimitive(text);
        }
        return GSON.fromJson(text, type.asSubclass(JsonElement.class));
    }

    /** Bare legacy strings can look like comments or partial documents to Gson's lenient parser. */
    private static JsonElement parseTree(String text) {
        try (JsonReader reader = new JsonReader(new StringReader(text))) {
            JsonElement tree = GSON.getAdapter(JsonElement.class).read(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                return null;
            }
            // Gson 2.10 accepts mixed-case keywords even in non-lenient mode.
            if ((tree.isJsonNull() || (tree.isJsonPrimitive() && tree.getAsJsonPrimitive().isBoolean()))
                    && !text.trim().equals(tree.toString())) {
                return null;
            }
            return tree;
        } catch (IOException | JsonParseException e) {
            return null;
        }
    }

    /**
     * Fetches a single row by id without firing {@code onLoad()}. Shared by {@link #getById}
     * (which fires {@code onLoad()} on the result) and {@link #delById} (which fires
     * {@code onDelete()} instead -- deleting is not loading).
     */
    private T fetchRawById(Object id) {
        try {
            List<T> list = queryRunner.query(selectByIdSql, getRawListHandler(), columnValue(ID_COLUMN, id));
            return list.isEmpty() ? null : list.get(0);
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to get entity by id from table '" + tableName + "'", e);
        }
    }

    /**
     * Maps a {@link Comparison} to its SQL operator fragment (including the placeholder).
     * <p>
     * Shared by all five relational WHERE builders ({@link #exist(WhereCondition...)},
     * {@link #getAll(WhereCondition...)}, {@link #page(int, int, WhereCondition...)},
     * {@link #del(WhereCondition...)}, {@link #updateIf}) so a given {@code Comparison} means the
     * same thing on every one of them, and on {@code SimpleJsonDataOperator}'s JSON backend. There
     * is no silent fallback to equality: an unhandled constant throws rather than being misread as
     * {@code EQUAL}, since a silent default is exactly how this defect stayed invisible before.
     * <p>
     * {@code INCLUDE}, {@code STARTSWITH} and {@code ENDSWITH} render {@code LIKE ? ESCAPE '!'}:
     * the value is matched literally as text (see {@link #likeWrappedValue}), the way
     * {@code SimpleJsonDataOperator} uses {@code contains}, {@code startsWith} and {@code endsWith}.
     * The escape character is the exclamation mark ({@code LIKE_ESCAPE}), not a backslash: MySQL's
     * default {@code sql_mode} needs a doubled backslash inside the {@code ESCAPE} literal, and with
     * {@code NO_BACKSLASH_ESCAPES} that doubled form is two characters and is rejected, while the
     * exclamation mark means the same thing on SQLite, MySQL in either mode, and H2. No caller text
     * enters the SQL. {@link #getLike} and {@code Query#like} are separate pattern operators and are
     * not affected; {@code EQUAL}, {@code GREATER} and {@code LESS} are unchanged here (the column
     * side of {@code GREATER} and {@code LESS} goes through {@link #orderedComparisonOperand}, and
     * their parameter side is {@code orderedPlaceholder}, which {@link #appendConditions} takes from
     * {@link #orderedComparisonPlaceholder}).
     *
     * @param comparison         the comparison operator
     * @param orderedPlaceholder the parameter operand of {@code GREATER} and {@code LESS}; the other
     *                           comparisons always use a plain {@code ?}
     * @return the SQL fragment, e.g. {@code " > ?"}
     */
    private String sqlOperatorFor(Comparison comparison, String orderedPlaceholder) {
        switch (comparison) {
            case EQUAL:
                return " = ?";
            case GREATER:
                return " > " + orderedPlaceholder;
            case LESS:
                return " < " + orderedPlaceholder;
            case INCLUDE:
            case STARTSWITH:
            case ENDSWITH:
                return " LIKE ? ESCAPE '" + LIKE_ESCAPE + "'";
            default:
                throw new IllegalArgumentException("Unhandled comparison: " + comparison);
        }
    }

    /**
     * Applies pattern escaping to the stored value supplied by the caller.
     * For literal text comparisons every escape character {@code '!'}, {@code %} and {@code _}
     * in it is prefixed with {@code '!'} -- the escape character first, so the prefixes added for
     * the other two are not escaped again -- and only then are the wildcards added that the
     * comparison implies, in the same places {@code SimpleJsonDataOperator} matches:
     * {@code INCLUDE} on both sides, {@code STARTSWITH} after the value, {@code ENDSWITH} before
     * it. A backslash needs no escaping because {@link #sqlOperatorFor} names {@code '!'} as the
     * only escape character. {@code EQUAL}, {@code GREATER} and {@code LESS} pass the value through
     * unchanged.
     *
     * @param comparison the comparison to apply
     * @param value the literal or comparison value
     * @return the value to bind as the SQL parameter
     */
    private Object likeWrappedValue(Comparison comparison, Object value) {
        if (comparison != Comparison.INCLUDE && comparison != Comparison.STARTSWITH
                && comparison != Comparison.ENDSWITH) {
            return value;
        }
        String text = String.valueOf(value);
        StringBuilder literal = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == LIKE_ESCAPE || c == '%' || c == '_') {
                literal.append(LIKE_ESCAPE);
            }
            literal.append(c);
        }
        switch (comparison) {
            case INCLUDE:
                return "%" + literal + "%";
            case STARTSWITH:
                return literal + "%";
            default:
                return "%" + literal;
        }
    }

    /**
     * Returns the SQL operand that a {@code GREATER} or {@code LESS} condition compares on the
     * column side. The default returns {@code column} unchanged, so the database compares the
     * stored value as it is declared. A dialect overrides it to compare the stored value as a number
     * of the field's Java type when the declared column type would not, for example a numeric field
     * left on the default {@code VARCHAR(255)} column.
     * <p>
     * {@link #appendConditions} calls it only for {@code GREATER} and {@code LESS}, and only after
     * {@link #validateColumn(String)} has accepted {@code column}; {@code EQUAL} and the three
     * {@code LIKE} comparisons never reach it. Its result is concatenated into the SQL text, so an
     * override must build it only from {@code column} and constants, never from a condition's
     * value or any other caller text.
     *
     * @param column    an allow-listed {@code @Column} name of the entity
     * @param fieldType the Java type of the field mapped to {@code column}
     * @return the SQL operand to compare, e.g. {@code column} or a cast of it
     * @since 6.3.0
     */
    @ApiStatus.Internal
    protected String orderedComparisonOperand(String column, Class<?> fieldType) {
        return column;
    }

    /**
     * Returns the SQL operand that a {@code GREATER} or {@code LESS} condition compares on the
     * parameter side: the placeholder {@code ?} the condition's value is bound to, or an expression
     * around it. The default returns {@code ?}, so the database compares the value as bound. A dialect
     * overrides it, together with {@link #orderedComparisonOperand(String, Class)}, when both sides
     * must pass through the same conversion to compare the way the stored value reads back, for
     * example a {@code float} field whose stored text keeps fewer digits than the bound value. The
     * value is passed so an override can apply that conversion only to values it keeps the order of,
     * for example a number whose {@code double} value is finite.
     * <p>
     * {@link #appendConditions} calls it only for {@code GREATER} and {@code LESS}, after
     * {@link #validateColumn(String)} has accepted the column, and binds the condition's value to
     * the result's one placeholder. Its result is concatenated into the SQL text, so an override must
     * return exactly one {@code ?} and build the rest only from constants, never from a condition's
     * value or any other caller text; it may only use the value to choose between such constant
     * operands.
     *
     * @param fieldType the Java type of the field the condition compares
     * @param value     the condition's value, which is bound to the placeholder; may be {@code null}
     * @return the SQL operand holding exactly one {@code ?}, e.g. {@code ?} or a cast of it
     * @since 6.3.0
     */
    @ApiStatus.Internal
    protected String orderedComparisonPlaceholder(Class<?> fieldType, Object value) {
        return "?";
    }

    /**
     * Appends a {@code WHERE} clause built from {@code conditions} to {@code sql} and their
     * bound values to {@code params}, routing every column through {@link #sqlOperatorFor} so
     * the four relational builders cannot diverge in how they honor a {@link Comparison} again.
     * <p>
     * When {@code skipEmpty} is {@code true}, conditions whose {@code WhereCondition#isEmpty()}
     * is {@code true} are skipped — {@link #getAll(WhereCondition...)}'s pre-existing behavior,
     * preserved here rather than changed. {@link #exist(WhereCondition...)},
     * {@link #page(int, int, WhereCondition...)}, and {@link #del(WhereCondition...)} do not
     * skip empty conditions; that asymmetry already existed before this method and is not
     * resolved by this change.
     *
     * @param sql        the SQL being built; must already hold the statement up to (not
     *                   including) the WHERE clause
     * @param params     the parameter list to append bound values to, in SQL order
     * @param conditions the conditions to render; must be non-null and non-empty
     * @param skipEmpty  whether to skip conditions whose {@code isEmpty()} is true
     */
    private void appendConditions(StringBuilder sql, List<Object> params, WhereCondition[] conditions,
                                   boolean skipEmpty) {
        appendConditions(sql, params, conditions, skipEmpty, false);
    }

    /**
     * {@link #appendConditions(StringBuilder, List, WhereCondition[], boolean)}, with the switch only
     * {@link #updateIf} turns on (#640): with {@code nullMeansIsNull} a condition with the default
     * {@link Comparison#EQUAL} and a {@code null} value renders {@code <column> IS NULL} and binds
     * nothing for it. Off -- the four read and delete builders -- a {@code null} value is refused like
     * any other {@code null} or non-finite value ({@link ConditionValues#requireComparable}, as of
     * 6.4.0; before, {@code <column> = ?} was bound to {@code null} and matched no row). The caller
     * has already refused a {@code null} value under any other comparison.
     *
     * @param sql             the SQL being built
     * @param params          the parameter list to append bound values to, in SQL order
     * @param conditions      the conditions to render; must be non-null and non-empty
     * @param skipEmpty       whether to skip conditions whose {@code isEmpty()} is true
     * @param nullMeansIsNull whether an EQUAL condition with a {@code null} value means {@code IS NULL}
     */
    private void appendConditions(StringBuilder sql, List<Object> params, WhereCondition[] conditions,
                                   boolean skipEmpty, boolean nullMeansIsNull) {
        boolean first = true;
        for (WhereCondition condition : conditions) {
            if (skipEmpty && condition.isEmpty()) {
                continue;
            }
            validateColumn(condition.getColumn());
            if (first) {
                sql.append(" WHERE ");
                first = false;
            } else {
                sql.append(" AND ");
            }
            if (appendEnumMatch(sql, params, condition)) {
                continue;
            }
            if (nullMeansIsNull && condition.getValue() == null
                    && condition.getComparison() == Comparison.EQUAL) {
                sql.append(condition.getColumn()).append(" IS NULL");
                continue;
            }
            // A null or non-finite value has no comparison meaning shared with the other backends
            // (#815, #696): refused with the same typed exception JSON throws, before any SQL runs.
            ConditionValues.requireComparable(condition, tableName);
            // An id parameter, as in getById, takes any object's text. A condition on the id does not take a player.
            if (ID_COLUMN.equals(condition.getColumn())) {
                ConditionValues.requireNoPlayer(type, ID_COLUMN, readColumns.get(ID_COLUMN).field(), condition.getValue());
            }
            Comparison comparison = condition.getComparison();
            Class<?> fieldType = columnTypes.get(condition.getColumn());
            if (comparison == Comparison.EQUAL && isTypedScalar(fieldType)
                    && !enumAliases.containsKey(condition.getColumn())
                    && (fieldType.isInstance(condition.getValue()) || condition.getValue() instanceof String)) {
                // Raw text for a custom adapter is already in storage format. Its JSON
                // token type cannot be inferred from a caller-supplied string.
                if (condition.getValue() instanceof String && fieldType.isAnnotationPresent(JsonAdapter.class)) {
                    sql.append(condition.getColumn()).append(" = ?");
                    params.add(condition.getValue());
                    continue;
                }
                // Older column updates stored the entire JSON string, including its quotes.
                String json = GSON.toJson(condition.getValue());
                // An enum adapter can write a number or another non-string JSON value.
                if (!json.startsWith("\"")) {
                    sql.append(condition.getColumn()).append(" = ?");
                    params.add(json);
                    continue;
                }
                String plain = GSON.fromJson(json, String.class);
                String escaped = json.substring(1, json.length() - 1);
                sql.append(condition.getColumn()).append(" IN (?");
                params.add(plain);
                // A legacy spelling may now be another constant's literal alias.
                if (plain.equals(readScalar(fieldType, json))) {
                    sql.append(", ?");
                    params.add(json);
                }
                if (!plain.equals(escaped) && plain.equals(readScalar(fieldType, escaped))) {
                    sql.append(", ?");
                    params.add(escaped);
                }
                sql.append(')');
                continue;
            }
            if (comparison == Comparison.EQUAL && isTreeScalar(fieldType)
                    && condition.getValue() instanceof String text) {
                // Entity and single-column writes historically used bare and quoted strings.
                sql.append(condition.getColumn()).append(" IN (?, ?)");
                params.add(text);
                params.add(new JsonPrimitive(text).toString());
                continue;
            }
            Object value = columnValue(condition.getColumn(), condition.getValue());
            String operand = condition.getColumn();
            if (this instanceof MysqlDataOperator<?>
                    && (comparison == Comparison.INCLUDE || comparison == Comparison.ENDSWITH)) {
                String text = String.valueOf(value);
                // MySQL 5.7 Unicode LIKE misreads an escaped % or ! immediately after a wildcard.
                // Encode both operands with a tab (a distinct collation weight), escaping tabs first.
                if (text.startsWith("%") || text.startsWith("!")) {
                    operand = "REPLACE(REPLACE(REPLACE(" + operand
                            + ", '\t', '\t0'), '%', '\t1'), '!', '\t2')";
                    value = text.replace("\t", "\t0").replace("%", "\t1").replace("!", "\t2");
                }
            }
            if (comparison == Comparison.GREATER || comparison == Comparison.LESS) {
                sql.append(orderedComparisonOperand(condition.getColumn(), fieldType));
                sql.append(sqlOperatorFor(comparison,
                        orderedComparisonPlaceholder(fieldType, condition.getValue())));
            } else {
                sql.append(operand);
                sql.append(sqlOperatorFor(comparison, "?"));
            }
            params.add(likeWrappedValue(comparison, value));
        }
    }

    private boolean appendEnumMatch(StringBuilder sql, List<Object> params, WhereCondition condition) {
        if (condition.getComparison() != Comparison.EQUAL) {
            return false;
        }
        String column = condition.getColumn();
        Map<String, Object> aliases = enumAliases.get(column);
        return aliases != null && EnumAliases.appendMatch(sql, params, column, aliases,
                condition.getValue(), enumBinaryType);
    }

    @Override
    public boolean exist(T object) {
        String id = rowId(object);
        if (id == null) {
            return false;
        }
        return exist(WhereCondition.builder().column("id").value(id).build());
    }

    @Override
    public boolean exist(WhereCondition... whereConditions) {
        StringBuilder sql = new StringBuilder("SELECT 1 FROM ").append(tableName);
        List<Object> params = new ArrayList<>();
        if (whereConditions != null && whereConditions.length > 0) {
            appendConditions(sql, params, whereConditions, false);
        }
        try {
            return queryRunner.query(sql.append(" LIMIT 1").toString(), ResultSet::next, params.toArray());
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to check existence in table '" + tableName + "'", e);
        }
    }

    @Override
    public T getById(Object id) {
        T entity = fetchRawById(id);
        if (entity != null) {
            entity.onLoad();
        }
        return entity;
    }

    @Override
    public List<T> getAll() {
        return getAll(WhereCondition.empty());
    }

    @Override
    public List<T> getAll(WhereCondition... whereConditions) {
        return select(selectSql, whereConditions, null, 0, getListHandler());
    }

    long countMatches(WhereCondition[] conditions) {
        return select("SELECT COUNT(*) FROM " + tableName, conditions, null, 0,
                new ScalarHandler<Number>()).longValue();
    }

    List<T> firstMatch(WhereCondition[] conditions, int offset, boolean empty) {
        // Even LIMIT 0 must run the same condition validation as getAll.
        return select(selectSql, conditions, empty ? 0 : 1, offset, getListHandler());
    }

    private <R> R select(String prefix, WhereCondition[] conditions, Integer limit, int offset,
                         ResultSetHandler<R> handler) {
        StringBuilder sql = new StringBuilder(prefix);
        List<Object> params = new ArrayList<>();
        if (conditions != null && conditions.length > 0) {
            appendConditions(sql, params, conditions, true);
        }
        if (limit != null) {
            sql.append(limit == 0 ? " LIMIT 0 OFFSET ?" : " LIMIT 1 OFFSET ?");
            params.add(offset);
        }
        try {
            return queryRunner.query(sql.toString(), handler, params.toArray());
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to get all entities", e);
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Each batch is one {@code WHERE id > ? ORDER BY id LIMIT ?} read that seeks through the primary
     * key, in the column's collation. Outside a transaction its connection is returned to the pool
     * before the callback runs.
     */
    @Override
    public void forEachBatch(int size, Predicate<? super List<T>> action) {
        if (size < 1) {
            throw new IllegalArgumentException("Batch size must be at least 1: " + size);
        }
        Objects.requireNonNull(action, "action");
        String last = null;
        List<T> batch;
        boolean more;
        do {
            batch = batchAfter(last, size);
            if (batch.isEmpty()) {
                return;
            }
            // Both databases sort NULL first, so this finds every missing id before the first call.
            if (rowId(batch.getFirst()) == null) {
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Cannot go through table '" + tableName + "' in batches: it has a row without an id.");
            }
            last = rowId(batch.getLast());
            // The callback owns the list and can change it.
            more = batch.size() == size;
        } while (action.test(batch) && more);
    }

    private List<T> batchAfter(String last, int size) {
        try {
            return last == null
                    ? queryRunner.query(selectSql + " ORDER BY id LIMIT ?", getListHandler(), size)
                    : queryRunner.query(selectSql + " WHERE id > ? ORDER BY id LIMIT ?", getListHandler(), last, size);
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to read a batch of table '" + tableName + "'", e);
        }
    }

    @Override
    public List<T> getLike(String column, String value, LikeType likeType) {
        String sql = selectSql + " WHERE " + column + " LIKE ?";
        String likeValue = value;
        switch (likeType) {
            case START:
                likeValue = value + "%";
                break;
            case END:
                likeValue = "%" + value;
                break;
            case CONTAINS:
                likeValue = "%" + value + "%";
                break;
        }
        try {
            return queryRunner.query(sql, getListHandler(), likeValue);
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to query with LIKE", e);
        }
    }

    @Override
    public List<T> page(int page, int size, WhereCondition... whereConditions) {
        StringBuilder sql = new StringBuilder(selectSql);
        List<Object> params = new ArrayList<>();
        if (whereConditions != null && whereConditions.length > 0) {
            appendConditions(sql, params, whereConditions, false);
        }
        sql.append(" LIMIT ? OFFSET ?");
        params.add(size);
        params.add((page - 1) * size);
        try {
            return queryRunner.query(sql.toString(), getListHandler(), params.toArray());
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to page entities", e);
        }
    }

    /**
     * A full framework rollback restores the previous binding or clears a new one.
     * A manual JDBC savepoint rollback bypasses the manager. Discard instances inserted
     * after that savepoint before issuing further updates.
     */
    private void rememberInsert(T entity, String id) {
        RowKey existing = storedIds.get(entity);
        if (existing != null && existing.loaded()) {
            return; // Reinserting the same key leaves the original read binding intact.
        }
        RowKey key = new RowKey(id, false, Map.of());
        RowKey previous = storedIds.put(entity, key);
        if (queryManager() instanceof JdbcTransactionManager manager && manager.hasActiveTransaction()) {
            // Updates in this transaction already need the key. Restore any earlier binding
            // if the outermost transaction fails, including a rollback-only nested batch.
            DataSourceTransactionManager.onRollback(manager.getConnection(), () -> storedIds.computeIfPresent(entity,
                    (ignored, current) -> current == key ? previous : current));
        }
    }

    @Override
    public void insert(T obj) {
        prepareInsert(obj);
        try {
            Object[] values = insertValues(obj);
            String id = (String) values[idIndex];
            if (queryRunner.update(insertSql, values) > 0) {
                rememberInsert(obj, id);
            }
        } catch (IllegalAccessException e) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Failed to access entity fields", e);
        } catch (SQLException e) {
            throw insertFailed(e);
        }
    }

    private void prepareInsert(T obj) {
        // Auto-generate UUID for id if not set
        if (obj.getId() == null) {
            obj.setId(UUID.randomUUID().toString());
        }
        // Fires before the fields are read for the SQL parameters, so whatever onCreate()
        // writes (e.g. AuditableDataEntity's createdAt/createdBy) is what actually gets persisted.
        obj.onCreate();
    }

    /**
     * {@inheritDoc}
     * <p>
     * Inserts first and reads the stored row only after the database refused the key. Reading first
     * would leave a gap for another writer. {@code INSERT IGNORE} and {@code ON DUPLICATE KEY UPDATE}
     * are not used on MySQL: they also hide conflicts in other unique columns, and the first hides
     * invalid values too.
     */
    @Override
    public InsertResult<T> insertIfAbsent(T entity) {
        prepareInsert(entity);
        Object[] values;
        try {
            values = insertValues(entity);
        } catch (IllegalAccessException e) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Failed to access entity fields", e);
        }
        String id = (String) values[idIndex];
        SQLException refusal = null;
        // The holder of the key can delete its row between the refusal and the read below. Then
        // the key is free again, so insert once more, but never loop on a busy key.
        for (int attempt = 0; attempt < INSERT_IF_ABSENT_ATTEMPTS; attempt++) {
            Connection connection;
            try {
                connection = dataSource.getConnection();
            } catch (SQLException e) {
                throw insertFailed(e);
            }
            T stored;
            try {
                // A trigger can skip the row without an error.
                if (queryRunner.update(connection, insertSql, values) == 0) {
                    throw insertFailed(new SQLException("The database accepted the insert but stored no row."));
                }
                rememberInsert(entity, id);
                return InsertResult.ofCreated(entity);
            } catch (SQLException e) {
                if (isConnectionLost(e) && !queryManager().hasActiveTransaction()) {
                    return InsertResult.ofUnknown(insertFailed(e));
                }
                if (!isConstraintViolation(e)) {
                    throw insertFailed(e);
                }
                refusal = e;
                stored = readStored(connection, id);
            } finally {
                DbUtils.closeQuietly(connection);
            }
            if (stored != null) {
                // Runs after the connection is returned: onLoad() may need one itself.
                stored.onLoad();
                return InsertResult.ofExisting(stored);
            }
        }
        // No row has this id, so another constraint refused the values.
        throw insertFailed(refusal);
    }

    private T readStored(Connection connection, String id) {
        // Under repeatable read, a plain read can miss the row that refused the key. The refused
        // insert already holds a shared lock on it, so asking for the same lock cannot deadlock.
        String sql = this instanceof MysqlDataOperator<?> && queryManager().hasActiveTransaction()
                ? selectByIdSql + " LOCK IN SHARE MODE" : selectByIdSql;
        try {
            List<T> rows = queryRunner.query(connection, sql, getRawListHandler(), id);
            return rows.isEmpty() ? null : rows.getFirst();
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "The row was not inserted because its id exists, and the stored row could not be read from table '"
                            + tableName + "'", e);
        }
    }

    private DataAccessException insertFailed(SQLException cause) {
        return writeFailure("Failed to insert entity", cause);
    }

    /** SQLState class 08 is "connection exception". QueryRunner keeps the state but not the type. */
    private static boolean isConnectionLost(SQLException e) {
        return e.getSQLState() != null && e.getSQLState().startsWith("08");
    }

    /**
     * Deletes by predicate, without loading matched rows into entities first. Consequently this
     * overload does <strong>not</strong> fire {@code onDelete()} -- there is no entity to fire it
     * on without fabricating one, and this class does not fabricate entities to satisfy a hook.
     * {@link #delById(Object)} fetches the entity first and does fire {@code onDelete()} on it.
     */
    @Override
    public void del(WhereCondition... whereConditions) {
        // T-02-TAM-1 / SILENT-01 / D-12: refuse before any SQL text is built and before any
        // QueryRunner interaction. The varargs no-arg call produces a zero-length array, not
        // null -- both shapes are refused here. Stateless: every call re-checks, so this is
        // not a one-shot latch and cannot partially execute on a retry.
        if (whereConditions == null || whereConditions.length == 0) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to delete every row of table '" + tableName + "' with no WhereCondition. "
                            + "Pass an explicit condition, or use a dedicated full-table operation "
                            + "if one genuinely exists.");
        }
        StringBuilder sql = new StringBuilder("DELETE FROM ").append(tableName);
        List<Object> params = new ArrayList<>();
        appendConditions(sql, params, whereConditions, false);
        try {
            queryRunner.update(sql.toString(), params.toArray());
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to delete entities", e);
        }
    }

    // This must be the first statement of each automatic batch. Keep the per-ID reads:
    // a preceding hook can change or delete another selected row on this same connection.
    void lockDeleteBatch(List<String> ids) {
        try {
            if (this instanceof SQLiteDataOperator<?>) {
                // Acquire the writer lock with normal busy handling before taking a read snapshot.
                queryRunner.update("DELETE FROM " + tableName + " WHERE 1 = 0");
            } else if (this instanceof MysqlDataOperator<?>) {
                // Lock in key order regardless of callback order, before the first consistent read.
                String slots = String.join(", ", Collections.nCopies(ids.size(), "?"));
                queryRunner.query("SELECT id FROM " + tableName + " WHERE id IN (" + slots
                        + ") ORDER BY id FOR UPDATE", new ColumnListHandler<>(), ids.toArray());
            }
        } catch (SQLException failure) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "Failed to lock delete batch", failure);
        }
    }

    /**
     * Deletes by id, fetching the entity first so {@code onDelete()} can fire on it -- unlike
     * {@link #del(WhereCondition...)}, which deletes by predicate without materializing rows and
     * therefore does not fire the hook. If no row matches {@code id}, nothing is fetched and
     * {@code onDelete()} does not fire.
     */
    @Override
    public void delById(Object id) {
        deleteByIdCounted(id);
    }

    @Override
    public boolean deleteById(Object id) {
        return deleteByIdCounted(id) > 0;
    }

    /**
     * {@link #delById(Object)}, returning the affected-row count the database reported for the
     * {@code DELETE} (#521), so {@code Query#delete()} can return rows removed instead of rows
     * matched.
     *
     * @param id the row id
     * @return the number of rows the {@code DELETE} removed
     */
    @Override
    public int deleteByIdCounted(Object id) {
        requireId(id, "delete");
        T entity = fetchRawById(id);
        if (entity != null) {
            entity.onDelete();
        }
        String sql = "DELETE FROM " + tableName + " WHERE id = ?";
        try {
            return queryRunner.update(sql, columnValue(ID_COLUMN, id));
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to delete entity by id from table '" + tableName + "'", e);
        }
    }

    @Override
    public void update(String column, Object value, Object id) {
        updateCounted(column, value, id);
    }

    @Override
    public int updateCounted(String column, Object value, Object id) {
        requireId(id, "update");
        // Accept only a mapped non-key column. SQL also recognizes quoted and
        // case-insensitive identifiers, so a literal comparison with "id" is insufficient.
        String target = column == null ? "" : columnKey(column.strip());
        String mappedColumn = knownColumns.stream()
                .filter(name -> !ID_COLUMN.equalsIgnoreCase(name))
                .filter(name -> {
                    String key = columnKey(name);
                    return key.equals(target) || ("`" + key + "`").equals(target)
                            || ("\"" + key + "\"").equals(target) || ("[" + key + "]").equals(target);
                })
                .findFirst()
                .orElseThrow(() -> new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Expected a mapped column other than the primary key 'id'."
                                + " Choose an unused ID, insert the new row and confirm the insert succeeded."
                                + " Only then delete the old one. JSON silently ignores duplicate IDs."));
        Object sqlValue = value instanceof String text && isTreeScalar(columnTypes.get(mappedColumn))
                ? treeText(new JsonPrimitive(text))
                : finite(readColumns.get(columnKey(mappedColumn)).field(), value, id, given -> columnValue(mappedColumn, given));
        requireReadable(readColumns.get(columnKey(mappedColumn)), sqlValue, value, id);
        String sql = "UPDATE " + readWriteTable + " SET " + column + " = ? WHERE id = ?";
        try {
            return warnIfNoRow(queryRunner.update(sql, sqlValue, columnValue(ID_COLUMN, id)), id);
        } catch (SQLException e) {
            throw writeFailure("Failed to update column: " + column, e);
        }
    }

    // Do not predict conversions performed by the driver or database, e.g. dates or CHAR padding.
    private boolean canCheck(ReadColumn column, Object value) {
        if (this instanceof SQLiteDataOperator<?>) {
            return value instanceof String || value instanceof Number || value instanceof byte[];
        }
        if (textColumns.contains(column.key)) {
            return value instanceof String || value instanceof Number;
        }
        return Number.class.isAssignableFrom(Primitives.wrap(column.type)) && (value instanceof Byte
                || value instanceof Short || value instanceof Integer || value instanceof Long || value instanceof BigInteger);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // Never expose the given value through a conversion error.
    private void requireReadable(ReadColumn column, Object sqlValue, Object value, Object id) {
        if (value == null || Primitives.wrap(column.type) == Boolean.class
                || type.isAnnotationPresent(JsonAdapter.class) || !canCheck(column, sqlValue)) {
            return;
        }
        String field = column.field.getName();
        try {
            if (column.tree) {
                readTree(sqlValue.toString(), column.type);
                return;
            }
            JsonObject row = new JsonObject();
            column.addTo(row, column.read(sqlValue));
            if (entityReader.unknownNames(row, rowReader.apply(row)).isEmpty()) {
                return;
            }
        } catch (RuntimeException invalid) {
            // Same refusal as an unknown name.
        }
        throw ConditionValues.unwritable(field, id, tableName, value);
    }

    @Override
    public void update(T obj) throws IllegalAccessException {
        updateRow(obj);
    }

    /**
     * {@inheritDoc}
     * <p>
     * Returns the database's affected-row count for the {@code UPDATE}.
     */
    @Override
    public int updateCounted(T entity) {
        try {
            return updateRow(entity);
        } catch (IllegalAccessException e) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Failed to access entity fields", e);
        }
    }

    /**
     * {@link #update(BaseDataEntity)}, returning the number of rows the {@code UPDATE} changed.
     * A non-null id that matches no row writes nothing and logs one WARNING (#558).
     */
    private int updateRow(T obj) throws IllegalAccessException {
        String id = rowId(obj);
        requireId(id, "update");
        // Fires before the fields below are read for the SQL parameters, so whatever onUpdate()
        // writes (e.g. AuditableDataEntity's updatedAt/updatedBy) is what actually gets
        // persisted. onUpdate() does not touch createdAt/createdBy, so an entity carrying its
        // original creation values in memory persists them unchanged here.
        obj.onUpdate();
        List<Object> params = updateValues(obj, id);
        params.add(id);
        try {
            return warnIfNoRow(queryRunner.update(updateSql, params.toArray()), id);
        } catch (SQLException e) {
            throw writeFailure("Failed to update entity", e);
        }
    }

    /**
     * Logs one WARNING when an update by a non-null id changed no row, and returns the count
     * unchanged (#558, maintainer decision 2026-09-29). The call still returns normally: a row
     * another writer deleted is not a storage failure, and module code catches exceptions from
     * {@code update} as storage failures.
     */
    private int warnIfNoRow(int changed, Object id) {
        if (changed == 0) {
            LOGGER.warning("Update of table '" + tableName + "' matched no row with id '" + id
                    + "'; nothing was written.");
        }
        return changed;
    }

    /**
     * {@inheritDoc}
     * <p>
     * One {@code UPDATE ... SET <every mapped column> WHERE id = ? AND <expected>} statement; the
     * database's affected-row count decides the result, so the check and the write cannot be
     * separated by another writer, on the same server or another one sharing the database.
     * Condition columns pass the same allow-list as every other WHERE clause here, and values are
     * bound as parameters. A {@code null} expected value under the default {@link Comparison#EQUAL}
     * renders {@code <column> IS NULL} and binds nothing (#640); this meaning belongs to this method
     * alone -- {@link #getAll(WhereCondition...)}, {@link #exist(WhereCondition...)},
     * {@link #del(WhereCondition...)} and {@link #page(int, int, WhereCondition...)} refuse a
     * {@code null} value under every comparison (as of 6.4.0, #815). A non-finite number is refused
     * here too ({@link ConditionValues}).
     */
    @Override
    public boolean updateIf(T entity, WhereCondition... expected) {
        String id = rowId(entity);
        requireId(id, "update");
        entity.onUpdate();
        StringBuilder sql = new StringBuilder(updateSetSql);
        List<Object> params;
        try {
            params = updateValues(entity, id);
        } catch (IllegalAccessException e) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Failed to access entity fields", e);
        }
        List<WhereCondition> conditions = new ArrayList<>();
        conditions.add(WhereCondition.builder().column("id").value(id).build());
        if (expected != null) {
            for (WhereCondition condition : expected) {
                if (condition == null) {
                    throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                            "updateIf was given a null condition for table '" + tableName + "'.");
                }
                if (!condition.isEmpty() && condition.getValue() == null
                        && condition.getComparison() != Comparison.EQUAL) {
                    // A null value has a meaning only under EQUAL (IS NULL, #640); `column > NULL`
                    // or `column LIKE NULL` is never true, so the write could never apply and a
                    // caller's re-read-and-retry loop would spin forever.
                    throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                            "updateIf can compare column '" + condition.getColumn() + "' with a null value only under "
                                    + "EQUAL (IS NULL); " + condition.getComparison() + " has no null meaning.");
                }
                conditions.add(condition);
            }
        }
        appendConditions(sql, params, conditions.toArray(new WhereCondition[0]), true, true);
        try {
            return queryRunner.update(sql.toString(), params.toArray()) > 0;
        } catch (SQLException e) {
            throw writeFailure("Failed to conditionally update entity", e);
        }
    }

    /**
     * Every refused write ends here, so a caller can always recognize a repeated unique value. Also
     * names the column when MySQL refuses a value that is too long (1406) or out of range (1264).
     * {@link StatementFailures} has already removed the values from {@code e}.
     */
    private DataAccessException writeFailure(String message, Exception e) {
        DataAccessException repeated = e instanceof SQLException failure ? uniqueIndexes.violation(message, failure) : null;
        if (repeated != null) {
            return repeated;
        }
        if (e instanceof SQLException refused && (refused.getErrorCode() == 1406 || refused.getErrorCode() == 1264)) {
            Matcher reason = REFUSED_COLUMN.matcher(String.valueOf(e.getMessage()));
            if (reason.find()) {
                return new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                        message + ": " + reason.group() + " of table '" + tableName + "'", e);
            }
        }
        return new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, message, e);
    }

    /** One row as {@link #modify} read it, with each mapped column's value as the driver returned it. */
    private record ReadRow<E>(E entity, String id, Map<String, Object> values) {}

    /**
     * {@inheritDoc}
     * <p>
     * The conditions use the values the driver returned, not the entity's fields, so a conversion
     * between the two cannot make them differ.
     */
    @Override
    public ModifyResult modify(Object id, Predicate<? super T> change) {
        Objects.requireNonNull(change, "change");
        requireId(id, "modify");
        return ModifyAttempts.run(queryManager().hasActiveTransaction(), () -> {
            ReadRow<T> row = readForModify(id);
            if (row == null) {
                return ModifyResult.MISSING;
            }
            row.entity.onLoad();
            if (!change.test(row.entity)) {
                return ModifyResult.UNCHANGED;
            }
            if (writeIfUnchanged(row)) {
                return ModifyResult.WRITTEN;
            }
            refuseIncomparable(row);
            return ModifyResult.CONTENDED;
        });
    }

    private ReadRow<T> readForModify(Object id) {
        try {
            return queryRunner.query(selectByIdSql, rs -> {
                if (!rs.next()) {
                    return null;
                }
                T entity = bindColumns(rs).map(rs);
                String key = rs.getString(ID_COLUMN);
                Map<String, Object> values = new LinkedHashMap<>();
                for (ColumnMapping column : columns) {
                    int index = rs.findColumn(column.columnName);
                    if (this instanceof MysqlDataOperator<?> && rs.getMetaData().getColumnType(index) == Types.REAL) {
                        throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                                "modify cannot protect column '" + column.columnName + "' of table '" + tableName
                                        + "': MySQL FLOAT values do not reliably equal the value read from them. "
                                        + "Nothing was written. Change the column to DOUBLE or DECIMAL.");
                    }
                    values.put(column.columnName, rs.getObject(index));
                }
                return new ReadRow<>(entity, key, values);
            }, columnValue(ID_COLUMN, id));
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED,
                    "Failed to get entity by id from table '" + tableName + "'", e);
        }
    }

    /** SQL that is true while {@code column} still holds the value read. Binds it unless it is null. */
    private String unchanged(String column, Object value) {
        String name = "`" + column + "`";
        if (value == null) {
            return name + " IS NULL";
        }
        return value instanceof String ? exactTextMatch(name) : name + " = ?";
    }

    /**
     * Returns the SQL condition that compares a text column with one bound value by its exact
     * characters. A dialect whose {@code =} follows a looser collation overrides it.
     *
     * @param column the quoted column name
     * @return a condition with exactly one {@code ?}
     * @since 7.10.0
     */
    @ApiStatus.Internal
    protected String exactTextMatch(String column) {
        return column + " = ?";
    }

    /**
     * Whether a write in the active transaction was refused only because another connection has
     * written, or is writing, since the transaction's first read.
     *
     * @param failure the failure of the write
     * @return {@code true} if nothing was written because of another writer
     * @since 7.10.0
     */
    @ApiStatus.Internal
    protected boolean isWriteConflict(SQLException failure) {
        return false;
    }

    private boolean writeIfUnchanged(ReadRow<T> row) {
        row.entity.onUpdate();
        StringBuilder sql = new StringBuilder(updateSql);
        List<Object> params;
        try {
            params = updateValues(row.entity, row.id);
        } catch (IllegalAccessException e) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Failed to access entity fields", e);
        }
        params.add(row.id);
        row.values.forEach((column, value) -> {
            sql.append(" AND ").append(unchanged(column, value));
            if (value != null) {
                params.add(value);
            }
        });
        try {
            return queryRunner.update(sql.toString(), params.toArray()) > 0;
        } catch (SQLException e) {
            if (queryManager().hasActiveTransaction() && isWriteConflict(e)) {
                return false;
            }
            throw writeFailure("Failed to modify entity", e);
        }
    }

    /**
     * Tells another writer's change from a column that never equals the value read from it, for
     * example a MySQL {@code TIME(6)}, whose fraction the driver drops. One statement reads the row
     * and evaluates the conditions, so a column is refused only if it holds the same value as before
     * and still does not match.
     */
    private void refuseIncomparable(ReadRow<T> row) {
        StringBuilder sql = new StringBuilder("SELECT ").append(tableName).append(".*");
        List<Object> params = new ArrayList<>();
        row.values.forEach((column, value) -> {
            sql.append(", (").append(unchanged(column, value)).append(')');
            if (value != null) {
                params.add(value);
            }
        });
        params.add(row.id);
        List<String> incomparable;
        try {
            incomparable = queryRunner.query(sql.append(" FROM ").append(tableName).append(" WHERE id = ?").toString(),
                    rs -> {
                        List<String> names = new ArrayList<>();
                        if (rs.next()) {
                            int match = rs.getMetaData().getColumnCount() - row.values.size();
                            for (Map.Entry<String, Object> read : row.values.entrySet()) {
                                if (!rs.getBoolean(++match)
                                        && Objects.deepEquals(rs.getObject(read.getKey()), read.getValue())) {
                                    names.add(read.getKey());
                                }
                            }
                        }
                        return names;
                    }, params.toArray());
        } catch (SQLException e) {
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "Failed to modify entity", e);
        }
        if (!incomparable.isEmpty()) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "modify cannot protect column(s) " + incomparable + " of table '" + tableName + "': the stored value "
                            + "does not equal the value read from it. Nothing was written. Change the column type, "
                            + "or use updateIf with conditions on other columns.");
        }
    }

    private Object[] insertValues(T obj) throws IllegalAccessException {
        Object[] values = new Object[columns.size()];
        int index = 0;
        for (ColumnMapping column : columns) {
            values[index++] = persistedValue(column.field, column.columnName, obj);
        }
        return values;
    }

    private List<Object> updateValues(T obj, String id) throws IllegalAccessException {
        List<Object> params = new ArrayList<>(columns.size() + 1);
        for (ColumnMapping column : columns) {
            params.add(ID_COLUMN.equals(column.columnName) ? id : persistedValue(column.field, column.columnName, obj));
        }
        return params;
    }

    // ===== Transaction support =====

    /**
     * {@inheritDoc}
     * <p>
     * Any {@link Throwable} the action throws -- an {@link Error} included (#634) -- rolls the
     * transaction back and is rethrown as the same instance, so the thread's transaction context is
     * gone afterwards and the next {@code transaction(...)} on that thread starts its own. When the
     * rollback itself throws, the action's throwable still reaches the caller and the rollback
     * failure is attached to it as suppressed. A commit that throws (a failed commit, or
     * {@code UnexpectedRollbackException} for a transaction marked rollback-only) has already ended
     * the transaction and is not followed by a rollback. A commit or rollback that fails never ends
     * in an implicit commit: see {@code DataSourceTransactionManager}.
     */
    @Override
    public <R> R transaction(Callable<R> action) throws Exception {
        return transactionManager == null ? action.call() : inTransaction(transactionManager, action);
    }

    /**
     * {@inheritDoc}
     *
     * @throws UnsupportedOperationException if this operator has no transaction manager, or one the
     *         framework did not create
     */
    @Override
    public <R> R writeTransaction(Callable<R> action) throws Exception {
        if (!(transactionManager instanceof DataSourceTransactionManager manager)) {
            throw new UnsupportedOperationException(
                    "writeTransaction(...) needs an operator obtained from the framework's data store.");
        }
        manager.beginWrite();
        return complete(manager, action);
    }

    TransactionManager queryManager() {
        return transactionManager == null ? standaloneDeletes : transactionManager;
    }

    static <R> R inTransaction(TransactionManager manager, Callable<R> action) throws Exception {
        manager.begin();
        return complete(manager, action);
    }

    // PMD.AvoidCatchingThrowable: an Error must roll the transaction back too (#634); it is
    // rethrown unchanged, never swallowed.
    @SuppressWarnings({"PMD.AvoidCatchingThrowable", "PMD.AvoidCatchingGenericException"})
    private static <R> R complete(TransactionManager manager, Callable<R> action) throws Exception {
        R result;
        try {
            result = action.call();
        } catch (Throwable failure) {
            try {
                manager.rollback();
            } catch (Throwable rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
        // Outside the catch, as in TransactionInterceptor: a commit that throws has already ended
        // the transaction (the manager discards it whether or not the commit succeeds), so there
        // is nothing left to roll back, and a second rollback() would only log that no
        // transaction is active.
        manager.commit();
        return result;
    }

    @Override
    public void transaction(Runnable action) {
        try {
            transaction((Callable<Void>) () -> {
                action.run();
                return null;
            });
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new DataAccessException(ErrorCode.TRANSACTION_FAILED,
                    "Transaction failed", e);
        }
    }

    // ===== JDBC batch operations =====

    @Override
    public void insertAll(List<T> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        transaction(() -> {
            // Auto-generate UUID for entities without id, then fire onCreate() once per entity
            // in list order -- before the second loop below reads fields for the batch
            // PreparedStatement, exactly mirroring insert()'s single-entity ordering. This loop
            // builds its own statement rather than delegating to insert(), so a hook wired only
            // into insert() would silently skip this path.
            for (T entity : entities) {
                if (entity.getId() == null) {
                    entity.setId(UUID.randomUUID().toString());
                }
                entity.onCreate();
            }
            try (Connection conn = dataSource.getConnection()) {
                // The store always supplies a transaction. Keep the old JDBC behavior for a
                // manually constructed auto-commit operator, where chunks cannot roll back together.
                if (this instanceof MysqlDataOperator<?> && entities.size() > 1 && !conn.getAutoCommit()
                        && "MySQL".equalsIgnoreCase(conn.getMetaData().getDatabaseProductName())) {
                    insertMysqlChunks(conn, entities);
                } else {
                    insertJdbcBatch(conn, entities);
                }
            } catch (SQLException | IllegalAccessException e) {
                throw writeFailure("Batch insert failed", e);
            }
        });
    }

    private record Insert<E>(E entity, String id) {}

    private void insertJdbcBatch(Connection conn, List<T> entities) throws SQLException, IllegalAccessException {
        try (PreparedStatement statement = conn.prepareStatement(insertSql)) {
            applyStatementTimeout(statement);
            List<Insert<T>> inserts = new ArrayList<>(entities.size());
            for (T entity : entities) {
                Object[] values = insertValues(entity);
                for (int index = 0; index < values.length; index++) {
                    statement.setObject(index + 1, values[index]);
                }
                inserts.add(new Insert<>(entity, (String) values[idIndex]));
                statement.addBatch();
            }
            int[] counts = statement.executeBatch();
            for (int i = 0; i < counts.length; i++) {
                if (counts[i] > 0 || counts[i] == java.sql.Statement.SUCCESS_NO_INFO) {
                    Insert<T> insert = inserts.get(i);
                    rememberInsert(insert.entity(), insert.id());
                }
            }
        } catch (SQLException e) {
            throw StatementFailures.withoutValues(e, insertSql, uniqueIndexes.names());
        }
    }

    // Read the session limit on the very connection doing the writes. Connector/J also initializes
    // maxFieldSize from its client-side maxAllowedPacket, which the caller can set lower.
    private long mysqlPacketBudget(Connection connection) throws SQLException {
        try (PreparedStatement probe = connection.prepareStatement(
                "SELECT @@session.max_allowed_packet, @@session.sql_mode")) {
            applyStatementTimeout(probe);
            try (ResultSet result = probe.executeQuery()) {
                if (!result.next()) {
                    throw new SQLException("Missing MySQL session packet limit");
                }
                // A non-strict multi-row INSERT can coerce NULL in a NOT NULL column to a default.
                List<String> modes = List.of(result.getString(2).split(","));
                if (!modes.contains("STRICT_TRANS_TABLES") && !modes.contains("STRICT_ALL_TABLES")) {
                    return 0;
                }
                int client = probe.getMaxFieldSize();
                long limit = Math.min(result.getLong(1), client > 0 ? client : Long.MAX_VALUE);
                // Bound the driver's statement buffer even on servers with very large packet limits.
                return Math.min(limit, 1024 * 1024) - 128 - 4L * insertSql.length();
            }
        }
    }

    // Include separators, quotes, protocol types and numeric literals. Allow four bytes per UTF-16
    // unit and doubling for escaping or hex literals.
    private static long tupleBytes(Object[] values) {
        long bytes = 4 + 32L * values.length;
        for (Object value : values) {
            if (value instanceof String text) {
                bytes += 8L * text.length();
            }
        }
        return bytes;
    }

    private void insertMysqlChunks(Connection connection, List<T> entities) throws SQLException, IllegalAccessException {
        long budget = mysqlPacketBudget(connection);
        if (budget <= 0) {
            insertJdbcBatch(connection, entities);
            return;
        }
        int maxRows = 65535 / columns.size();
        // Preserve the original batch boundary: validate all loaded keys and capture each value
        // once after the hooks, before executing even the first INSERT.
        List<T> batch = List.copyOf(entities);
        List<Object[]> rows = new ArrayList<>(batch.size());
        for (T entity : batch) {
            rows.add(insertValues(entity));
        }
        int start = 0;
        long bytes = 0;
        for (int i = 0; i < rows.size(); i++) {
            long size = tupleBytes(rows.get(i));
            // Never reject a single row on an estimate. It gets the original one-row statement.
            if (i > start && (i - start >= maxRows || bytes + size > budget)) {
                executeInsertChunk(connection, rows.subList(start, i));
                start = i;
                bytes = 0;
            }
            bytes += size;
        }
        executeInsertChunk(connection, rows.subList(start, rows.size()));
        // A late duplicate rolls back earlier chunks. Publish bindings only after all writes succeed.
        for (int i = 0; i < batch.size(); i++) {
            rememberInsert(batch.get(i), (String) rows.get(i)[idIndex]);
        }
    }

    private void executeInsertChunk(Connection connection, List<Object[]> chunk) throws SQLException {
        String sql = insertSql + (", " + insertTuple).repeat(chunk.size() - 1);
        int inserted;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = 1;
            for (Object[] row : chunk) {
                for (Object value : row) {
                    statement.setObject(index++, value);
                }
            }
            applyStatementTimeout(statement);
            inserted = statement.executeUpdate();
        } catch (SQLException e) {
            throw StatementFailures.withoutValues(e, insertSql, uniqueIndexes.names());
        }
        if (inserted != chunk.size()) {
            throw new SQLException("Incomplete MySQL batch insert into " + tableName);
        }
    }

    @Override
    public void updateAll(List<T> entities) throws IllegalAccessException {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        // Checked before the batch starts, so a refused batch writes nothing.
        // Keep each key paired with its entity even if a hook reorders the caller's list.
        List<T> batch = List.copyOf(entities);
        List<String> ids = new ArrayList<>(batch.size());
        for (T entity : batch) {
            String id = rowId(entity);
            requireId(id, "update");
            ids.add(id);
        }
        try {
            transaction((Callable<Void>) () -> {
                try (Connection conn = dataSource.getConnection();
                     PreparedStatement pstmt = conn.prepareStatement(updateSql)) {
                    // D-10: this statement bypasses queryRunner entirely -- same reasoning as
                    // insertAll's identical call above.
                    applyStatementTimeout(pstmt);
                    for (int index = 0; index < batch.size(); index++) {
                        T entity = batch.get(index);
                        String id = ids.get(index);
                        // Fires once per entity, in list order, before this entity's fields are
                        // read below -- this loop builds its own statement rather than
                        // delegating to update(T), so a hook wired only into update(T) would
                        // silently skip this path.
                        entity.onUpdate();
                        int idx = 1;
                        for (ColumnMapping col : columns) {
                            pstmt.setObject(idx++, ID_COLUMN.equals(col.columnName)
                                    ? id : persistedValue(col.field, col.columnName, entity));
                        }
                        pstmt.setObject(idx, id);
                        pstmt.addBatch();
                    }
                    int[] changed = pstmt.executeBatch();
                    for (int row = 0; row < changed.length; row++) {
                        // Statement.SUCCESS_NO_INFO (-2) says nothing about the row; only 0 means no match.
                        warnIfNoRow(changed[row], ids.get(row));
                    }
                } catch (SQLException e) {
                    throw writeFailure("Batch update failed", StatementFailures.withoutValues(e, updateSql, uniqueIndexes.names()));
                } catch (IllegalAccessException e) {
                    throw writeFailure("Batch update failed", e);
                }
                return null;
            });
        } catch (IllegalAccessException e) {
            throw e;
        } catch (DataAccessException e) {
            throw e;
        } catch (Exception e) {
            throw new DataAccessException(ErrorCode.TRANSACTION_FAILED,
                    "Batch update transaction failed", e);
        }
    }

    /**
     * The value written for one {@code @Column} field of {@code obj}. Gson trees use
     * {@link #treeText(JsonElement)}, which quotes ambiguous strings. Other non-basic
     * values are serialized as JSON with the outer quotes of a string removed.
     * <p>
     * Inserts derive the key from the getter because the inherited field may be unset (#546).
     * Updates use the loaded or inserted key in SET and WHERE even if the getter changes or returns null.
     * Methods taking an explicit id use the supplied argument.
     */
    private Object persistedValue(Field field, String columnName, T obj) throws IllegalAccessException {
        // The inherited id field erases to Serializable. Use the same encoding as id predicates.
        if (!ID_COLUMN.equals(columnName)) {
            Object current = field.get(obj);
            RowKey key = storedIds.get(obj);
            if (key != null && !key.names.isEmpty()) {
                String column = columnKey(columnName);
                if (current == null) {
                    return key.names.get(column);
                }
                key.names.remove(column);
            }
            return finite(field, current, obj, value -> encodeValue(field.getType(), value));
        }
        // Only inserts bind the key here. Check the literal value after onCreate and before
        // either a single statement or the entire batch executes.
        Object id = columnValue(ID_COLUMN, obj.getId());
        RowKey stored = storedIds.get(obj);
        if (stored != null && stored.loaded() && (stored.id() == null || !stored.id().equals(id))) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Cannot insert a loaded entity under another key in table '" + tableName
                            + "'. Use a new instance for the new row.");
        }
        return id;
    }

    /** Encodes a field's value for a statement, but refuses a number the field cannot hold. */
    private Object finite(Field field, Object value, Object row, UnaryOperator<Object> encoder) {
        if (!ConditionValues.isUnstorable(value, field.getType())) {
            try {
                Object stored = encoder.apply(value);
                if (!overflowsWhenRead(field, stored)) {
                    return stored;
                }
            } catch (IllegalArgumentException e) {
                // Gson refuses such a number inside a list or an object, but does not name the field.
                if (!ConditionValues.holdsNonFinite(TREES.toJsonTree(value))) {
                    throw e;
                }
            }
        }
        throw ConditionValues.notFinite(field.getName(), row instanceof BaseDataEntity<?> ? rowId(type.cast(row)) : row, tableName);
    }

    /** The text keeps every digit of a large number, but a map, for example, reads it as an infinity. */
    private boolean overflowsWhenRead(Field field, Object stored) {
        if (!(stored instanceof String text) || BasicTypeUtil.isBasicType(field.getType())
                || field.isAnnotationPresent(JsonAdapter.class) || !LARGE_NUMBER.matcher(text).lookingAt()) {
            return false;
        }
        var declared = com.google.common.reflect.TypeToken.of(type).resolveType(field.getGenericType()).getType();
        try {
            return ConditionValues.holdsNonFinite(TREES.toJsonTree(GSON.fromJson(text, declared)));
        } catch (JsonParseException e) {
            // A text that only looks like a list or an object holds no number.
            return false;
        }
    }

    private Object columnValue(String column, Object value) {
        // Callers can also supply the stored text directly.
        if (value == null || value instanceof String) {
            return value;
        }
        // IDs are text keys, even when the caller supplies a UUID or another object.
        if (ID_COLUMN.equals(column)) {
            return value.toString();
        }
        ConditionValues.requireConvertible(type, column, readColumns.get(columnKey(column)).field(), value);
        Class<?> fieldType = columnTypes.get(column);
        if (fieldType == String.class && !(value instanceof JsonElement)) {
            return characterText(ConditionValues.forStringField(
                    readColumns.get(columnKey(column)).field(), value, GSON));
        }
        return encodeValue(fieldType, value);
    }

    private Object encodeValue(Class<?> fieldType, Object value) {
        if (value instanceof JsonElement tree) {
            return treeText(tree);
        }
        if (value != null && !BasicTypeUtil.isBasicType(fieldType)) {
            String json = GSON.toJson(value);
            if (json.startsWith("\"") && json.endsWith("\"")) {
                json = value instanceof Enum<?> ? GSON.fromJson(json, String.class)
                        : json.substring(1, json.length() - 1);
            }
            value = json;
        }
        return characterText(value);
    }

    /** Connector/J has no text binding for Character and would send its Java-serialized bytes. */
    private static Object characterText(Object value) {
        return value instanceof Character ? value.toString() : value;
    }

    // ===== Column mapping helper =====

    private record ColumnMapping(String columnName, Field field) {}

    private List<ColumnMapping> getColumnMappings() {
        List<ColumnMapping> mappings = new ArrayList<>();
        for (Field field : mappedFields(type)) {
            field.setAccessible(true);
            Column col = field.getAnnotation(Column.class);
            mappings.add(new ColumnMapping(col.value(), field));
        }
        return mappings;
    }

    // ===== Table creation (abstract) =====

    /**
     * Creates the SQL statement to create the table.
     * <p>
     * Override this method to customize table creation for different databases.
     *
     * @param type the entity class
     * @return the CREATE TABLE SQL statement
     */
    protected abstract String createTableSqlFromClazz(Class<T> type);

    /**
     * Normalises whatever the driver returned for a {@code boolean} column into a real
     * {@link Boolean}, so Gson deserialises it correctly.
     * <p>
     * The previous version converted only {@code Number}, on the stated assumption that "SQLite
     * stores BOOLEAN as INTEGER (0/1)". That assumption does not hold here, because of what this
     * class writes: {@code @Column}'s default type is {@code VARCHAR(255)} and
     * {@link #buildColumnDefinitions} emits it verbatim, so a {@code boolean} field with no
     * explicit {@code type} gets a text column. {@code rs.getObject} then returns a
     * {@code String}, the {@code Number} branch was skipped, and Gson coerced the JSON string
     * {@code "1"} to {@code false} -- every defaulted boolean column read back false regardless of
     * what was stored (#388). It was one root cause behind a banned player still being able to
     * join, {@code /unban} reporting "not banned" for a player it had just banned, and a world's
     * weather flag having no effect.
     * <p>
     * Both representations are handled rather than one, because both exist in the field: tables
     * created before this fix have text columns holding {@code "1"}/{@code "0"}, and a column
     * declared with an explicit numeric or boolean {@code type} returns a {@code Number} or
     * {@code Boolean}. The column type is deliberately left as it is -- correcting it would change
     * the schema for new installs only, would not help the tables that already exist, and reading
     * both forms is required either way.
     * <p>
     * An unrecognised value is logged rather than quietly becoming {@code false}. Quietly becoming
     * {@code false} is precisely the behaviour this method exists to remove.
     *
     * @param value   whatever {@code ResultSet.getObject} returned
     * @param colName the column name, for the diagnostic
     * @return {@code null}, or a {@link Boolean}
     * @since 6.3.0
     */
    private static Object normaliseBoolean(Object value, String colName) {
        if (value == null || value instanceof Boolean) {
            return value;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0;
        }
        if (value instanceof String) {
            String text = ((String) value).trim();
            if ("1".equals(text) || "true".equalsIgnoreCase(text)) {
                return Boolean.TRUE;
            }
            if ("0".equals(text) || "false".equalsIgnoreCase(text)) {
                return Boolean.FALSE;
            }
        }
        LOGGER.warning("Boolean column '" + colName + "' holds a value this reader does not "
                + "recognise: " + value.getClass().getSimpleName() + " " + value
                + ". Reading it as false. Recognised forms are boolean, any number (0 is false), "
                + "and the strings \"1\"/\"0\"/\"true\"/\"false\".");
        return Boolean.FALSE;
    }

    /**
     * Builds the column definitions portion of CREATE TABLE.
     */
    protected String buildColumnDefinitions(Class<T> type) {
        StringBuilder stringBuilder = new StringBuilder();
        for (Field field : mappedFields(type)) {
            Column column = field.getAnnotation(Column.class);
            stringBuilder.append("`").append(column.value()).append("` ").append(column.type()).append(",");
        }
        return stringBuilder.toString();
    }
}
