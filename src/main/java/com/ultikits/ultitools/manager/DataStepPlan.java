package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.annotations.Unique;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.utils.ReflectionUtil;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;

final class DataStepPlan implements DataSteps.Steps {
    private final List<DataConversion<?, ?>> steps = new ArrayList<>();
    private final Set<String> ids = new HashSet<>();
    private final Set<Class<?>> sources = new LinkedHashSet<>();
    private final Map<String, Class<?>> tails = new HashMap<>();
    private final DataScope scope;

    private DataStepPlan(DataScope scope) {
        this.scope = scope;
    }

    static List<DataConversion<?, ?>> read(Object entry, DataScope scope) {
        if (!(entry instanceof DataSteps declarations)) {
            return List.of();
        }
        var plan = new DataStepPlan(scope);
        declarations.declare(plan);
        for (Class<?> tail : plan.tails.values()) {
            if (tail.isAnnotationPresent(DataSteps.Previous.class)) {
                throw new IllegalArgumentException("Missing final data step after " + tail.getName());
            }
        }
        plan.steps.forEach(DataConversion::freeze);
        return List.copyOf(plan.steps);
    }

    @Override
    public <O extends BaseDataEntity<String>, N extends BaseDataEntity<String>>
    DataSteps.Step convert(String id, Class<O> from, Class<N> to, BiPredicate<O, N> change) {
        if (!id.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,95}") || !ids.add(id)) {
            throw new IllegalArgumentException("Invalid or repeated data step id: " + id);
        }
        String table = tableOf(from);
        String key = table.toLowerCase(Locale.ROOT);
        if (!table.equals(tableOf(to)) || !from.isAnnotationPresent(DataSteps.Previous.class)
                || tails.getOrDefault(key, from) != from || !sources.add(from) || sources.contains(to)) {
            throw new IllegalArgumentException("Invalid conversion chain at " + id + " for " + table);
        }
        var history = sources.stream().filter(type -> table.equals(type.getAnnotation(Table.class).value()))
                .flatMap(type -> Arrays.stream(ReflectionUtil.getFields(type))).filter(f -> f.isAnnotationPresent(Column.class)).toList();
        var step = new DataConversion<>(id, table, from, to, Objects.requireNonNull(change), history);
        steps.add(step);
        tails.put(key, to);
        return step;
    }

    private String tableOf(Class<?> type) {
        var table = type.getAnnotation(Table.class);
        if (!scope.owns(type) || table == null || type.getAnnotationsByType(Unique.class).length != 0
                || !table.value().matches("[A-Za-z_][A-Za-z_0-9]*")
                || StepRecord.TABLE.equalsIgnoreCase(table.value())) {
            throw new IllegalArgumentException("Expected an owned plain table for data steps: " + type.getName());
        }
        for (var field : ReflectionUtil.getFields(type)) {
            var column = field.getAnnotation(Column.class);
            if (field.isAnnotationPresent(DataSteps.OptionalColumn.class)
                    && (!field.getDeclaringClass().isAnnotationPresent(DataSteps.Previous.class)
                    || !type.isAnnotationPresent(DataSteps.Previous.class) || field.getType().isPrimitive()
                    || column == null || "id".equalsIgnoreCase(column.value()))) {
                throw new IllegalArgumentException("Invalid @OptionalColumn on " + field);
            }
        }
        return table.value();
    }
}
