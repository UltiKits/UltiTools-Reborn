package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.IntPredicate;

import org.jetbrains.annotations.ApiStatus;

import com.google.gson.Gson;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.JdbcTransactionManager;
import com.ultikits.ultitools.interfaces.Query;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Default implementation of {@link Query} that wraps a {@link DataOperator}.
 * <p>
 * Equality conditions are delegated to the underlying DataOperator's getAll() method.
 * Non-equality conditions (ne, gt, lt, gte, lte, like, in) are applied as in-memory filters.
 * Ordering and slicing run in memory except for unordered SQL counts and first-row reads
 * with no in-memory filters.
 *
 * @param <T> the entity type
 */
public class QueryImpl<T extends BaseDataEntity<String>> implements Query<T> {

    private static final int DELETE_BATCH_SIZE = 100;
    private final DataOperator<T> operator;

    // A query owns these field references. Discarding the builder releases them, even
    // when a replacement module loads a class with the same name in a new loader.
    private record FieldKey(Class<?> type, String column) {}
    private record ResolvedFields(Field sort, Field filter) {}
    private final Map<FieldKey, ResolvedFields> fields = new HashMap<>();

    // Equality conditions delegated to DataOperator.getAll()
    private final List<WhereCondition> eqConditions = new ArrayList<>();

    // In-memory filter predicates for non-equality operators
    private final List<Predicate<T>> filters = new ArrayList<>();

    // Reads keep their numeric ordering. Only deletes require finite filter operands.
    private boolean hasNonFiniteOperand;
    private final List<Membership> inConditions = new ArrayList<>();
    private Gson enumWriter;

    // Current column being set up (after where/and)
    private String currentColumn;

    // Ordering
    private String orderByColumn;
    private boolean orderDesc;

    // Pagination
    private int limitCount = -1;
    private int offsetStart = 0;

    public QueryImpl(DataOperator<T> operator) {
        this.operator = operator;
    }

    // === Conditions ===

