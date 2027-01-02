package com.ultikits.ultitools.interfaces.impl.data.json;

import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.interfaces.impl.data.DataKeys;
import com.ultikits.ultitools.interfaces.impl.data.ModifyAttempts;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Serializable;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;

import com.google.common.collect.MapMaker;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSerializer;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.Comparison;
import com.ultikits.ultitools.entities.InsertResult;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.Cached;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.Query;
import com.ultikits.ultitools.interfaces.impl.data.ConditionValues;
import com.ultikits.ultitools.interfaces.impl.data.EntityJsonReader;
import com.ultikits.ultitools.interfaces.impl.data.QueryImpl;
import com.ultikits.ultitools.interfaces.impl.data.RowCountingDelete;
import com.ultikits.ultitools.interfaces.impl.data.UniqueKey;
import com.ultikits.ultitools.manager.JsonTransactionManager;
import com.ultikits.ultitools.utils.BeanCopyUtil;
import com.ultikits.ultitools.utils.FileUtils;
import com.ultikits.ultitools.utils.JsonPathUtil;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Simple Json data operator.
 *
 * @param <T> Data type inherited from BaseDataEntity
 * @author wisdomme
 * @version 1.0.0
 */
public class SimpleJsonDataOperator<T extends BaseDataEntity<String>>
        implements DataOperator<T>, Cached, RowCountingDelete {
    private static final Logger LOGGER = Logger.getLogger(SimpleJsonDataOperator.class.getName());
    /**
     * Default Gson has no bundled adapter for {@code java.time.LocalDateTime}: its reflective
     * fallback tries to reach {@code LocalDateTime}'s private fields, which JDK 9+'s module
     * system refuses without {@code --add-opens java.base/java.time}, throwing
     * {@code JsonIOException} the first time this operator serializes an entity carrying a
     * non-null {@code LocalDateTime}-typed {@code @Column} (02-08 --
     * {@code AuditableDataEntity#createdAt}/{@code updatedAt} were always {@code null} before
     * this plan, so the whole-entity {@code GSON.toJson(...)} calls below never reached this type
     * until the lifecycle hooks started populating it). Mirrors
     * {@code AbstractRelationalDataOperator}'s identical adapter (02-08), serializing to/from
     * {@link LocalDateTime#toString()}'s ISO-8601 form.
     */
    static final Gson GSON = new GsonBuilder()
            .serializeNulls()
            .setPrettyPrinting()
            .registerTypeAdapter(LocalDateTime.class, (JsonSerializer<LocalDateTime>) (src, type, context) ->
                    src == null ? JsonNull.INSTANCE : new JsonPrimitive(src.toString()))
            .registerTypeAdapter(LocalDateTime.class, (JsonDeserializer<LocalDateTime>) (json, type, context) ->
                    json.isJsonNull() ? null : LocalDateTime.parse(json.getAsString()))
            .create();

    // Keeps a non-finite number in the tree, so that the field can be named and a bad row does not
    // break a query or an update that does not read it.
    static final Gson TREES = GSON.newBuilder().serializeSpecialFloatingPointValues().create();

    private static final Gson STORED = EntityJsonReader.strictIntegers(GSON.newBuilder()).create();

    // Match the old Map<String, Object> reader, including numbers inside objects and arrays.
    // A tree reader's nextDouble() would widen 0.1f instead of parsing the JSON token "0.1".
    private static final Gson QUERY_VALUES = new GsonBuilder()
            .setObjectToNumberStrategy(reader -> {
                try {
                    return Double.valueOf(reader.nextString());
                } catch (NumberFormatException invalid) {
                    throw new IOException("Invalid JSON number in a query column", invalid);
                }
            }).create();

    private final EntityJsonReader<T> entityReader;
    private final String storeLocation;
    private final Class<T> type;
    /** The rows, which operators of other classes can share. */
    private final JsonTable table;
    /**
     * The rows of other classes as this one reads them, empty for a row that it cannot read. A row is never changed,
     * so an entry stays right for as long as the row lives.
     */
    private final Map<Object, Optional<T>> views = new MapMaker().weakKeys().makeMap();
    /**
     * SQL column name (lowercase) -&gt; Java field name.
     * <p>
     * Callers always query using the SQL column name declared on {@code @Column} (52 call sites
     * across 17 Modules), but the key Gson serializes into the map is the Java field name -- the
     * two don't line up on snake_case vs. camelCase, and the query would silently return zero
     * hits. This map translates the former into the latter, matching the read path
     * {@code AbstractRelationalDataOperator#getListHandler()} already uses. See issue #176.
     */
    private final Map<String, String> columnToFieldName;

    /**
     * The {@link JsonTransactionManager} every read and write of this operator goes through: the
     * identity's manager, which {@code JsonStore} passes in, or, for an operator constructed
     * directly, the manager of a standalone identity of its own (see
     * {@link #SimpleJsonDataOperator(String, Class)}). Fixed at construction, so this operator's
     * readers and committers always use the same transaction contexts, the same visibility lock
     * and the same journal.
     */
    private final JsonTransactionManager transactionManager;

    /**
     * The table write locks this operator's writes take: {@code JsonStore}'s shared lock table,
     * or, for an operator constructed directly, a lock table of its own.
     */
    private final JsonLockTable lockTable;

    private final List<UniqueKey> uniqueKeys;
    /** The mapped fields that {@link #uniqueKeys} name, by column. */
    private final Map<String, Field> uniqueFields = new LinkedHashMap<>();
    /**
     * Each stored instance's values in the columns of every unique key. A stored instance is never
     * changed, so an entry stays right for as long as the instance lives, and goes away with it.
     */
    private final Map<T, List<List<String>>> uniqueValues = new MapMaker().weakKeys().makeMap();

    /**
     * An operator over the table directory {@code storeLocation}, with an identity of its own: its
     * transactions journal in {@code <storeLocation>.ultitools-journal}, a sibling of the table
     * directory, and it has its own table locks. Before it reads the table directory it recovers
     * that journal, so the entries it loads include every transaction committed before a crash.
     * Servers reach JSON data through {@code JsonStore}, whose operators share their plugin's
     * identity; this constructor serves code that builds an operator directly.
     *
     * @param storeLocation the table directory, one {@code <key>.json} file per entity
     * @param type          the entity type
     * @throws DataAccessException if the table directory cannot be listed or an entity file cannot be identified
     * @throws DataAccessException naming the file if a committed journal record is damaged; nothing
     *         is changed, and constructing the operator again succeeds once the file has been moved
     *         out of the journal directory
     */
    public SimpleJsonDataOperator(String storeLocation, Class<T> type) {
        this(storeLocation, type,
                new JsonTransactionManager(JsonIdentity.forStandaloneTable(storeLocation)), new JsonLockTable());
    }

    /**
     * An operator of an identity {@code JsonStore} manages: it uses that identity's manager (and so
     * its journal, commit gate and visibility lock) and the store's lock table, and registers with
     * the identity so the identity's checkpoints capture its changes. Recovers the identity's
     * journal before reading the table directory (for {@code JsonStore} it already has, and this is
     * a no-op), so the table files read here include every committed record.
     *
     * @param tableDirectory     the table directory, a direct child of the identity root
     * @param type               the entity type
     * @param transactionManager the identity's manager
     * @param lockTable          the store's lock table
     */
    SimpleJsonDataOperator(String tableDirectory, Class<T> type, JsonTransactionManager transactionManager,
            JsonLockTable lockTable) {
        this.type = type;
        this.entityReader = new EntityJsonReader<>(type);
        this.columnToFieldName = buildColumnToFieldName(type);
        this.transactionManager = transactionManager;
        this.lockTable = lockTable;
        JsonIdentity identity = transactionManager.journalIdentity();
        this.table = identity.table(identity.tableName(tableDirectory));
        this.storeLocation = identity.journal().identityRoot().resolve(table.name).toString();
        identity.recoverOnce();
        File file = new File(storeLocation);
        File[] files = file.listFiles(SimpleJsonDataOperator::isEntityFile);
        if (files == null && !Files.notExists(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            throw new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED,
                    "Cannot list JSON table directory " + file.getAbsolutePath());
        }
        boolean first = !table.opened;
        Map<Object, T> loaded = new ConcurrentHashMap<>();
        Set<File> unreadable = ConcurrentHashMap.newKeySet();
        if (files != null) {
            Stream<File> unknown = Arrays.stream(files).filter(dataFile -> !table.holds(FileUtils.mainName(dataFile)));
            // JsonStore holds the checkpoint mutex for a later class. Entity code can open another
            // table, which would wait for that mutex on any other thread.
            (first ? unknown.parallel() : unknown).forEach(dataFile -> {
                T entity;
                JsonObject row = null;
                try (Reader reader = Files.newBufferedReader(dataFile.toPath(), StandardCharsets.UTF_8)) {
                    row = GSON.fromJson(reader, JsonObject.class);
                    entity = Objects.requireNonNull(entityReader.read(STORED, row));
                } catch (EntityJsonReader.OutOfRange outside) {
                    unreadable.add(dataFile);
                    String field = row == null ? null : entityReader.failingMember(row, data -> STORED.fromJson(data, type));
                    logUnreadable(dataFile, DataKeys.DATA_JSON_NUMBER_RANGE, Arg.string("field", Objects.toString(field, "?")));
                    return;
                } catch (Exception e) {
                    unreadable.add(dataFile);
                    logUnreadable(dataFile, DataKeys.DATA_JSON_CORRUPTED);
                    return;
                }
                String id;
                try {
                    id = entity.getId();
                } catch (RuntimeException e) {
                    throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                            "Cannot read the entity id from " + dataFile.getAbsolutePath(), e);
                }
                String key = FileUtils.mainName(dataFile);
                if (id != null && !key.equals(id)) {
                    throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                            "JSON id '" + id + "' does not match " + dataFile.getAbsolutePath());
                }
                rememberNames(key, row, entity);
                loaded.put(key, entity);
            });
        }
        this.uniqueKeys = UniqueKey.declaredOn(type, tableName());
        List<Map.Entry<Object, T>> visible = new ArrayList<>(loaded.entrySet());
        if (!first) {
            table.shared = true;
            table.keepTexts(table.rows, file);
            table.keepTexts(loaded, file);
            visible.addAll(seen(List.copyOf(table.rows.entrySet())));
        }
        refuseRepeatedValues(visible);
        transactionManager.publishUnderVisibilityLock(() -> {
            table.rows.putAll(loaded);
            table.revision = identity.nextGeneration();
            return null;
        });
        table.loadedFromDisk.addAll(loaded.keySet());
        table.unreadableFiles.addAll(unreadable);
        table.unreadableFiles.removeIf(dataFile -> table.holds(FileUtils.mainName(dataFile)));
        table.opened = true;
        if (first) {
            // One operator stands for the table in checkpoints.
            identity.register(this);
        }
    }

    private void rememberNames(Object key, JsonObject row, T entity) {
        var unknown = entityReader.unknownNames(row, entity);
        if (!unknown.isEmpty()) {
            Map<String, JsonElement> names = new LinkedHashMap<>();
            unknown.forEach((field, name) -> {
                names.put(EntityJsonReader.jsonName(field), name);
                ConditionValues.reportUnknownName(table.reportedNames, field, key, tableName(), name.getAsString());
            });
            table.unknownNames.put(entity, names);
        }
    }

    private static void logUnreadable(File dataFile, MessageKey reason, Arg... more) {
        String path = dataFile.getAbsolutePath();
        Arg[] args = Arrays.copyOf(more, more.length + 1);
        args[more.length] = Arg.string("path", path);
        String message = FrameworkMessages.plain(reason, args);
        // Without a message catalogue the fallback is just the key.
        Bukkit.getLogger().log(Level.SEVERE, message.contains(path) ? message : message + " " + path);
    }

    /**
     * {@code row} as this operator's class reads it, or {@code null} if there is none or the class cannot read it.
     * Runs entity code of the module, so never call it while holding the visibility lock.
     */
    @SuppressWarnings("unchecked") // While the table is not shared, this class wrote every row.
    private T view(Object key, BaseDataEntity<String> row) {
        if (row == null || !table.shared || row.getClass() == type) {
            return (T) row;
        }
        Optional<T> view = views.get(row);
        if (view == null) {
            view = Optional.ofNullable(read(key, row));
            views.put(row, view);
        }
        return view.orElse(null);
    }

    private T read(Object key, BaseDataEntity<String> row) {
        try {
            JsonObject data = GSON.fromJson(table.text(row), JsonObject.class);
            T entity = entityReader.read(STORED, data);
            rememberNames(key, data, entity);
            if (entity.getId() != null) {
                requireMatchingId(key, entity.getId());
            }
            return entity;
        } catch (Exception | LinkageError e) {
            logUnreadable(fileOf(key), DataKeys.DATA_JSON_OTHER_CLASS);
            return null;
        }
    }

    /** The {@link #view} of each row, without the rows that this class cannot read. */
    @SuppressWarnings({"unchecked", "rawtypes"}) // As in view.
    private List<Map.Entry<Object, T>> seen(List<Map.Entry<Object, BaseDataEntity<String>>> rows) {
        if (!table.shared) {
            return (List) rows;
        }
        List<Map.Entry<Object, T>> seen = new ArrayList<>(rows.size());
        for (Map.Entry<Object, BaseDataEntity<String>> each : rows) {
            T row = view(each.getKey(), each.getValue());
            if (row != null) {
                seen.add(Map.entry(each.getKey(), row));
            }
        }
        return seen;
    }

    /** The row that the calling thread sees under {@code key}, as its last writer stored it. */
    private BaseDataEntity<String> current(Object key) {
        return readVisible(transaction -> mergedGet(transaction, key));
    }

    /** Checks the stored member before a conversion can confuse a missing value with a primitive default.
     * @since 7.17.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    @org.jetbrains.annotations.ApiStatus.Experimental
    public boolean missingForStep(Object key, Field field) {
        var row = Objects.requireNonNull(current(key));
        var members = GSON.fromJson(table.text(row), JsonObject.class);
        return EntityJsonReader.jsonNames(field).stream().allMatch(name -> !members.has(name) || members.get(name).isJsonNull());
    }

    /** Whether the stored row lacks the member, unlike an explicit null. Unknown for a type with its own adapter.
     * @since 7.17.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    @org.jetbrains.annotations.ApiStatus.Experimental
    public boolean absentForStep(Object key, Field field) {
        var row = GSON.fromJson(table.text(Objects.requireNonNull(current(key))), JsonObject.class);
        return !type.isAnnotationPresent(com.google.gson.annotations.JsonAdapter.class)
                && EntityJsonReader.jsonNames(field).stream().noneMatch(row::has);
    }

    /** Whether this class reads the value that the row stores for an earlier mapping of the same column. It does not if the
     * field is absent, or if it reads a member that another class left there and that holds another value.
     * @since 7.19.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    @org.jetbrains.annotations.ApiStatus.Experimental
    public boolean currentForStep(Object key, Field earlier, Field field) {
        var row = GSON.fromJson(table.text(Objects.requireNonNull(current(key))), JsonObject.class);
        var newest = member(row, earlier);
        var own = member(row, field);
        if (type.isAnnotationPresent(com.google.gson.annotations.JsonAdapter.class) || newest == null) {
            return true;
        }
        return own == null ? newest.getValue().isJsonNull()
                : own.getKey().equals(newest.getKey()) || sameJson(own.getValue(), newest.getValue());
    }

    /** The member that is read into the field: the last one, if the row has several of its names. */
    private static Map.Entry<String, JsonElement> member(JsonObject row, Field field) {
        var names = EntityJsonReader.jsonNames(field);
        return row.entrySet().stream().filter(each -> names.contains(each.getKey())).reduce((first, next) -> next).orElse(null);
    }

    /** Whether the row stores, for an earlier mapping of the same column, exactly the initial value of the field in this
     * class. Storing that value for the field then loses nothing.
     * @since 7.18.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    @org.jetbrains.annotations.ApiStatus.Experimental
    public boolean sameForStep(Object key, Field earlier, Field field) {
        var stored = Objects.requireNonNull(current(key));
        T row = Objects.requireNonNull(view(key, stored));
        JsonElement own = TREES.toJsonTree(absentForStep(key, field) ? row : initial(row, field)).getAsJsonObject()
                .get(EntityJsonReader.jsonName(field));
        var value = member(GSON.fromJson(table.text(stored), JsonObject.class), earlier);
        return value == null || value.getValue().isJsonNull() || sameJson(value.getValue(), own);
    }

    /** A copy of {@code row} in which the field has the value that this class gives it if the row lacks it. */
    private T initial(T row, Field field) {
        JsonObject members = TREES.toJsonTree(row).getAsJsonObject();
        members.remove(EntityJsonReader.jsonName(field));
        return entityReader.read(STORED, members);
    }

    /**
     * Compares numbers by the exact decimal value of their text. Gson compares them as doubles, so the text 0.2 differs
     * from a float 0.2 in memory, and some different large numbers are equal.
     */
    private static boolean sameJson(JsonElement one, JsonElement other) {
        if (one instanceof JsonPrimitive a && other instanceof JsonPrimitive b && a.isNumber() && b.isNumber()) {
            return a.getAsBigDecimal().compareTo(b.getAsBigDecimal()) == 0;
        }
        if (one instanceof JsonArray a && other instanceof JsonArray b) {
            return a.size() == b.size() && IntStream.range(0, a.size()).allMatch(i -> sameJson(a.get(i), b.get(i)));
        }
        if (one instanceof JsonObject a && other instanceof JsonObject b) {
            return a.keySet().equals(b.keySet()) && a.keySet().stream().allMatch(name -> sameJson(a.get(name), b.get(name)));
        }
        return one.equals(other);
    }

    /** Stores a field that the row lacks, with the value that this class reads for it.
     * @since 7.17.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    @org.jetbrains.annotations.ApiStatus.Experimental
    public void completeForStep(Object key, Field field) {
        if (absentForStep(key, field)) {
            write(transaction -> {
                var stored = current(key);
                T row = Objects.requireNonNull(view(key, stored));
                T copy = entityReader.read(STORED, TREES.toJsonTree(row).getAsJsonObject());
                store(key, copy, stored, row, EntityJsonReader.jsonName(field));
                return null;
            });
        }
    }

    /** Replaces the value that this class reads for a field with the initial one, as if the row lacked the field.
     * @since 7.19.0
     */
    @org.jetbrains.annotations.ApiStatus.Internal
    @org.jetbrains.annotations.ApiStatus.Experimental
    public void resetForStep(Object key, Field field) {
        write(transaction -> {
            var stored = current(key);
            T row = Objects.requireNonNull(view(key, stored));
            store(key, initial(row, field), stored, row, EntityJsonReader.jsonName(field));
            return null;
        });
    }

    private File fileOf(Object key) {
        return new File(storeLocation, key + JsonFileNames.EXTENSION);
    }

    /** Refuses a table whose rows already break a unique key. Changes neither the rows nor their files. */
    @SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Mapped @Column fields are usually private.
    private void refuseRepeatedValues(List<Map.Entry<Object, T>> visible) {
        if (uniqueKeys.isEmpty()) {
            return;
        }
        for (Field field : ReflectionUtil.getFields(type)) {
            Column column = field.getAnnotation(Column.class);
            if (column != null && uniqueKeys.stream().anyMatch(key -> key.columns().contains(column.value()))) {
                field.setAccessible(true);
                uniqueFields.putIfAbsent(column.value(), field);
            }
        }
        for (int i = 0; i < uniqueKeys.size(); i++) {
            int index = i;
            Map<List<String>, List<String>> rows = new HashMap<>();
            visible.forEach(row -> {
                List<String> values = uniqueValuesOf(row.getKey(), row.getValue()).get(index);
                if (!values.isEmpty()) {
                    rows.computeIfAbsent(values, ignored -> new ArrayList<>()).add(row.getKey().toString());
                }
            });
            rows.values().removeIf(ids -> ids.size() < 2);
            if (rows.isEmpty()) {
                continue;
            }
            Map<List<String>, List<String>> listed = new LinkedHashMap<>();
            int left = UniqueKey.LISTED_ROWS;
            for (List<String> values : rows.keySet().stream().sorted(Comparator.comparing(List::toString)).toList()) {
                if (left > 0) {
                    List<String> ids = rows.get(values).stream().sorted().limit(left).toList();
                    listed.put(values, ids);
                    left -= ids.size();
                }
            }
            throw uniqueKeys.get(i).alreadyViolated(listed, rows.size(), rows.values().stream().mapToLong(List::size).sum(),
                    "(each row is the file <id>.json in " + storeLocation + ")", null);
        }
    }

    /** One list for each unique key: the row's values as text, or empty if one of them is null. */
    private List<List<String>> uniqueValuesOf(Object id, T row) {
        return uniqueValues.computeIfAbsent(row, ignored -> uniqueKeys.stream().map(key -> {
            List<String> values = new ArrayList<>();
            for (String column : key.columns()) {
                Object value = "id".equals(column) ? id : fieldValue(uniqueFields.get(column), row);
                if (value == null) {
                    return List.<String>of();
                }
                values.add(value instanceof String text ? text : GSON.toJson(value));
            }
            return values;
        }).toList());
    }

    private static Object fieldValue(Field field, Object row) {
        try {
            return field.get(row);
        } catch (IllegalAccessException e) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Failed to access entity fields", e);
        }
    }

    /**
     * Refuses {@code row} if another of {@code rows} has the same values in a unique key. The caller
     * holds this table's write lock until the row is stored.
     */
    private void requireUnique(Object id, T row, List<Map.Entry<Object, T>> rows) {
        List<List<String>> values = uniqueValuesOf(id, row);
        if (values.stream().allMatch(List::isEmpty)) {
            return;
        }
        for (Map.Entry<Object, T> other : rows) {
            if (other.getKey().equals(id)) {
                continue;
            }
            List<List<String>> others = uniqueValuesOf(other.getKey(), other.getValue());
            for (int i = 0; i < values.size(); i++) {
                if (!values.get(i).isEmpty() && values.get(i).equals(others.get(i))) {
                    throw uniqueKeys.get(i).violated("Failed to store entity '" + id + "'", null);
                }
            }
        }
    }

    private void requireUnique(Object id, T row) {
        if (!uniqueKeys.isEmpty()) {
            requireUnique(id, row, seen(readVisible(transaction -> mergedEntries(transaction).toList())));
        }
    }

    JsonTable table() {
        return table;
    }

    private static boolean isEntityFile(File entry) {
        if (!entry.getName().endsWith(JsonFileNames.EXTENSION)) {
            return false;
        }
        try {
            return Files.readAttributes(entry.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile();
        } catch (IOException e) {
            throw new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED,
                    "Cannot inspect JSON table entry " + entry.getAbsolutePath(), e);
        }
    }

    /**
     * The manager this operator uses, fixed at construction.
     *
     * @return this operator's transaction manager, never {@code null}
     */
    JsonTransactionManager transactionManager() {
        return transactionManager;
    }

    /** The lock table this operator's writes lock in. */
    JsonLockTable lockTable() {
        return lockTable;
    }

    /** The name of this operator's table for messages: its {@code @Table} value, else the entity's simple name. */
    String tableName() {
        Table table = type.getAnnotation(Table.class);
        return table != null ? table.value() : type.getSimpleName();
    }

    /** Validation can fail before write() gets a chance to mark an expired transaction rollback-only. */
    private void checkDeadlineBeforeValidation() {
        JsonTransaction transaction = transactionManager().currentTransaction();
        if (transaction != null) {
            transaction.checkDeadline(this);
        }
    }

    /**
     * Runs one write while holding this table's write lock. Inside a transaction the transaction
     * first rejects the write if it is read-only or past its deadline, then takes the lock, before
     * {@code body} evaluates or stages anything, and holds it until the transaction ends; outside
     * one the lock is held for the duration of the call. Every visibility-lock step {@code body}
     * takes comes after the table lock, so no thread waits for a table lock while holding the
     * visibility lock.
     *
     * @param body the write, given the calling thread's transaction or {@code null} outside one
     * @param <R>  the write's result
     * @return what {@code body} returned
     * @throws DataAccessException if the transaction is read-only or past its deadline, or the lock
     *                             wait fails (deadlock or lock-wait timeout)
     */
    private <R> R write(Function<JsonTransaction, R> body) {
        JsonTransaction transaction = transactionManager().currentTransaction();
        if (transaction != null) {
            transaction.beforeWrite(this);
            return body.apply(transaction);
        }
        JsonLockTable table = lockTable;
        table.acquire(this, table.defaultDeadlineNanos());
        try {
            return body.apply(null);
        } finally {
            table.release(this);
        }
    }

    /**
     * Runs {@code read} with the calling thread's transaction (or {@code null} outside one) under
     * the visibility read side. {@code read} only collects references; conditions, detaching and
     * hooks run after this returns. Inside a transaction the transaction first checks its deadline
     * and, at {@code REPEATABLE_READ} or {@code SERIALIZABLE}, takes this table's lock -- before
     * the read side is taken, never while holding it.
     */
    private <R> R readVisible(Function<JsonTransaction, R> read) {
        JsonTransactionManager manager = transactionManager();
        JsonTransaction transaction = manager.currentTransaction();
        if (transaction != null) {
            transaction.beforeRead(this);
        }
        return manager.readUnderVisibilityLock(() -> read.apply(transaction));
    }

    /**
     * The entry for {@code key} as {@code transaction} sees it: its staged write when it has one
     * ({@code null} for a staged delete), otherwise the committed entry. Outside a transaction,
     * the committed entry. Called under the visibility read side.
     */
    private BaseDataEntity<String> mergedGet(JsonTransaction transaction, Object key) {
        JsonTransaction.Overlay<BaseDataEntity<String>> overlay = transaction == null ? null : transaction.overlay(this);
        if (overlay != null) {
            JsonTransaction.Staged<BaseDataEntity<String>> staged = overlay.get(key);
            if (staged != null) {
                return staged.value;
            }
        }
        return table.rows.get(key);
    }

    /** {@link #mergedGet} by an entity id, trying its string form when the key type differs. */
    private BaseDataEntity<String> mergedFind(JsonTransaction transaction, Object id) {
        BaseDataEntity<String> stored = mergedGet(transaction, id);
        return stored != null ? stored : mergedGet(transaction, id.toString());
    }

    /**
     * Every entry {@code transaction} sees (every committed entry when it is {@code null}): the
     * committed entries whose key has no staged write, then the staged puts. Called under the
     * visibility read side; collects references only. Committed values are never changed in
     * place, so the references stay valid after the lock is released.
     */
    private Stream<Map.Entry<Object, BaseDataEntity<String>>> mergedEntries(JsonTransaction transaction) {
        return mergedEntries(transaction == null ? null : transaction.overlay(this));
    }

    private Stream<Map.Entry<Object, BaseDataEntity<String>>> mergedEntries(
            JsonTransaction.Overlay<BaseDataEntity<String>> overlay) {
        Stream<Map.Entry<Object, BaseDataEntity<String>>> committed = table.rows.entrySet().stream();
        if (overlay == null) {
            return committed;
        }
        return Stream.concat(committed.filter(entry -> !overlay.contains(entry.getKey())), overlay.puts());
    }

    /**
     * Take references under the visibility lock, but run Gson (including user adapters) outside it.
     * Stop collecting at the remaining result limit. If a publication or a reentrant staged write
     * intervenes, discard the partial result and take one complete snapshot, as for an unfiltered
     * read. Never combine two versions or retry indefinitely under a busy writer.
     */
    private final class Scan {
        private final JsonTransaction transaction;
        private final long committedRevision = table.revision;
        private final JsonTransaction.Overlay<BaseDataEntity<String>> overlay;
        private final long stagedRevision;
        private final Iterator<Map.Entry<Object, BaseDataEntity<String>>> entries;

        Scan(JsonTransaction transaction) {
            this.transaction = transaction;
            overlay = transaction == null ? null : transaction.overlay(SimpleJsonDataOperator.this);
            stagedRevision = overlay == null ? 0 : overlay.revision();
            entries = mergedEntries(transaction).iterator();
        }

        private boolean readBatch(List<Map.Entry<Object, BaseDataEntity<String>>> batch, int count) {
            if (table.revision != committedRevision
                    || (transaction != null && transaction.overlay(SimpleJsonDataOperator.this) != overlay)
                    || (overlay != null && overlay.revision() != stagedRevision)) {
                return false;
            }
            while (batch.size() < count && entries.hasNext()) {
                batch.add(entries.next());
            }
            return true;
        }

        List<Map.Entry<Object, T>> collect(int limit, Predicate<Map.Entry<Object, T>> matches) {
            List<Map.Entry<Object, T>> result = new ArrayList<>();
            List<Map.Entry<Object, BaseDataEntity<String>>> batch = new ArrayList<>();
            while (result.size() < limit) {
                batch.clear();
                int count = Math.min(64, limit - result.size());
                if (!transactionManager.readUnderVisibilityLock(() -> readBatch(batch, count))) {
                    var snapshot = transactionManager.readUnderVisibilityLock(() -> mergedEntries(transaction).toList());
                    return seen(snapshot).stream().filter(matches).limit(limit).toList();
                }
                for (var entry : seen(batch)) {
                    if (matches.test(entry)) {
                        result.add(entry);
                    }
                }
                if (batch.size() < count) {
                    break;
                }
            }
            return result;
        }
    }

    /**
     * Stores {@code detachedValue} under {@code key}: staged in the calling thread's transaction,
     * or, outside one, put into the committed entries in one step (see
     * {@link #publishPlainWrite(Supplier)}).
     *
     * @param previous the row that it replaces
     * @param before   {@code previous} as this class reads it
     * @param column   the only JSON member that changes, or {@code null} for the whole entity
     */
    private void store(Object key, T detachedValue, BaseDataEntity<String> previous, T before, String column) {
        requireWritableFile(key);
        requireMatchingId(key, detachedValue.getId());
        requireUnique(key, detachedValue);
        table.keepText(detachedValue, previous, before, column);
        JsonTransaction transaction = transactionManager().currentTransaction();
        if (transaction != null) {
            transaction.overlayForWrite(this).put(key, detachedValue);
            return;
        }
        // The table lock excludes other writers. Compare outside the visibility lock: adapters
        // are user code. Preserve an existing dirty generation, even during a checkpoint.
        BaseDataEntity<String> committed = comparableValue(key);
        if (committed != null && sameContent(committed, table.text(detachedValue)) && table.rows.get(key) == committed) {
            return;
        }
        publishPlainWrite(() -> {
            table.rows.put(key, detachedValue);
            markDirty(key);
            return null;
        });
    }

    private BaseDataEntity<String> comparableValue(Object key) {
        return table.loadedFromDisk.contains(key) ? null : table.rows.get(key);
    }

    private boolean sameContent(BaseDataEntity<String> previous, String afterImage) {
        // Entity equality may only compare ids. Tree equality also loses precision on some
        // numbers. Use exactly the representation the journal and checkpoint would write.
        return previous != null && table.text(previous).equals(afterImage);
    }

    /**
     * Applies a write made outside any transaction: with the identity's commit gate held (read
     * side), then the visibility write side, so a checkpoint's capture sees it whole or not at all
     * and every reader sees it at one instant. The caller holds this table's write lock. Plain
     * writes are not journaled: they reach disk at the next checkpoint, as before 6.3.0.
     * {@code apply} updates in-memory maps only and marks every key it changes dirty.
     */
    private <R> R publishPlainWrite(Supplier<R> apply) {
        ReentrantReadWriteLock.ReadLock gate = transactionManager.journalIdentity().commitGate().readLock();
        gate.lock();
        try {
            return transactionManager.publishUnderVisibilityLock(apply);
        } finally {
            gate.unlock();
        }
    }

    /** Marks {@code key} changed since the last checkpoint, with a fresh generation. */
    private void markDirty(Object key) {
        table.revision = transactionManager.journalIdentity().nextGeneration();
        table.dirty.put(key, table.revision);
        // All published puts and deletes come here. A failed checkpoint keeps the dirty
        // generation, and only a successful checkpoint can make this value clean again.
        table.loadedFromDisk.remove(key);
    }

    /**
     * Applies one transaction's staged writes for this operator to the committed entries and marks
     * each key dirty. Called only by {@link JsonTransaction#commit()}, after the transaction's
     * journal record is committed, holding this table's write lock, the commit gate's read side and
     * the visibility write side. Takes no lock of its own, so a commit holding the write side never
     * waits for anything.
     *
     * @param overlay the staged writes; a {@code null} value is a staged delete
     */
    void applyStaged(JsonTransaction.Overlay<BaseDataEntity<String>> overlay) {
        overlay.forEach((key, value) -> {
            if (value == null) {
                table.rows.remove(key);
            } else {
                table.rows.put(key, value);
            }
            markDirty(key);
        });
    }

    /**
     * Adds the journal entries of one transaction's staged writes for this table to
     * {@code record}, in staging order: the entity's JSON for a put (the form a checkpoint writes to
     * its file), a delete for a staged delete.
     *
     * @throws IllegalArgumentException if a key is not one path segment
     * @throws com.ultikits.ultitools.exceptions.UniqueConstraintException if a write that ran while
     *         this transaction was suspended took a unique value that it staged
     */
    void journalEntries(JsonTransaction.Overlay<BaseDataEntity<String>> overlay, List<JsonJournal.Entry> record) {
        // Table locks keep other threads out, but the same thread can write past a suspended transaction.
        if (!uniqueKeys.isEmpty() && overlay.base() != table.revision) {
            List<Map.Entry<Object, T>> rows =
                    seen(transactionManager.readUnderVisibilityLock(() -> mergedEntries(overlay).toList()));
            seen(overlay.puts().toList()).forEach(put -> requireUnique(put.getKey(), put.getValue(), rows));
        }
        // Compare at commit, not staging: a suspended transaction can be overtaken by another
        // write on the same thread. A dirty prior value might only be in memory, so even its
        // identical transactional replacement needs a durable record and a new generation.
        overlay.removeIf((key, value) -> {
            JsonJournal.Entry entry = checkpointEntry(key, value);
            if (value != null && !table.dirty.containsKey(key) && sameContent(comparableValue(key), entry.afterImage())) {
                return true;
            }
            record.add(entry);
            return false;
        });
    }

    /**
     * The journal entry that brings {@code key}'s file to {@code value}: the entity's JSON (the
     * form this operator has always written to its files) for a value, a delete for {@code null}.
     *
     * @throws IllegalArgumentException if {@code key} is not one path segment
     */
    JsonJournal.Entry checkpointEntry(Object key, Object value) {
        return value == null
                ? JsonJournal.Entry.delete(table.name, key)
                : JsonJournal.Entry.put(table.name, key, table.text(value));
    }

    /**
     * Adds every dirty key of this operator, with its generation and its committed value (or
     * {@code null} if the entry is gone), to {@code captured}. Called by
     * {@link JsonIdentity#checkpoint()} under the commit gate's write side, when no commit or
     * plain write is applying. Collects references only; committed values are never changed in
     * place.
     */
    void captureDirty(List<JsonIdentity.Captured> captured) {
        for (Map.Entry<Object, Long> mark : table.dirty.entrySet()) {
            Object key = mark.getKey();
            captured.add(new JsonIdentity.Captured(this, key, mark.getValue(), table.rows.get(key)));
        }
    }

    /**
     * Clears {@code key}'s dirty mark if it still carries {@code generation}: a key written again
     * after a checkpoint's capture keeps its newer mark for the next checkpoint.
     */
    void clearDirty(Object key, long generation) {
        table.dirty.remove(key, generation);
    }

    /** {@inheritDoc} */
    @Override
    public Set<String> unreadableIds() {
        Set<String> ids = table.unreadableFiles.stream().map(FileUtils::mainName).collect(Collectors.toSet());
        if (table.shared) {
            table.rows.forEach((key, row) -> {
                if (view(key, row) == null) {
                    ids.add(key.toString());
                }
            });
        }
        return Set.copyOf(ids);
    }

    /** Reject before staging a put, since crash recovery replays committed records before loading files. */
    private void requireWritableFile(Object key) {
        if (table.unreadableFiles.contains(fileOf(key))) {
            throw unreadable(key, ". Repair or move the file while the server is stopped, then restart.");
        }
    }

    private DataAccessException unreadable(Object key, String reason) {
        return new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED,
                "Refusing to overwrite unreadable JSON file " + fileOf(key).getAbsolutePath() + reason);
    }

    /**
     * Refuses an id that cannot name this table's entity file {@code <id>.json}: an empty id, or one
     * containing a slash, a backslash or NUL. Such an entry could never be journaled or written by a
     * checkpoint; before 6.3.0 it was flushed into a sub-path and read back as a corrupt entry.
     */
    private void requireStorableKey(Object key) {
        try {
            JsonJournal.Entry.delete(table.name, key);
        } catch (IllegalArgumentException invalid) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to insert into JSON table '" + tableName() + "' an entity whose id cannot name"
                            + " its file: " + invalid.getMessage(), invalid);
        }
    }

    /**
     * Refuses a new id whose file {@code <id>.json} the insert must not create (question 12 A of
     * the Phase 20.4 decisions): a Windows device name with or without an extension, a trailing
     * dot or space, {@code .} or {@code ..}, a control character, a path separator, a file name
     * longer than 255 UTF-8 bytes, or a name this server's file system rejects or does not resolve
     * to {@code <table directory>/<id>.json} (on Windows, {@code < > : " | ? *}, including a leading
     * drive prefix such as {@code c:}). See {@link JsonFileNames}. Called only for a key the insert
     * creates, so an existing file whose name these rules would refuse keeps working.
     */
    private void requireCreatableKey(Object key) {
        String id = String.valueOf(key);
        String refusal = JsonFileNames.creationRefusal(Paths.get(storeLocation), id);
        if (refusal != null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to insert into JSON table '" + tableName() + "' an entity whose id cannot name its file:"
                            + " id '" + JsonFileNames.shown(id) + "': " + refusal + ". A UUID string always works;"
                            + " otherwise use lowercase letters, digits, '-' and '_', and not a Windows device name"
                            + " (con, nul, aux, prn, com1-com9, lpt1-lpt9). Do not use player names as ids: names"
                            + " such as 'Con' and 'Nul' are valid player names.");
        }
    }

    /**
     * Builds the "SQL column name -&gt; Java field name" mapping from the entity class's
     * {@code @Column} annotations. Collected along the inheritance chain, so the
     * {@code @Column("id")} inherited from {@code BaseDataEntity} is included too.
     *
     * @param type the entity type
     * @return an unmodifiable map keyed by the lowercased SQL column name
     */
    private static Map<String, String> buildColumnToFieldName(Class<?> type) {
        Map<String, String> mapping = new LinkedHashMap<>();
        for (Field field : ReflectionUtil.getFields(type)) {
            if (field.isAnnotationPresent(Column.class)) {
                // Must use Locale.ROOT: under a Turkish/Azerbaijani default locale, 'I' folds to
                // dotless 'ı' -- if either the table-build side or the query side instead follows
                // the system locale, column names stop matching.
                String name = field.getAnnotation(Column.class).value().toLowerCase(Locale.ROOT);
                if ("id".equals(name) && field.getDeclaringClass() != BaseDataEntity.class) {
                    throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                            field.getDeclaringClass().getName() + "." + field.getName()
                                    + " conflicts with BaseDataEntity.id on reserved column 'id'");
                }
                mapping.putIfAbsent(name, field.getName());
            }
        }
        return Collections.unmodifiableMap(mapping);
    }

    /**
     * Resolves the caller-supplied column name into the key used in the Gson-serialized map.
     *
     * @param column the caller-supplied column name, which may be a SQL column name, a Java
     *               field name, or a nested path
     * @return a key or path that can be passed directly to {@link JsonPathUtil}
     */
    private String resolveColumn(String column) {
        if (column == null) {
            return null;
        }
        String fieldName = columnToFieldName.get(column.toLowerCase(Locale.ROOT));
        return fieldName != null ? fieldName : column;
    }

    /**
     * Returns a detached copy of {@code entity}, produced by the same Gson form this operator
     * persists to disk (#522).
     * <p>
     * Every read path hands out one of these rather than the instance that the table holds,
     * and {@link #insert} stores one rather than the caller's instance. Before 6.3.0 the cached
     * instances themselves were returned, so changing a loaded entity without calling
     * {@code update(...)} changed the store and was written at the next flush -- on
     * {@code datasource.type: json} only; the relational backends materialise every row afresh,
     * so there a change without {@code update(...)} never persisted. The copy is what makes the
     * same module code behave the same on every backend.
     *
     * @param entity the cached (or caller-supplied) instance
     * @return a new instance equal in every persisted field
     */
    private T detach(T entity) {
        // Through a JSON tree rather than text: the same Gson form, without pretty-printing a
        // string only to parse it again.
        T copy = entityReader.read(GSON, finiteTree(entity));
        table.keepNames(copy, entity, null);
        return copy;
    }

    /** A copy to store. Reading a finite number into its field can still overflow, for example in a map. */
    private T storableCopy(T entity) {
        T copy = detach(entity);
        finiteTree(copy);
        return copy;
    }

    /** The tree that {@code entity} is stored as. Refuses a number that no backend can store. */
    private JsonObject finiteTree(T entity) {
        JsonObject tree = TREES.toJsonTree(entity).getAsJsonObject();
        for (Map.Entry<String, JsonElement> field : tree.entrySet()) {
            if (ConditionValues.holdsNonFinite(field.getValue())) {
                throw ConditionValues.notFinite(field.getKey(), entity.getId(), tableName());
            }
        }
        return tree;
    }

    /**
     * Refuses an update or delete addressed by a {@code null} id (#546), which no entry can have
     * as its key; the cache is a {@code ConcurrentHashMap}, so it used to surface as a raw
     * {@code NullPointerException}. Mirrors {@code AbstractRelationalDataOperator}'s refusal.
     */
    private void requireId(Object id, String operation) {
        if (id == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to " + operation + " an entry of JSON store '" + type.getName()
                            + "' by a null id: no entry can be addressed by it.");
        }
    }

    private void requireMatchingId(Object key, String id) {
        if (!key.equals(id)) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Entity ID does not match its storage key in JSON table '" + tableName() + "'.");
        }
    }

    private List<T> loadAll(List<Map.Entry<Object, T>> entries) {
        List<T> copies = new ArrayList<>(entries.size());
        for (Map.Entry<Object, T> entry : entries) {
            T copy = detach(entry.getValue());
            copy.onLoad();
            // Legacy null IDs remain readable. Query.delete rejects them before deleting any row.
            String id = copy.getId();
            if (id != null) {
                requireMatchingId(entry.getKey(), id);
            }
            copies.add(copy);
        }
        return copies;
    }

    /**
     * Looks the entry up by the entity's id, as the relational operators do (#522). Comparing the
     * caller's instance with the cached one through {@code equals()} stopped matching once reads
     * and inserts were detached: an entity whose {@code equals()} covers a field it changed without
     * calling {@code update(...)} no longer equals the stored copy.
     */
    @Override
    public boolean exist(T object) {
        Object id = object == null ? null : object.getId();
        return id != null && view(id.toString(), readVisible(transaction -> mergedFind(transaction, id))) != null;
    }

    @Override
    public boolean exist(WhereCondition... whereConditions) {
        // getAllRaw, not getAll: an existence check is not a read that returns entities to the
        // caller, so it must not fire onLoad() as a side effect of computing a boolean.
        return !getAllRaw(1, whereConditions).isEmpty();
    }

    @Override
    public T getById(Object id) {
        String key = id.toString();
        T visible = view(key, current(key));
        if (visible == null) {
            return null;
        }
        T entity = detach(visible);
        entity.onLoad();
        return entity;
    }

    @Override
    public Query<T> query() {
        // Validate against the mapping even when the store has no rows to inspect.
        return new QueryImpl<>(this) {
            @Override
            protected Class<?> entityType() {
                return type;
            }

            @Override
            public Query<T> where(String column) {
                if (column == null || columnToFieldName.containsValue(column)) {
                    return super.where(column);
                }
                String key = column.toLowerCase(Locale.ROOT);
                for (Field field : ReflectionUtil.getFields(type)) {
                    Column mapping = field.getAnnotation(Column.class);
                    if (mapping != null && mapping.value().toLowerCase(Locale.ROOT).equals(key)) {
                        return super.where(mapping.value());
                    }
                }
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Unknown column '" + column + "' for entity " + type.getName());
            }
        };
    }

    @Override
    public List<T> getAll() {
        return getAll(WhereCondition.empty());
    }

    /**
     * Fires {@code onLoad()} once per entity actually returned to the caller. Delegates the
     * matching logic to {@link #getAllRaw}, which {@link #exist(WhereCondition...)} and
     * {@link #page} also call directly -- {@code exist} because a boolean check should not fire
     * a load hook, and {@code page} because firing on every matched row (rather than only the
     * page's slice) would fire {@code onLoad()} for entities the caller never actually receives.
     */
    @Override
    public List<T> getAll(WhereCondition... whereConditions) {
        return loadAll(getAllRaw(Integer.MAX_VALUE, whereConditions));
    }

    // Validation can fail before the read or write reaches its usual deadline check.
    private void checkTransactionDeadline() {
        JsonTransaction transaction = transactionManager().currentTransaction();
        if (transaction != null) {
            transaction.checkDeadline(this);
        }
    }

    /** Validate query and delete values before any table read or lock wait. */
    private void validateQueryValue(WhereCondition condition) {
        ConditionValues.requireComparable(condition, type.getName());
        requireNoPlayer(condition);
        if (!(condition.getValue() instanceof Serializable)) {
            throw new DataAccessException(ErrorCode.DATA_QUERY_FAILED, "Query value is not serializable");
        }
    }

    private void requireNoPlayer(WhereCondition condition) {
        String path = resolveColumn(condition.getColumn());
        Field field = path == null ? null : ReflectionUtil.getField(type, path);
        if (isIdPath(path)) {
            ConditionValues.requireNoPlayer(type, path, field, condition.getValue());
        } else {
            ConditionValues.requireConvertible(type, path, field, condition.getValue());
        }
    }

    private List<Map.Entry<Object, T>> getAllRaw(int limit, WhereCondition... whereConditions) {
        checkTransactionDeadline();
        // An empty condition means "apply no filter" -- strip it out up front so it can't cause
        // a mid-loop return of the full set if it shows up in a later position.
        List<WhereCondition> effective = new ArrayList<>();
        for (WhereCondition condition : whereConditions) {
            if (!condition.isEmpty()) {
                validateQueryValue(condition);
                effective.add(condition);
            }
        }
        if (effective.isEmpty()) {
            // Conditions were passed but all are empty (including the single empty condition
            // getAll() itself passes): return the full set. Nothing passed at all: keep the
            // historical behavior of returning an empty set -- page() and exist() both rely on it.
            if (whereConditions.length == 0) {
                return List.of();
            }
            // A row that this class cannot read does not count.
            var rows = seen(readVisible(tx -> mergedEntries(tx).limit(table.shared ? Integer.MAX_VALUE : limit).toList()));
            return rows.size() > limit ? rows.subList(0, limit) : rows;
        }
        return matchingEntries(effective, limit);
    }

    private List<Map.Entry<Object, T>> matchingEntries(List<WhereCondition> conditions, int limit) {
        List<String> values = new ArrayList<>(conditions.size());
        String id = null;
        for (WhereCondition condition : conditions) {
            String text = conditionText(condition);
            values.add(text);
            if (condition.getComparison() == Comparison.EQUAL && "id".equals(resolveColumn(condition.getColumn()))) {
                id = text;
            }
        }

        Predicate<Map.Entry<Object, T>> matchesAll = entry -> {
            JsonObject fields = queryFields(entry.getKey(), entry.getValue());
            for (int i = 0; i < conditions.size(); i++) {
                if (!matches(fields, conditions.get(i), values.get(i))) {
                    return false;
                }
            }
            return true;
        };
        if (id != null) {
            String key = id;
            T row = view(key, current(key));
            if (row == null || limit == 0) {
                return List.of();
            }
            Map.Entry<Object, T> entry = Map.entry(key, row);
            return conditions.size() == 1 || matchesAll.test(entry) ? List.of(entry) : List.of();
        }
        return readVisible(Scan::new).collect(limit, matchesAll);
    }

    @Override
    public List<T> getLike(String column, String value, LikeType likeType) {
        List<Map.Entry<Object, T>> res = new ArrayList<>();
        for (Map.Entry<Object, T> entry : seen(readVisible(tx -> mergedEntries(tx).toList()))) {
            T each = entry.getValue();
            JsonObject fields = queryFields(entry.getKey(), each);
            String byPath = Objects.toString(queryValue(fields, column), null);
            if (byPath == null) {
                continue;
            }
            switch (likeType) {
                case END:
                    if (byPath.endsWith(value)) {
                        res.add(entry);
                    }
                    break;
                case START:
                    if (byPath.startsWith(value)) {
                        res.add(entry);
                    }
                    break;
                case CONTAINS:
                    if (byPath.contains(value)) {
                        res.add(entry);
                    }
                    break;
                default:
                    break;
            }
        }
        return loadAll(res);
    }

    @Override
    public List<T> page(int page, int size, WhereCondition... whereConditions) {
        // getAllRaw, not getAll: firing onLoad() on every matched row here (rather than only
        // the slice actually returned below) would fire the hook for entities outside the
        // requested page -- mirrors AbstractRelationalDataOperator's LIMIT/OFFSET behavior,
        // which only ever materializes the page it returns.
        int start = (page - 1) * size;
        int end = page * size;
        int limit = start >= 0 && end >= start ? end : Integer.MAX_VALUE;
        List<Map.Entry<Object, T>> all = getAllRaw(limit, whereConditions);
        if (start > all.size()) {
            return new ArrayList<>();
        }
        if (end > all.size()) {
            end = all.size();
        }
        return loadAll(all.subList(start, end));
    }

    /**
     * {@inheritDoc}
     * <p>
     * The ids are listed once, when the call starts, and each batch then copies the current rows.
     * Rows inserted later are not visited. Rows deleted before their batch are skipped.
     */
    @Override
    public void forEachBatch(int size, Predicate<? super List<T>> action) {
        if (size < 1) {
            throw new IllegalArgumentException("Batch size must be at least 1: " + size);
        }
        Objects.requireNonNull(action, "action");
        Iterator<Object> keys = readVisible(tx -> mergedEntries(tx).<Object>map(Map.Entry::getKey).toList())
                .stream().sorted(Comparator.comparing(Object::toString)).iterator();
        List<Map.Entry<Object, BaseDataEntity<String>>> batch;
        List<Map.Entry<Object, T>> seen;
        do {
            batch = readVisible(tx -> {
                List<Map.Entry<Object, BaseDataEntity<String>>> rows = new ArrayList<>();
                while (rows.size() < size && keys.hasNext()) {
                    Object key = keys.next();
                    BaseDataEntity<String> row = mergedGet(tx, key);
                    if (row != null) {
                        rows.add(Map.entry(key, row));
                    }
                }
                return rows;
            });
            seen = seen(batch);
            // A batch of rows that this class cannot read is not the end of the table.
        } while (!batch.isEmpty() && (seen.isEmpty() || action.test(loadAll(seen))));
    }

    /**
     * {@inheritDoc}
     * <p>
     * The entity is stored as {@code <id>.json}. An insert of an id no entry has yet refuses, with
     * a {@link DataAccessException} ({@code DATA_ENTITY_INVALID}) naming the id, an id that cannot
     * name a portable file: a Windows device name with or without an extension, a trailing dot or
     * space, {@code .} or {@code ..}, a control character, a path separator, a file name longer than
     * 255 UTF-8 bytes, or a name this server's file system rejects or does not resolve to
     * {@code <table directory>/<id>.json} (on Windows, {@code < > : " | ? *}, including a leading
     * drive prefix such as {@code c:}); see {@code JsonFileNames}. An insert of an id that already has an
     * entry changes nothing and is never refused, so a file whose name these rules would refuse
     * keeps working. A refusal does not mark the transaction rollback-only.
     */
    @Override
    public void insert(T obj) {
        write(transaction -> insertLocked(transaction, obj));
    }

    /**
     * {@inheritDoc}
     * <p>
     * The check and the write run under this table's write lock, so the outcome is always known.
     */
    @Override
    public InsertResult<T> insertIfAbsent(T entity) {
        T existing = write(transaction -> insertLocked(transaction, entity));
        if (existing == null) {
            return InsertResult.ofCreated(entity);
        }
        T row = detach(existing);
        row.onLoad();
        return InsertResult.ofExisting(row);
    }

    /**
     * {@link #insert}'s body, run holding this table's write lock. Returns the entry that already
     * has the id, in which case nothing was stored, or {@code null}.
     */
    private T insertLocked(JsonTransaction transaction, T obj) {
        // The relational backend auto-fills a UUID when id is empty
        // (AbstractRelationalDataOperator.insert), so modules never set the id themselves --
        // across every Module combined, setId is called 0 times. The JSON side used to skip
        // this, letting null go straight into the ConcurrentHashMap as a key, so the exact same
        // module code would NPE the moment datasource.type switched to json. Filling it in here
        // restores "who generates the id" as a framework guarantee rather than something that
        // depends on the backend. See issue #275.
        if (obj.getId() == null) {
            obj.setId(UUID.randomUUID().toString());
        }
        // Fires before the cache is touched, mirroring AbstractRelationalDataOperator.insert:
        // whatever onCreate() writes (e.g. AuditableDataEntity's createdAt/createdBy) is exactly
        // what ends up cached (and, on flush(), persisted). A detached copy is cached, not obj
        // itself, so a later change to obj does not reach the store without update() -- the
        // same as on the relational backends (#522).
        obj.onCreate();
        T stored = storableCopy(obj);
        Object key = obj.getId();
        requireStorableKey(key);
        requireWritableFile(key);
        // Put-if-absent against what the caller sees (inside a transaction, a key it has staged a
        // delete for is free again, so a delete followed by an insert of the same id stages the
        // new entry). This table's write lock is held, so no other writer can create or remove
        // the key between this check and the put below. Only a key this insert creates must meet
        // the file name rules; an existing one keeps its file.
        BaseDataEntity<String> row = current(key);
        T existing = view(key, row);
        if (existing != null) {
            return existing;
        }
        if (row != null) {
            throw unreadable(key, ": another version of this module, or another entity class of the same table, stored"
                    + " it. The file is not damaged. Do not change or move it.");
        }
        requireCreatableKey(key);
        requireUnique(key, stored);
        table.keepText(stored);
        if (transaction != null) {
            transaction.overlayForWrite(this).put(key, stored);
            return null;
        }
        return publishPlainWrite(() -> {
            table.rows.put(key, stored);
            markDirty(key);
            return null;
        });
    }

    /**
     * Deletes by predicate, without loading matched entries into entities first. Consequently
     * this overload does <strong>not</strong> fire {@code onDelete()} -- there is no entity to
     * fire it on without fabricating one, and this class does not fabricate entities to satisfy
     * a hook. {@link #delById(Object)} fetches the entity first and does fire {@code onDelete()}
     * on it, as does {@code AbstractRelationalDataOperator}.
     * <p>
     * A {@code null} or zero-length {@code whereConditions} is refused with a {@link
     * DataAccessException}, matching {@code AbstractRelationalDataOperator.del()}'s guard and the
     * contract {@link com.ultikits.ultitools.interfaces.DataOperator#del}'s interface javadoc
     * promises (CR-02, 02-13). The refusal runs before anything is read or staged, so a refused
     * call inside a transaction stages nothing.
     * <p>
     * Inside a transaction, every entry the transaction sees that matches is staged as a delete;
     * outside one, the matches are removed in one step under the visibility write side. Either
     * way the matches are found while holding this table's write lock.
     */
    @Override
    public void del(WhereCondition... whereConditions) {
        checkTransactionDeadline();
        // Deliberately does NOT mirror getAll's empty-condition handling: on the query side,
        // "empty conditions = no filter = return everything" is a reasonable convention; carried
        // over to the delete side it becomes "delete the entire table", which is precisely the
        // silent-full-wipe defect class this milestone exists to remove -- refuse both shapes
        // before anything is read or staged (a zero-length array previously made the loop body below
        // never run, so the call returned normally having deleted nothing; a null array threw a
        // raw NullPointerException from the enhanced-for loop, not the DataAccessException the
        // interface promises).
        if (whereConditions == null || whereConditions.length == 0) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Refusing to delete every entry of JSON store '" + type.getSimpleName() + "' with no "
                            + "WhereCondition. Pass an explicit condition, or use a dedicated full-table "
                            + "operation if one genuinely exists.");
        }
        for (WhereCondition condition : whereConditions) {
            if (condition.isEmpty()) {
                // As the relational backends do, an empty condition is not "delete everything".
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Refusing to delete from JSON store '" + type.getSimpleName() + "' with an empty "
                                + "WhereCondition. Pass an explicit condition.");
            }
            validateQueryValue(condition);
        }
        write(transaction -> {
            delLocked(transaction, whereConditions);
            return null;
        });
    }

    /** {@link #del(WhereCondition...)}'s body after the refusal, run holding this table's write lock. */
    private void delLocked(JsonTransaction transaction, WhereCondition... whereConditions) {
        List<Map.Entry<Object, T>> results = matchingEntries(Arrays.asList(whereConditions), Integer.MAX_VALUE);
        if (results.isEmpty()) {
            return;
        }
        if (transaction != null) {
            JsonTransaction.Overlay<BaseDataEntity<String>> overlay = transaction.overlayForWrite(this);
            for (Map.Entry<Object, T> each : results) {
                overlay.delete(each.getKey());
            }
            return;
        }
        publishPlainWrite(() -> {
            for (Map.Entry<Object, T> each : results) {
                // By key: the row can be an instance of another class. The table lock keeps other writers out.
                if (table.rows.remove(each.getKey()) != null) {
                    markDirty(each.getKey());
                }
            }
            return null;
        });
    }

    /**
     * Deletes by id, fetching the entity first so {@code onDelete()} can fire on it -- unlike
     * {@link #del(WhereCondition...)}, which deletes by predicate without materializing entries
     * and therefore does not fire the hook. If no entry matches {@code id}, nothing fires. Reads
     * the stored entry directly (not {@link #getById}) so this does not also fire
     * {@code onLoad()} -- deleting is not loading.
     * <p>
     * {@code onDelete()} fires on a detached copy of the entry being deleted (inside a
     * transaction, of the entry as that transaction sees it), so the hook sees every persisted
     * field and nothing it changes on the entity reaches a committed value -- not even through a
     * delete that is then rolled back.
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
     * {@link #delById(Object)}, returning how many cache entries it removed (#521), so
     * {@code Query#delete()} can return rows removed instead of rows matched.
     *
     * @param key the entry id
     * @return {@code 1} if an entry with this id was removed, {@code 0} if there was none
     */
    @Override
    public int deleteByIdCounted(Object key) {
        checkDeadlineBeforeValidation();
        requireId(key, "delete");
        String id = key.toString();
        return write(transaction -> {
            T entity = view(id, current(id));
            if (entity == null) {
                return 0;
            }
            detach(entity).onDelete();
            if (transaction == null) {
                return publishPlainWrite(() -> {
                    if (table.rows.remove(id) == null) {
                        return 0;
                    }
                    markDirty(id);
                    return 1;
                });
            }
            transaction.overlayForWrite(this).delete(id);
            return 1;
        });
    }

    @Override
    public void update(String column, Object value, Object key) {
        updateCounted(column, value, key);
    }

    @Override
    public int updateCounted(String column, Object value, Object key) {
        checkDeadlineBeforeValidation();
        requireId(key, "update");
        String id = key.toString();
        String path = resolveColumn(column);
        if (isIdPath(path)) {
            throw primaryKeyUpdate();
        }
        Field mapped = path == null ? null : ReflectionUtil.getField(type, path);
        if (ConditionValues.isUnstorable(value, mapped == null ? null : mapped.getType())) {
            throw ConditionValues.notFinite(path, id, tableName());
        }
        ConditionValues.requireConvertible(type, path, mapped, value);
        if (value != null && !Serializable.class.isAssignableFrom(value.getClass())) {
            // GATE-05 group two (08-21): routed to the typed data-access hierarchy. Unlike the
            // two WhereCondition checks above, this validates the value being written by
            // update(column, value, id) -- a persistence failure, not a query-condition one.
            throw new DataAccessException(ErrorCode.DATA_PERSISTENCE_FAILED, "Query value is not serializable");
        }
        return write(transaction -> {
            BaseDataEntity<String> stored = current(id);
            T obj = view(id, stored);
            if (obj == null) {
                warnNoEntry(id);
                return 0;
            }
            if (value == null && mapped != null && mapped.getType().isPrimitive()) {
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Cannot set JSON column '" + column + "' to null");
            }
            // A Map<String, Object> round trip would round unrelated long values through Double.
            JsonObject row = TREES.toJsonTree(obj).getAsJsonObject();
            String member;
            if (mapped == null) {
                member = path == null ? "" : path.split("\\.", 2)[0];
                putColumn(row, path, columnValue(path, value));
            } else {
                member = EntityJsonReader.jsonName(mapped);
                row.add(member, TREES.toJsonTree(columnValue(path, value)));
            }
            T updated = value == null ? entityReader.read(STORED, row) : readUpdate(row, path, id, value);
            // A custom getId() can derive the key from another mapped field.
            if (!Objects.equals(obj.getId(), updated.getId())) {
                throw primaryKeyUpdate();
            }
            // Reading the new value into its field can still overflow, for example at a nested path.
            finiteTree(updated);
            store(id, updated, stored, obj, member);
            return 1;
        });
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // Conversion errors can contain the given value.
    private T readUpdate(JsonObject row, String path, String id, Object value) {
        try {
            T updated = entityReader.read(STORED, row);
            if (entityReader.unknownNames(row, updated).isEmpty()) {
                return updated;
            }
        } catch (RuntimeException invalid) {
            // Same refusal as an unknown name.
        }
        throw ConditionValues.unwritable(path, id, tableName(), value);
    }

    private static boolean isIdPath(String path) {
        return "id".equalsIgnoreCase(path) || (path != null && path.startsWith("id."));
    }

    private static DataAccessException primaryKeyUpdate() {
        return new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                "Cannot update the primary key 'id'."
                        + " Choose an unused ID, insert the new row and confirm the insert succeeded."
                        + " Only then delete the old one. JSON silently ignores duplicate IDs.");
    }

    private static void putColumn(JsonObject row, String path, Object value) {
        if (path == null || path.isEmpty()) {
            return;
        }
        String[] keys = path.split("\\.");
        JsonObject parent = row;
        for (int i = 0; i < keys.length - 1; i++) {
            String key = keys[i];
            if (!parent.has(key) || !parent.get(key).isJsonObject()) {
                parent.add(key, new JsonObject());
            }
            parent = parent.getAsJsonObject(key);
        }
        parent.add(keys[keys.length - 1], TREES.toJsonTree(value));
    }

    @Override
    public void update(T obj) {
        updateEntry(obj);
    }

    /**
     * {@inheritDoc}
     * <p>
     * Returns the number of entries replaced, decided while holding this table's write lock.
     */
    @Override
    public int updateCounted(T entity) {
        return updateEntry(entity);
    }

    /**
     * {@link #update(BaseDataEntity)}, returning how many entries it changed: an id no entry has
     * writes nothing and logs one WARNING, where it used to throw a raw
     * {@code NullPointerException} (#558).
     */
    private int updateEntry(T obj) {
        checkDeadlineBeforeValidation();
        Object id = obj.getId();
        requireId(id, "update");
        // onUpdate() fires on the caller's obj before its fields are copied, exactly as
        // AbstractRelationalDataOperator.update(T) fires it before the statement that writes
        // them: whatever the hook writes (e.g. AuditableDataEntity's updatedAt/updatedBy) is both
        // what persists and what the caller's instance shows afterwards, on every backend. It
        // runs before the table lock is requested, as the hook runs before the statement waits
        // for a row lock there.
        obj.onUpdate();
        return write(transaction -> {
            BaseDataEntity<String> stored = readVisible(current -> mergedFind(current, id));
            T old = view(id.toString(), stored);
            // Copied onto a detached copy of the visible entry, which then replaces it in one
            // step: committed values are never changed in place, because readers collect
            // references under the visibility read side and detach them after releasing it.
            // Callers always pass a detached instance since #522 (no read hands out the stored
            // one), and BeanCopyUtil copies every primitive field since #520.
            if (old == null) {
                storableCopy(obj);
                warnNoEntry(id);
                return 0;
            }
            replaceEntry(id, stored, old, obj);
            return 1;
        });
    }

    /**
     * Logs one WARNING for an update by a non-null id that matches no entry (#558, maintainer
     * decision 2026-09-29), naming the store by its {@code @Table} value -- the directory it is
     * kept in -- as the relational backends name the table.
     */
    private void warnNoEntry(Object id) {
        LOGGER.warning("Update of table '" + tableName() + "' matched no entry with id '" + id
                + "'; nothing was written.");
    }

    /**
     * Replaces {@code stored} with a copy carrying every field of {@code source} except
     * {@code id}, in one step -- staged in the calling thread's transaction, or put into the
     * committed entries under the visibility write side -- so a concurrent read never sees a
     * half-copied entry. Shared by {@link #update(BaseDataEntity)} and {@link #updateIf}.
     * <p>
     * {@link BeanCopyUtil} copies field references, so the merged copy still shares the caller's
     * List, Map and other mutable field values; a detached copy of it is what gets stored, so no
     * object reachable from the caller's entity is reachable from a committed or staged value
     * (C11). A change the caller makes to its entity afterwards changes nothing stored.
     */
    private void replaceEntry(Object id, BaseDataEntity<String> previous, T stored, T source) {
        requireMatchingId(id, stored.getId());
        T merged = entityReader.read(GSON, TREES.toJsonTree(stored).getAsJsonObject());
        BeanCopyUtil.copyProperties(source, merged, "id");
        T updated = storableCopy(merged);
        store(id, updated, previous, stored, null);
    }

    /**
     * {@inheritDoc}
     * <p>
     * The entry the caller sees -- inside a transaction, the transaction's staged version of it --
     * is checked against {@code expected} with the same matching {@link #getAll(WhereCondition...)}
     * uses, and replaced, while this table's write lock is held, so no other write -- a plain write
     * or another transaction's -- can come between the check and the write. Inside a transaction
     * the lock is held until the transaction ends, so a second transaction's {@code updateIf} on
     * the same table is checked only after the first has committed or rolled back: of two calls
     * expecting the same value, at most one succeeds. A JSON store belongs to one server; nothing
     * here coordinates two servers.
     * <p>
     * A {@code null} expected value under the default {@link Comparison#EQUAL} is satisfied by an
     * entry whose field is absent or JSON null, and by no present value (#640). This meaning belongs
     * to this method alone: {@link #getAll(WhereCondition...)} and {@link #del(WhereCondition...)}
     * are unchanged.
     */
    @Override
    public boolean updateIf(T entity, WhereCondition... expected) {
        checkDeadlineBeforeValidation();
        Object id = entity.getId();
        requireId(id, "update");
        List<WhereCondition> conditions = evaluableConditions(expected);
        boolean written = write(transaction -> updateIfLocked(entity, id, conditions));
        if (!written) {
            // The other backends refuse the number before they compare the row.
            storableCopy(entity);
        }
        return written;
    }

    /** {@link #updateIf}'s check and write, run holding this table's write lock. */
    private boolean updateIfLocked(T entity, Object id, List<WhereCondition> conditions) {
        // The hook can write this same row, invalidating the expected values.
        entity.onUpdate();
        BaseDataEntity<String> row = readVisible(current -> mergedFind(current, id));
        T stored = view(id.toString(), row);
        if (stored == null) {
            return false;
        }
        JsonObject fields = queryFields(id, stored);
        for (WhereCondition condition : conditions) {
            if (condition.getValue() == null) {
                // IS NULL (#640): absent and explicit null both satisfy this condition.
                if (queryValue(fields, condition.getColumn()) != null) {
                    return false;
                }
            } else if (!matches(fields, condition, conditionText(condition))) {
                return false;
            }
        }
        replaceEntry(id, row, stored, entity);
        return true;
    }

    /**
     * {@inheritDoc}
     * <p>
     * A stored entry is never changed in place, so the row is unchanged exactly while the operator
     * still holds the instance that was read.
     */
    @Override
    public ModifyResult modify(Object id, Predicate<? super T> change) {
        Objects.requireNonNull(change, "change");
        checkDeadlineBeforeValidation();
        requireId(id, "modify");
        String key = id.toString();
        return ModifyAttempts.run(transactionManager().currentTransaction() != null, () -> {
            BaseDataEntity<String> row = current(key);
            T read = view(key, row);
            if (read == null) {
                return ModifyResult.MISSING;
            }
            T entity = detach(read);
            entity.onLoad();
            if (!change.test(entity)) {
                return ModifyResult.UNCHANGED;
            }
            entity.onUpdate();
            return write(transaction -> replaceIfSame(key, row, read, entity))
                    ? ModifyResult.WRITTEN : ModifyResult.CONTENDED;
        });
    }

    /** {@link #modify}'s check and write, run holding this table's write lock. */
    @SuppressWarnings("PMD.CompareObjectsWithEquals") // Identity: any other write replaces the instance.
    private boolean replaceIfSame(String key, BaseDataEntity<String> row, T read, T entity) {
        if (current(key) != row) {
            return false;
        }
        replaceEntry(key, row, read, entity);
        return true;
    }

    /**
     * The non-empty conditions of an {@link #updateIf} call, each checked before anything is
     * read: a {@code null} condition, a column the entity does not map with {@code @Column}, a
     * {@code null} value under any comparison other than {@link Comparison#EQUAL} (under EQUAL it
     * means "absent or JSON null", #640), and a non-serialisable value are refused with a
     * {@link DataAccessException}, as the relational operators refuse them. {@link #getAll(WhereCondition...)} would simply match
     * nothing for an unknown column, but a conditional write that can never apply would make the
     * caller's re-read-and-retry loop spin forever.
     */
    private List<WhereCondition> evaluableConditions(WhereCondition... expected) {
        List<WhereCondition> conditions = new ArrayList<>();
        if (expected == null) {
            return conditions;
        }
        for (WhereCondition condition : expected) {
            if (condition == null) {
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "updateIf was given a null condition for JSON store '" + type.getName() + "'.");
            }
            if (condition.isEmpty()) {
                continue;
            }
            String column = condition.getColumn();
            if (column == null || !columnToFieldName.containsKey(column.toLowerCase(Locale.ROOT))) {
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Unknown column '" + column + "' for entity " + type.getName()
                                + " -- it is not among the entity's @Column mappings.");
            }
            if (condition.getValue() == null) {
                if (condition.getComparison() != Comparison.EQUAL) {
                    throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                            "updateIf can compare column '" + column + "' with a null value only under "
                                    + "EQUAL (absent or JSON null); " + condition.getComparison()
                                    + " has no null meaning.");
                }
                conditions.add(condition);
                continue;
            }
            ConditionValues.requireFinite(condition, type.getName());
            requireNoPlayer(condition);
            if (!Serializable.class.isAssignableFrom(condition.getValue().getClass())) {
                throw new DataAccessException(ErrorCode.DATA_QUERY_FAILED, "Query value is not serializable");
            }
            conditions.add(condition);
        }
        return conditions;
    }

    private JsonObject queryFields(Object key, T row) {
        JsonObject fields = TREES.toJsonTree(row).getAsJsonObject();
        // A derived getId() can leave the inherited field unset. Match the key used by getById.
        fields.addProperty("id", key.toString());
        return fields;
    }

    private Object queryValue(JsonObject fields, String column) {
        String path = resolveColumn(column);
        if (path == null || path.isEmpty()) {
            return null;
        }
        JsonElement value = fields;
        if (path.indexOf('.') < 0) {
            value = fields.get(path);
        } else {
            // Keep JsonPathUtil's object-only traversal and treatment of trailing dots.
            for (String key : path.split("\\.")) {
                if (!(value instanceof JsonObject object)) {
                    return null;
                }
                value = object.get(key);
            }
        }
        if (value instanceof JsonPrimitive primitive && primitive.isString()) {
            return primitive.getAsString();
        }
        return QUERY_VALUES.fromJson(value, Object.class);
    }

    /**
     * Whether one serialised entry satisfies one condition -- the single matching rule shared by
     * {@link #getAll(WhereCondition...)}, {@link #del(WhereCondition...)} and {@link #updateIf}.
     * An entry that lacks the condition's column never matches. {@code valueText} is the
     * condition's value converted to text, once per condition rather than once per entry; each
     * caller has already checked that the value is serialisable.
     */
    private boolean matches(JsonObject fields, WhereCondition condition, String valueText) {
        Object byPath = queryValue(fields, condition.getColumn());
        return byPath != null && conditionCal(byPath, valueText, condition);
    }

    /**
     * {@inheritDoc}
     * <p>
     * Runs a checkpoint of this operator's identity ({@link JsonIdentity#checkpoint()}): every
     * entry changed since the last checkpoint, of every table of the plugin, is written through one
     * checkpoint record, so a crash during the flush leaves either the state before it or the
     * state it captured, never a half-written table and never an older value. Entries that did not
     * change are not rewritten. Waits for a checkpoint of the same plugin already running, and for
     * a commit that is between its record and its apply; takes no table lock. Never writes staged
     * data of an open transaction.
     *
     * @throws DataAccessException ({@code DATA_PERSISTENCE_FAILED}) if the data could not be written;
     *         the changed entries stay pending for the next flush
     */
    @Override
    public void flush() {
        transactionManager.journalIdentity().checkpoint();
    }

    /** Only journaled deletes remove entity files. An absent cache entry can mean a failed read. */
    @Override
    public void gc() {
        // Retained for callers of Cached.gc().
    }

    // ===== Transaction support (staged writes) =====

    /**
     * {@inheritDoc}
     * <p>
     * Runs {@code action} in a transaction of this operator's {@link JsonTransactionManager}:
     * begins one, or joins the one already active on this thread, runs the action, and commits.
     * Writes the action makes through any operator of the same plugin are staged until the
     * outermost commit, invisible to other threads until then, and applied together at that
     * commit, so other threads see all of them at once. Any {@link Throwable} the action throws --
     * an {@link Error} included (#634) -- rolls the transaction back, which discards the staged
     * writes and never touches committed data, and is rethrown as the same instance; a rollback
     * failure is attached to it as suppressed. A commit that throws (a record that cannot be
     * written, or {@code UnexpectedRollbackException} for a transaction marked rollback-only) has
     * already ended the transaction and is not followed by a rollback. Mirrors
     * {@code AbstractRelationalDataOperator#transaction(Callable)}.
     * <p>
     * <b>Isolation (question 11 A of the Phase 20.4 decisions).</b> A transaction this method
     * begins locks each table at its first read or write, the {@code REPEATABLE_READ} behaviour of
     * {@link JsonTransactionManager}: once the action has read a table, no other transaction or
     * plain write can change it until this transaction ends, so a read-modify-write inside the
     * action cannot lose an update. This keeps the guarantee 6.2.5 gave by running each
     * {@code transaction(...)} callback alone per operator. The cost is the same as there: a read
     * inside the action can wait for another transaction that holds the table, at most 5 seconds,
     * after which it fails with a {@link DataAccessException} and the transaction rolls back; a
     * wait that would close a cycle of transactions waiting for each other fails at once. The
     * table lock is requested before the read takes the visibility lock, never while holding it.
     * A call that joins a transaction already active on this thread (a {@code @Transactional}
     * method, or an outer {@code transaction(...)}) keeps that transaction's isolation, as a
     * participating scope does in Spring and as a JDBC transaction keeps the isolation it began
     * with: inside a default {@code @Transactional} method, reads stay at read committed and take
     * no table lock.
     */
    @Override
    public <R> R transaction(Callable<R> action) throws Exception {
        JsonTransactionManager manager = transactionManager();
        boolean outermost = !manager.hasActiveTransaction();
        manager.begin();
        if (outermost) {
            manager.currentTransaction().setLockAtFirstRead(true);
        }
        return complete(manager, action);
    }

    @Override
    public <R> R writeTransaction(Callable<R> action) throws Exception {
        JsonTransactionManager manager = transactionManager();
        manager.beginWrite();
        return complete(manager, action);
    }

    // PMD.AvoidCatchingThrowable: an Error must roll the transaction back too (#634); it is
    // rethrown unchanged, never swallowed.
    @SuppressWarnings("PMD.AvoidCatchingThrowable")
    private static <R> R complete(JsonTransactionManager manager, Callable<R> action) throws Exception {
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
            // GATE-05 group two (08-21): routed to the typed data-access hierarchy. Structurally
            // unreachable via this Runnable overload today -- Runnable.run() declares no checked
            // exception, so nothing this method's own Callable<Void> wrapper can throw reaches
            // here except a RuntimeException, already caught above. This catch exists only to
            // satisfy transaction(Callable<R>)'s declared "throws Exception"; kept typed for
            // defense in depth against a future caller that does route a checked exception
            // through it.
            throw new DataAccessException(ErrorCode.TRANSACTION_FAILED, "Transaction failed", e);
        }
    }

    /**
     * {@inheritDoc}
     * <p>
     * Atomic: runs as one transaction (joining the one active on this thread, if any), so a
     * failure part-way stores none of the entities. The batch goes through
     * {@link #transaction(Runnable)}, so a batch transaction it begins locks a table at its first
     * read; every insert takes the table's lock before its own read, so this changes nothing here.
     */
    @Override
    public void insertAll(List<T> entities) {
        transaction(() -> {
            for (T entity : entities) {
                insert(entity);
            }
        });
    }

    /**
     * {@inheritDoc}
     * <p>
     * Atomic: runs as one transaction (joining the one active on this thread, if any), so a
     * failure part-way changes none of the entries. The batch goes through
     * {@link #transaction(Callable)}, so a batch transaction it begins locks a table at its first
     * read; every update takes the table's lock before its own read, so this changes nothing here.
     */
    @Override
    public void updateAll(List<T> entities) throws IllegalAccessException {
        checkDeadlineBeforeValidation();
        // Checked before the batch starts, so a refused batch changes nothing.
        for (T entity : entities) {
            requireId(entity.getId(), "update");
        }
        try {
            transaction((Callable<Void>) () -> {
                for (T entity : entities) {
                    update(entity);
                }
                return null;
            });
        } catch (IllegalAccessException e) {
            throw e;
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // GATE-05 group two (08-21): routed to the typed data-access hierarchy. Structurally
            // unreachable today for the same reason as transaction(Runnable)'s identical catch
            // above -- update(T) declares no checked exception the loop body could propagate
            // here -- kept typed for defense in depth.
            throw new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "Batch update failed", e);
        }
    }

    private boolean conditionCal(Object data, String value, WhereCondition condition) {
        String stored = comparisonText(data);
        
        switch (condition.getComparison()) {
            case EQUAL:
                // First try string equality
                if (stored.equals(value)) {
                    return true;
                }
                // Gson preserves strings and decodes JSON numbers as Number, even for nested paths.
                if (!(data instanceof Number)) {
                    return false;
                }
                try {
                    double dataNum = Double.parseDouble(stored);
                    double valueNum = Double.parseDouble(value);
                    return dataNum == valueNum;
                } catch (NumberFormatException e) {
                    return false;
                }
            case INCLUDE:
                return stored.contains(value);
            case STARTSWITH:
                return stored.startsWith(value);
            case ENDSWITH:
                return stored.endsWith(value);
            case LESS:
            case GREATER:
                boolean less = condition.getComparison() == Comparison.LESS;
                if (data instanceof Number number) {
                    try {
                        double bound = Double.parseDouble(value);
                        return less ? number.doubleValue() < bound : number.doubleValue() > bound;
                    } catch (NumberFormatException ignored) {
                        // Preserve text comparison for a nonnumeric bound.
                    }
                }
                int order = stored.compareTo(value);
                return less ? order < 0 : order > 0;
            default:
                return false;
        }
    }
    
    private String conditionText(WhereCondition condition) {
        String path = resolveColumn(condition.getColumn());
        return "id".equals(path) ? condition.getValue().toString()
                : comparisonText(columnValue(path, condition.getValue()));
    }

    // Gson already writes enum names and UUIDs as strings. Only numeric arguments need
    // the mapped type, once per condition or write, never once per candidate row.
    private Object columnValue(String path, Object value) {
        if (!(value instanceof Number) || path == null) {
            return value;
        }
        Field field = ReflectionUtil.getField(type, path);
        return field != null && field.getType() == String.class
                ? ConditionValues.forStringField(field, value, GSON) : value;
    }

    private String comparisonText(Object value) {
        // Match literal characters, including characters Gson would escape in JSON.
        if (value instanceof String text) {
            return text;
        }
        var json = TREES.toJsonTree(value);
        return json.isJsonPrimitive() ? json.getAsString() : GSON.toJson(json);
    }
}
