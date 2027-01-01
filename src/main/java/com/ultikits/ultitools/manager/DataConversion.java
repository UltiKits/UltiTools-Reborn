package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;

final class DataConversion<O extends BaseDataEntity<String>, N extends BaseDataEntity<String>> implements DataSteps.Step {
    final String id;
    final String table;
    final Class<O> from;
    final Class<N> to;
    private final BiPredicate<O, N> change;
    private final List<Field> fields;
    private boolean allowNoChange;
    private boolean frozen;

    DataConversion(String id, String table, Class<O> from, Class<N> to, BiPredicate<O, N> change) {
        this.id = id;
        this.table = table;
        this.from = from;
        this.to = to;
        this.change = change;
        this.fields = Arrays.stream(ReflectionUtil.getFields(to)).filter(f -> f.isAnnotationPresent(Column.class))
                .filter(f -> !"id".equalsIgnoreCase(f.getAnnotation(Column.class).value())).toList();
    }

    @Override
    public DataSteps.Step mayChangeNothing() {
        if (frozen) {
            throw new IllegalStateException("Data step declaration has ended");
        }
        allowNoChange = true;
        return this;
    }

    boolean matches(String recordedId, String recordedTable) {
        return id.equals(recordedId) && table.equalsIgnoreCase(recordedTable);
    }

    void freeze() {
        frozen = true;
    }

    record Counts(long written, long skipped) { }

    Counts apply(DataOperator<O> source, DataOperator<N> target, long expected, Connection db) {
        long[] counts = new long[2];
        source.forEachBatch(128, batch -> {
            for (O row : batch) {
                try {
                    counts[convert(row, target, db) ? 0 : 1]++;
                } catch (SQLException | RuntimeException failure) {
                    throw new IllegalStateException("Conversion failed for " + table + " id " + row.getId(), failure);
                }
            }
            return true;
        });
        if (counts[0] + counts[1] != expected || (expected > 0 && counts[0] == 0 && !allowNoChange)) {
            throw new IllegalStateException("Expected " + expected + " rows, wrote " + counts[0]
                    + " and skipped " + counts[1] + ". Use mayChangeNothing() only if zero writes are intended.");
        }
        return new Counts(counts[0], counts[1]);
    }

    private boolean convert(O row, DataOperator<N> target, Connection db) throws SQLException {
        String key = Objects.requireNonNull(row.getId());
        N next = Objects.requireNonNull(target.getById(key));
        boolean write = change.test(row, next);
        if (!key.equals(row.getId()) || !key.equals(next.getId())) {
            throw new IllegalStateException("A data step cannot change ids");
        }
        if (!write) {
            return false;
        }
        N original = Objects.requireNonNull(target.getById(key));
        boolean changed = false;
        for (Field field : fields) {
            Object value = ReflectionUtil.getFieldValue(next, field);
            String name = field.getAnnotation(Column.class).value();
            String column = db == null ? name : "`" + name.replace("`", "``") + "`";
            if (!Objects.deepEquals(value, ReflectionUtil.getFieldValue(original, field))
                    || field.getType().isPrimitive() && (target instanceof SimpleJsonDataOperator<?> json
                    ? json.missingForStep(key, field) : storedNull(db, column, key))) {
                if (target.updateCounted(column, value, key) != 1) {
                    throw new IllegalStateException("Expected one update for " + name);
                }
                changed = true;
            }
        }
        if (changed && target instanceof SimpleJsonDataOperator<?> json) {
            // As with a new SQL column, later steps can tell an empty field from one that was never stored.
            for (Field field : fields) {
                if (ReflectionUtil.getFieldValue(next, field) == null && json.absentForStep(key, field)) {
                    target.updateCounted(field.getAnnotation(Column.class).value(), null, key);
                }
            }
        }
        return changed;
    }

    // Primitive defaults (0, false, ...) do not distinguish an actual value from SQL NULL.
    private boolean storedNull(Connection db, String column, String key) throws SQLException {
        // nosemgrep: java_inject_rule-SqlInjection -- DataStepPlan checks the table identifier, convert quotes and escapes the mapped column, and the row id is bound.
        try (var check = db.prepareStatement("SELECT 1 FROM `" + table + "` WHERE id = ? AND " + column + " IS NULL")) {
            check.setString(1, key);
            try (var row = check.executeQuery()) {
                return row.next();
            }
        }
    }
}