    @Override
    public Query<T> where(String column) {
        requireCompleteCondition();
        if (column == null || column.isBlank()) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID, "Query requires a non-blank column name.");
        }
        if (operator instanceof AbstractRelationalDataOperator<?> relational) {
            resolveField(relational.type, column, true);
        }
        this.currentColumn = column;
        return this;
    }

    @Override
    public Query<T> and(String column) {
        return where(column);
    }

    /** The entity type, so that an operand is checked even when no row is read. {@code null} for a custom operator. */
    @ApiStatus.Internal
    protected Class<?> entityType() {
        return operator instanceof AbstractRelationalDataOperator<?> relational ? relational.type : null;
    }

    private void requireNoPlayer(Class<?> type, String column, Object value) {
        if (type != null && ConditionValues.playerIn(value) != null) {
            ConditionValues.requireNoPlayer(type, column, resolveField(type, column, true), value);
        }
    }

    private void requireCompleteCondition() {
        if (currentColumn != null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Missing comparison for query column '" + currentColumn + "'.");
        }
    }

    private String takeColumn(Object value) {
        if (currentColumn == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Each comparison requires its own where(column) or and(column).");
        }
        if (value == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Cannot compare query column '" + currentColumn + "' with null.");
        }
        String column = currentColumn;
        currentColumn = null;
        return column;
    }

    // === Operators ===

    @Override
    public Query<T> eq(Object value) {
        eqConditions.add(WhereCondition.eq(takeColumn(value), value));
        return this;
    }

    @Override
    public Query<T> ne(Object value) {
        return compare(value, (field, operand) -> !field.equals(operand));
    }

    @Override
    public Query<T> gt(Object value) {
        return range(value, comparison -> comparison > 0);
    }

    @Override
    public Query<T> lt(Object value) {
        return range(value, comparison -> comparison < 0);
    }

    @Override
    public Query<T> gte(Object value) {
        return range(value, comparison -> comparison >= 0);
    }

    @Override
    public Query<T> lte(Object value) {
        return range(value, comparison -> comparison <= 0);
    }

    @Override
    public Query<T> like(String pattern) {
        final String col = takeColumn(pattern);
        final LikePattern compiled = new LikePattern(pattern);
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            return fieldValue != null && compiled.matches(fieldValue.toString());
        });
        return this;
    }

    @Override
    public Query<T> in(Collection<?> values) {
        Membership membership = new Membership(takeColumn(values), values);
        for (Object value : values.toArray()) {
            requireNoPlayer(entityType(), membership.column, value);
        }
        inConditions.add(membership);
        filters.add(membership);
        return this;
    }

    private boolean stringField(T entity, String column) {
        return "id".equalsIgnoreCase(column) || resolveField(entity.getClass(), column, true).getType() == String.class;
    }

    private Object stringOperand(T entity, String column, Object value) {
        if (value == null || value instanceof String) {
            return value;
        }
        if ("id".equalsIgnoreCase(column)) {
            return value.toString();
        }
        if (value instanceof Enum<?> && enumWriter == null) {
            enumWriter = new Gson();
        }
        return ConditionValues.forStringField(resolveField(entity.getClass(), column, true), value, enumWriter);
    }

    private final class Membership implements Predicate<T> {
        private final String column;
        private final Collection<?> values;
        private final Set<String> converted = new HashSet<>();
        private boolean onlyConverted;
        private boolean prepared;
        private boolean checked;

        private Membership(String column, Collection<?> values) {
            this.column = column;
            this.values = values;
        }

        // Rebuild once per execution. A caller may edit the collection between terminals.
        private void reset() {
            converted.clear();
            prepared = false;
            checked = false;
        }

        private void prepare(T entity) {
            onlyConverted = true;
            for (Object value : values.toArray()) {
                Object operand = stringOperand(entity, column, value);
                if (operand instanceof String text && !(value instanceof String)) {
                    converted.add(text);
                } else if (value != null) {
                    onlyConverted = false;
                }
            }
            prepared = true;
        }

        @Override
        public boolean test(T entity) {
            if (!checked) {
                for (Object value : values.toArray()) {
                    requireNoPlayer(entity.getClass(), column, value);
                }
                checked = true;
            }
            Object fieldValue = getFieldValue(entity, column);
            if (fieldValue == null) {
                return false;
            }
            if (fieldValue instanceof String && stringField(entity, column)) {
                if (!prepared) {
                    prepare(entity);
                }
                // A sorted set of numbers, enums or UUIDs cannot be probed with a String.
                return converted.contains(fieldValue) || (!onlyConverted && values.contains(fieldValue));
            }
            return values.contains(fieldValue);
        }
    }

    // === Ordering ===

    @Override
    public Query<T> orderBy(String column) {
        this.orderByColumn = column;
        this.orderDesc = false;
        return this;
    }

    @Override
    public Query<T> orderByDesc(String column) {
        this.orderByColumn = column;
        this.orderDesc = true;
        return this;
    }

    // === Pagination ===

    @Override
    public Query<T> limit(int count) {
        this.limitCount = count;
        return this;
    }

    @Override
    public Query<T> offset(int start) {
        this.offsetStart = start;
        return this;
    }

    // === Terminal Operations ===

    @Override
    public List<T> list() {
        requireCompleteCondition();
        // Step 1: Fetch using equality conditions via DataOperator
        List<T> results;
        if (eqConditions.isEmpty()) {
            results = new ArrayList<>(operator.getAll());
        } else {
            results = new ArrayList<>(operator.getAll(
                    eqConditions.toArray(new WhereCondition[0])));
        }

        // Step 2: ArrayList compacts the surviving rows once, in encounter order.
        if (!filters.isEmpty()) {
            inConditions.forEach(Membership::reset);
            results.removeIf(entity -> {
                for (Predicate<T> filter : filters) {
                    if (!filter.test(entity)) {
                        return true;
                    }
                }
                return false;
            });
        }

        // Step 3: Apply ordering
        if (orderByColumn != null && results.size() > 1) {
            record Keyed<E>(E row, Object key) {}
            List<Keyed<T>> keyed = new ArrayList<>(results.size());
            for (T row : results) {
                keyed.add(new Keyed<>(row, getFieldValue(row, orderByColumn, false)));
            }
            keyed.sort((a, b) -> {
                int result = compareValues(a.key(), b.key());
                return orderDesc ? -result : result;
            });
            results.clear();
            for (Keyed<T> entry : keyed) {
                results.add(entry.row());
            }
        }

        // Step 4: Apply offset
        if (offsetStart > 0 && offsetStart < results.size()) {
            results = new ArrayList<>(results.subList(offsetStart, results.size()));
        } else if (offsetStart >= results.size()) {
            return Collections.emptyList();
        }

        // Step 5: Apply limit
        if (limitCount >= 0 && limitCount < results.size()) {
            results = new ArrayList<>(results.subList(0, limitCount));
        }

        return results;
    }

    @Override
    public T first() {
        // Narrow the builder itself, including for subsequent terminal operations.
        this.limitCount = (this.limitCount < 0) ? 1 : Math.min(this.limitCount, 1);
        AbstractRelationalDataOperator<T> sql = directRead();
        List<T> results = sql == null ? list() : sql.firstMatch(
                eqConditions.toArray(WhereCondition[]::new), Math.max(0, offsetStart), limitCount == 0);
        return results.isEmpty() ? null : results.getFirst();
    }

    @Override
    public boolean exists() {
        requireCompleteCondition();
        if (eqConditions.isEmpty() && filters.isEmpty()) {
            return !operator.getAll().isEmpty();
        }
        if (filters.isEmpty()) {
            return operator.exist(eqConditions.toArray(new WhereCondition[0]));
        }
        return first() != null;
    }

    @Override
    public long count() {
        AbstractRelationalDataOperator<T> sql = directRead();
        if (sql == null) {
            return list().size();
        }
        long total = sql.countMatches(eqConditions.toArray(WhereCondition[]::new));
        long remaining = Math.max(0, total - Math.max(0, offsetStart));
        return limitCount < 0 ? remaining : Math.min(limitCount, remaining);
    }

    private AbstractRelationalDataOperator<T> directRead() {
        requireCompleteCondition();
        // Custom operators and builders may override getAll or list, changing the candidate set.
        if (filters.isEmpty() && orderByColumn == null && getClass() == QueryImpl.class
                && (operator.getClass() == SQLiteDataOperator.class || operator.getClass() == MysqlDataOperator.class)) {
            return (AbstractRelationalDataOperator<T>) operator;
        }
        return null;
    }

    /**
     * Deletes every row this query matches and returns the number of rows the backend actually
     * removed (#521).
     * <p>
     * Before 6.3.0 this returned the number of rows the query <em>matched</em>, and a matched row
     * with a {@code null} id was skipped yet still counted, so the value could report rows removed
     * that were not. Now:
     * <ul>
     *   <li>the count comes from the backend: the framework's operators report each delete's
     *       affected rows through {@link RowCountingDelete}, so a matched row that another writer
     *       removed first is not counted. A third-party operator that does not implement it cannot
     *       report what its {@code delById} removed, so a row is counted only if it existed
     *       immediately before that call and is gone after it; a row another writer removes during
     *       that one call is the only case this can still count;</li>
     *   <li>a matched row with a {@code null} id cannot be addressed by any delete, so it is
     *       refused with a {@link DataAccessException} naming the entity type <em>before</em>
     *       anything is deleted, instead of being skipped silently.</li>
     * </ul>
     *
     * @return the number of rows removed
     * @throws DataAccessException with {@link ErrorCode#DATA_ENTITY_INVALID} before reading any rows
     *         if a comparison value or a current element of {@link #in(Collection)} is a non-finite
     *         {@link Float} or {@link Double}, or if the query lacks a complete filter.
     *         A matched row with a {@code null} id is rejected before deletion.
     */
    @Override
    public int delete() {
        requireCompleteCondition();
        if (eqConditions.isEmpty() && filters.isEmpty()) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Query#delete() requires at least one predicate. To clear a table explicitly, "
                            + "fetch getAll() once and check every id for null before calling delById() for each row. "
                            + "Abort if any id is null. Use a transaction for atomicity.");
        }
        for (WhereCondition condition : eqConditions) {
            ConditionValues.requireFinite(condition, "Query#delete()");
        }
        // Check live collections at deletion time, since callers may change them after in().
        if (hasNonFiniteOperand || inConditions.stream().anyMatch(membership ->
                Arrays.stream(membership.values.toArray()).anyMatch(ConditionValues::isNonFinite))) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Query#delete() requires finite comparison values.");
        }
        // Select and validate once, before opening any automatic write transaction.
        List<String> ids = selectedIds();
        if (operator instanceof AbstractRelationalDataOperator<?> relational
                && relational.queryManager() instanceof JdbcTransactionManager manager
                && !manager.hasActiveTransaction()) {
            return deleteBatches(relational, manager, ids);
        }
        return removeIds(ids);
    }

    @SuppressWarnings("PMD.AvoidCatchingGenericException") // The shared transaction helper accepts Callable.
    private int deleteBatches(AbstractRelationalDataOperator<?> relational, JdbcTransactionManager manager,
                              List<String> ids) {
        int removed = 0;
        try {
            for (int start = 0; start < ids.size(); start += DELETE_BATCH_SIZE) {
                var batch = ids.subList(start, Math.min(start + DELETE_BATCH_SIZE, ids.size()));
                removed += AbstractRelationalDataOperator.inTransaction(manager, () -> {
                    relational.lockDeleteBatch(batch);
                    return removeIds(batch);
                });
            }
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new DataAccessException(ErrorCode.TRANSACTION_FAILED, "Delete batch failed", failure);
        }
        return removed;
    }

    private List<String> selectedIds() {
        List<T> toDelete = list();
        List<String> ids = new ArrayList<>(toDelete.size());
        for (T entity : toDelete) {
            String id = operator instanceof AbstractRelationalDataOperator<?> relational
                    ? relational.rowId(entity) : entity.getId();
            if (id == null) {
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Query#delete() matched a " + entity.getClass().getName() + " row with a null id, "
                                + "which no delete can address; nothing was deleted.");
            }
            ids.add(id);
        }
        return ids;
    }

    private int removeIds(List<String> ids) {
        int removed = 0;
        for (String id : ids) {
            removed += deleteOne(id);
        }
        return removed;
    }

    private int deleteOne(Object id) {
        if (operator instanceof RowCountingDelete) {
            return ((RowCountingDelete) operator).deleteByIdCounted(id);
        }
        WhereCondition byId = WhereCondition.builder().column("id").value(id).build();
        boolean presentBefore = operator.exist(byId);
        operator.delById(id);
        boolean goneAfter = !operator.exist(byId);
        return presentBefore && goneAfter ? 1 : 0;
    }

    // === Internal Helpers ===

    private Field resolveField(Class<?> type, String column, boolean requireMapping) {
        ResolvedFields resolved = fields.computeIfAbsent(new FieldKey(type, column), this::findFields);
        Field field = requireMapping ? resolved.filter() : resolved.sort();
        if (field == null) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Unknown column '" + column + "' for entity " + type.getName());
        }
        return field;
    }

    private ResolvedFields findFields(FieldKey key) {
        Field[] candidates = ReflectionUtil.getFields(key.type());
        Field sort = findField(candidates, key.column(), false);
        // Only ordering can use an unmapped field shadowing a mapped parent field.
        Field filter = sort != null && !sort.isAnnotationPresent(Column.class)
                ? findField(candidates, key.column(), true) : sort;
        return new ResolvedFields(sort, filter);
    }

    private Field findField(Field[] candidates, String column, boolean requireMapping) {
        // Fields are subclass-first. Within each class a mapped column beats a Java name.
        Field fallback = null;
        for (Field field : candidates) {
            if (fallback != null && field.getDeclaringClass() != fallback.getDeclaringClass()) {
                return fallback;
            }
            Column mapping = field.getAnnotation(Column.class);
            if (requireMapping && mapping == null) {
                continue;
            }
            if (mapping != null && matchesColumn(mapping.value(), column)) {
                return field;
            }
            if (field.getName().equals(column)) {
                fallback = field;
            }
        }
        return fallback;
    }

    private boolean matchesColumn(String mapped, String column) {
        if (column == null || !(operator instanceof SimpleJsonDataOperator<?>)) {
            return mapped.equals(column);
        }
        return mapped.toLowerCase(Locale.ROOT).equals(column.toLowerCase(Locale.ROOT));
    }

    private Object getFieldValue(T entity, String columnName) {
        return getFieldValue(entity, columnName, true);
    }

    private Object getFieldValue(T entity, String columnName, boolean requireMapping) {
        // A derived ID may leave the inherited field unset.
        if ("id".equalsIgnoreCase(columnName)) {
            return entity.getId();
        }
        return ReflectionUtil.getFieldValue(entity, resolveField(entity.getClass(), columnName, requireMapping));
    }

    private Query<T> range(Object value, IntPredicate matches) {
        return compare(value, (field, operand) -> matches.test(compareValues(field, operand)));
    }

    private Query<T> compare(Object value, BiPredicate<Object, Object> matches) {
        final String col = takeColumn(value);
        requireNoPlayer(entityType(), col, value);
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        // JSON and custom operators expose the mapped type only through the row. Convert once
        // on the first String field so an enum adapter never runs for a typed enum comparison.
        filters.add(new Predicate<>() {
            private Object text;

            @Override
            public boolean test(T entity) {
                if (entityType() == null) {
                    requireNoPlayer(entity.getClass(), col, value);
                }
                Object field = getFieldValue(entity, col);
                if (field instanceof String && !(value instanceof String) && stringField(entity, col)) {
                    if (text == null) {
                        text = stringOperand(entity, col, value);
                    }
                    return matches.test(field, text);
                }
                return field != null && matches.test(field, value);
            }
        });
        return this;
    }

    /**
     * Compare two values. Handles Comparable types and null safety.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private int compareValues(Object a, Object b) {
        if (a == null && b == null) return 0;
        if (a == null) return -1;
        if (b == null) return 1;

        // Both are Comparable
        if (a instanceof Comparable && b instanceof Comparable) {
            if (a instanceof Number && b instanceof Number) {
                // Same-type JDK wrappers already provide the exact order, including signed zero.
                if (a.getClass() == b.getClass() && (a instanceof Byte || a instanceof Short
                        || a instanceof Integer || a instanceof Long || a instanceof Float || a instanceof Double)) {
                    return ((Comparable) a).compareTo(b);
                }
                Number left = (Number) a;
                Number right = (Number) b;
                BigDecimal exactLeft = exactFiniteValue(left);
                BigDecimal exactRight = exactFiniteValue(right);
                if (exactLeft != null && exactRight != null) {
                    int result = exactLeft.compareTo(exactRight);
                    // Keep Double.compare's existing distinction between negative and positive zero.
                    if (result != 0 || exactLeft.signum() != 0) {
                        return result;
                    }
                }
                // Non-finite values and unsupported Number implementations keep their old ordering.
                return Double.compare(left.doubleValue(), right.doubleValue());
            }
            try {
                return ((Comparable) a).compareTo(b);
            } catch (ClassCastException e) {
                return a.toString().compareTo(b.toString());
            }
        }

        return a.toString().compareTo(b.toString());
    }

    /** The exact mathematical value of a supported finite number, or null for the legacy path. */
    @SuppressWarnings("PMD.AvoidDecimalLiteralsInBigDecimalConstructor") // Binary floating-point precision is intentional.
    private static BigDecimal exactFiniteValue(Number value) {
        if (value instanceof BigDecimal) {
            return (BigDecimal) value;
        }
        if (value instanceof BigInteger) {
            return new BigDecimal((BigInteger) value);
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return BigDecimal.valueOf(value.longValue());
        }
        if (value instanceof Float || value instanceof Double) {
            double binaryValue = value.doubleValue();
            if (!Double.isNaN(binaryValue) && !Double.isInfinite(binaryValue)) {
                // Deliberately retain the binary value, not the rounded decimal rendering of it.
                return new BigDecimal(binaryValue);
            }
        }
        return null;
    }

    /**
     * Simple functional interface for in-memory filtering (Java 8 compatible).
     */
    @FunctionalInterface
    private interface Predicate<T> {
        boolean test(T entity);
    }
}
