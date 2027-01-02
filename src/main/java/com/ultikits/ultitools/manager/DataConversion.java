package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.impl.data.EntityJsonReader;
import com.ultikits.ultitools.interfaces.impl.data.json.SimpleJsonDataOperator;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;

final class DataConversion<O extends BaseDataEntity<String>, N extends BaseDataEntity<String>> implements DataSteps.Step {
    final String id;
    final String table;
    final Class<O> from;
    final Class<N> to;
    private final BiPredicate<O, N> change;
    private final List<Field> fields;
    private final List<Field> history;
    private boolean allowNoChange;
    private boolean frozen;

    DataConversion(String id, String table, Class<O> from, Class<N> to, BiPredicate<O, N> change, List<Field> history) {
        this.id = id;
        this.table = table;
        this.from = from;
        this.to = to;
        this.change = change;
        this.history = history;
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
                    throw new IllegalStateException("Conversion failed for " + table + " id " + row.getId() + ". " + failure.getMessage(), failure);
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
        var json = target instanceof SimpleJsonDataOperator<?> operator ? operator : null;
        Set<Field> renamed = new HashSet<>();
        Map<Field, Field> uncopied = new HashMap<>();
        if (json != null) {
            for (Field field : history) {
                Field earlier = field.getDeclaringClass().isAssignableFrom(from) ? earlierName(json, key, field) : null;
                if (earlier != null) {
                    throw otherName(earlier, field, "keep the stored name with @SerializedName.");
                }
            }
            // Before any write, which can change a member that another mapping reads: two fields can exchange their names.
            for (Field field : fields) {
                Field earlier = earlierName(json, key, field);
                if (earlier != null) {
                    renamed.add(field);
                    if (!json.sameForStep(key, earlier, field)) {
                        uncopied.put(field, earlier);
                    }
                }
            }
            // An older class left a value under the name of the field. Without it, every renamed field starts alike.
            renamed.stream().filter(field -> !json.absentForStep(key, field)).forEach(field -> json.resetForStep(key, field));
        }
        N next = Objects.requireNonNull(target.getById(key));
        boolean write = change.test(row, next);
        if (!key.equals(row.getId()) || !key.equals(next.getId())) {
            throw new IllegalStateException("A data step cannot change ids");
        }
        if (!write && json == null) {
            return false;
        }
        N original = Objects.requireNonNull(target.getById(key));
        for (Field field : fields) {
            // SQL reads such a value through the column. JSON would lose it, and storing the initial one would hide that.
            // A callback that assigned the initial value looks like one that assigned nothing, so only the values decide.
            if (uncopied.containsKey(field) && (!write || same(next, original, field))) {
                // Servers that completed a released step store the value under the new name, so the class must keep it.
                throw otherName(uncopied.get(field), field, "copy the value in the callback, and declare the column in the"
                        + " source class if it does not. Keep the stored name with @SerializedName only before you release the step.");
            }
        }
        boolean changed = false;
        for (Field field : fields) {
            Object value = ReflectionUtil.getFieldValue(write ? next : original, field);
            String name = field.getAnnotation(Column.class).value();
            String column = db == null ? name : "`" + name.replace("`", "``") + "`";
            if (write && (!same(next, original, field) || field.getType().isPrimitive() && (json != null
                    ? json.missingForStep(key, field) : storedNull(db, column, key)))) {
                if (target.updateCounted(column, value, key) != 1) {
                    throw new IllegalStateException("Expected one update for " + name);
                }
                changed = true;
            } else if (json != null) {
                // Like a new SQL column, in skipped rows too, so that a later step finds every field of its source.
                json.completeForStep(key, field);
                changed |= write && renamed.contains(field);
            }
        }
        return changed;
    }

    private static boolean same(Object one, Object other, Field field) {
        return Objects.deepEquals(ReflectionUtil.getFieldValue(one, field), ReflectionUtil.getFieldValue(other, field));
    }

    /**
     * The newest earlier mapping of this column that the row has a member for, if the field does not read its value. Only
     * that mapping has the current value: a member that an older class left under the name of the field is out of date.
     */
    private Field earlierName(SimpleJsonDataOperator<?> json, String key, Field field) {
        String column = field.getAnnotation(Column.class).value();
        for (Field known : history.reversed()) {
            if (column.equalsIgnoreCase(known.getAnnotation(Column.class).value()) && !json.absentForStep(key, known)) {
                return json.currentForStep(key, known, field) ? null : known;
            }
        }
        return null;
    }

    private IllegalStateException otherName(Field earlier, Field field, String advice) {
        return new IllegalStateException("JSON stores column " + table + "." + field.getAnnotation(Column.class).value()
                + " under " + EntityJsonReader.jsonNames(earlier) + ", but " + field.getDeclaringClass().getName()
                + " reads " + EntityJsonReader.jsonNames(field) + ". Authors: " + advice);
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
