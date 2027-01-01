package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.lang.reflect.Field;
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
    public void mayChangeNothing() {
        if (frozen) {
            throw new IllegalStateException("Data step declaration has ended");
        }
        allowNoChange = true;
    }

    void freeze() {
        frozen = true;
    }

    record Counts(long written, long skipped) { }

    Counts apply(DataOperator<O> source, DataOperator<N> target, long expected) {
        long[] counts = new long[2];
        source.forEachBatch(128, batch -> {
            for (O row : batch) {
                try {
                    counts[convert(row, target) ? 0 : 1]++;
                } catch (RuntimeException failure) {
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

    private boolean convert(O row, DataOperator<N> target) {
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
            if (!Objects.deepEquals(value, ReflectionUtil.getFieldValue(original, field))) {
                String name = field.getAnnotation(Column.class).value();
                if (target.updateCounted(name, value, key) != 1) {
                    throw new IllegalStateException("Expected one update for " + name);
                }
                changed = true;
            }
        }
        return changed;
    }
}
