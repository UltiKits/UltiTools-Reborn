package com.ultikits.ultitools.interfaces.impl.data;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.Query;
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
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // ORM maps private @Column fields to SQL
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
        this.currentColumn = column;
        return this;
    }

    @Override
    public Query<T> and(String column) {
        this.currentColumn = column;
        return this;
    }

    // === Operators ===

    @Override
    public Query<T> eq(Object value) {
        eqConditions.add(WhereCondition.builder()
                .column(currentColumn)
                .value(value)
                .build());
        currentColumn = null;
        return this;
    }

    @Override
    public Query<T> ne(Object value) {
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        final String col = currentColumn;
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            return fieldValue != null && !fieldValue.equals(value);
        });
        currentColumn = null;
        return this;
    }

    @Override
    public Query<T> gt(Object value) {
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        final String col = currentColumn;
        filters.add(entity -> compareField(entity, col, value) > 0);
        currentColumn = null;
        return this;
    }

    @Override
    public Query<T> lt(Object value) {
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        final String col = currentColumn;
        filters.add(entity -> compareField(entity, col, value) < 0);
        currentColumn = null;
        return this;
    }

    @Override
    public Query<T> gte(Object value) {
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        final String col = currentColumn;
        filters.add(entity -> compareField(entity, col, value) >= 0);
        currentColumn = null;
        return this;
    }

    @Override
    public Query<T> lte(Object value) {
        hasNonFiniteOperand |= ConditionValues.isNonFinite(value);
        final String col = currentColumn;
        filters.add(entity -> compareField(entity, col, value) <= 0);
        currentColumn = null;
        return this;
    }

    @Override
    public Query<T> like(String pattern) {
        final String col = currentColumn;
        // Convert SQL LIKE pattern to regex
        final String regex = "(?i)" + pattern
                .replace("%", ".*")
                .replace("_", ".");
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            return fieldValue != null && fieldValue.toString().matches(regex);
        });
        currentColumn = null;
        return this;
    }

    @Override
    public Query<T> in(Collection<?> values) {
        inConditions.add(values);
        final String col = currentColumn;
        filters.add(entity -> {
            Object fieldValue = getFieldValue(entity, col);
            return fieldValue != null && values.contains(fieldValue);
        });
        currentColumn = null;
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
                int cmp = compareField(a, sortCol, getFieldValue(b, sortCol));
                // If a's value equals b's value, cmp = 0; if a > b, cmp > 0
                // But compareField compares entity's field against a raw value
                // We need direct comparison between two entities
                Object va = getFieldValue(a, sortCol);
                Object vb = getFieldValue(b, sortCol);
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
     *         {@link Float} or {@link Double}, or before deletion if a matched row has a {@code null} id
     */
    @Override
    public int delete() {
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
        for (T entity : toDelete) {
            if (entity.getId() == null) {
                throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                        "Query#delete() matched a " + entity.getClass().getName() + " row with a null id, "
                                + "which no delete can address; nothing was deleted.");
            }
        }
        int removed = 0;
        for (T entity : toDelete) {
            removed += deleteOne(entity.getId());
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

    /**
     * Get a field value from an entity by column name.
     * Maps column name (snake_case) to Java field via @Column annotation.
     */
    private Object getFieldValue(T entity, String columnName) {
        for (Field field : ReflectionUtil.getFields(entity.getClass())) {
            Column col = field.getAnnotation(Column.class);
            if (col != null && col.value().equals(columnName)) {
                field.setAccessible(true);
                try {
                    return field.get(entity);
                } catch (IllegalAccessException e) {
                    return null;
                }
            }
            // Also match by field name
            if (field.getName().equals(columnName)) {
                field.setAccessible(true);
                try {
                    return field.get(entity);
                } catch (IllegalAccessException e) {
                    return null;
                }
            }
        }
        // Check for "id" field on parent
        if ("id".equals(columnName)) {
            return entity.getId();
        }
        return null;
    }

    /**
     * Compare an entity's field value against a reference value.
     * Returns negative, zero, or positive.
     */
    @SuppressWarnings("unchecked")
    private int compareField(T entity, String columnName, Object refValue) {
        Object fieldValue = getFieldValue(entity, columnName);
        return compareValues(fieldValue, refValue);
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

    /**
     * Simple functional interface for in-memory filtering (Java 8 compatible).
     */
    @FunctionalInterface
    private interface Predicate<T> {
        boolean test(T entity);
    }
}
