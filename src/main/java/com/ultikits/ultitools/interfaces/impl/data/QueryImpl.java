package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.function.IntPredicate;
import java.util.regex.Pattern;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.Query;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Default implementation of {@link Query} that wraps a {@link DataOperator}.
 * <p>
 * Equality conditions are delegated to the underlying DataOperator's getAll() method.
 * Non-equality conditions (ne, gt, lt, gte, lte, like, in) are applied as in-memory filters.
 * Ordering, limit, and offset are applied as in-memory post-processing.
 *
 * @param <T> the entity type
 */
public class QueryImpl<T extends BaseDataEntity<String>> implements Query<T> {

    private final DataOperator<T> operator;

    // Equality conditions delegated to DataOperator.getAll()
    private final List<WhereCondition> eqConditions = new ArrayList<>();

    // In-memory filter predicates for non-equality operators
    private final List<Predicate<T>> filters = new ArrayList<>();

    // Reads keep their numeric ordering. Only deletes require finite filter operands.
    private boolean hasNonFiniteOperand;
    private final List<Collection<?>> inConditions = new ArrayList<>();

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
        final String col = takeColumn(value);
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            return fieldValue != null && !fieldValue.equals(value);
        });
        return this;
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
        // Convert SQL LIKE pattern to regex
        final Pattern regex = compileLike(pattern);
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            return fieldValue != null && regex.matcher(fieldValue.toString()).matches();
        });
        return this;
    }

    @Override
    public Query<T> in(Collection<?> values) {
        final String col = takeColumn(values);
        inConditions.add(values);
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            return fieldValue != null && values.contains(fieldValue);
        });
        return this;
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

        // Step 2: Apply in-memory filters
        if (!filters.isEmpty()) {
            Iterator<T> it = results.iterator();
            while (it.hasNext()) {
                T entity = it.next();
                for (Predicate<T> filter : filters) {
                    if (!filter.test(entity)) {
                        it.remove();
                        break;
                    }
                }
            }
        }

        // Step 3: Apply ordering
        if (orderByColumn != null) {
            final String sortCol = orderByColumn;
            results.sort((a, b) -> {
                Object va = getFieldValue(a, sortCol, false);
                Object vb = getFieldValue(b, sortCol, false);
                int result = compareValues(va, vb);
                return orderDesc ? -result : result;
            });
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
        // Optimize: use limit(1) to avoid loading all results
        this.limitCount = (this.limitCount < 0) ? 1 : Math.min(this.limitCount, 1);
        List<T> results = list();
        return results.isEmpty() ? null : results.get(0);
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
        return list().size();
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
        if (hasNonFiniteOperand || inConditions.stream().anyMatch(values ->
                values.stream().anyMatch(ConditionValues::isNonFinite))) {
            throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                    "Query#delete() requires finite comparison values.");
        }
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
        String jsonColumn = operator instanceof SimpleJsonDataOperator<?> && column != null
                ? column.toLowerCase(Locale.ROOT) : null;
        // Fields are subclass-first. Within each class a mapped column beats a Java name.
        Field fallback = null;
        for (Field field : ReflectionUtil.getFields(type)) {
            if (fallback != null && field.getDeclaringClass() != fallback.getDeclaringClass()) {
                return fallback;
            }
            Column mapping = field.getAnnotation(Column.class);
            if (requireMapping && mapping == null) {
                continue;
            }
            boolean matchesColumn = mapping != null && (jsonColumn == null
                    ? mapping.value().equals(column)
                    : mapping.value().toLowerCase(Locale.ROOT).equals(jsonColumn));
            if (matchesColumn) {
                return field;
            }
            if (field.getName().equals(column)) {
                fallback = field;
            }
        }
        if (fallback != null) {
            return fallback;
        }
        throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                "Unknown column '" + column + "' for entity " + type.getName());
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
        final String col = takeColumn(value);
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            // Null has a sort position but does not satisfy a range condition.
            return fieldValue != null && matches.test(compareValues(fieldValue, value));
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

    private static Pattern compileLike(String pattern) {
        StringBuilder regex = new StringBuilder();
        int start = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '%' || c == '_') {
                regex.append(Pattern.quote(pattern.substring(start, i)));
                regex.append(c == '%' ? ".*" : ".");
                start = i + 1;
            }
        }
        regex.append(Pattern.quote(pattern.substring(start)));
        return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    /**
     * Simple functional interface for in-memory filtering (Java 8 compatible).
     */
    @FunctionalInterface
    private interface Predicate<T> {
        boolean test(T entity);
    }
}
