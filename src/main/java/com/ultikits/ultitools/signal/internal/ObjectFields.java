package com.ultikits.ultitools.signal.internal;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Reflective field access used by object-value observation.
 *
 * <p>Field lists are cached per runtime class with {@link ClassValue}, so the cache is released
 * with the class and never pins a module class loader. Fields are made accessible once when the
 * list is built; inherited and hidden fields are both kept, subclass first.
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Field copy needs private/final field access
final class ObjectFields {

    private static final ClassValue<List<Field>> FIELDS = new ClassValue<>() {
        @Override
        protected List<Field> computeValue(Class<?> type) {
            List<Field> fields = new ArrayList<>();
            for (Class<?> current = type; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                for (Field field : current.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
                        continue;
                    }
                    try {
                        field.setAccessible(true);
                    } catch (RuntimeException failure) {
                        throw new IllegalStateException("Cannot access field "
                                + current.getName() + "#" + field.getName()
                                + ". Open the package to the framework.", failure);
                    }
                    fields.add(field);
                }
            }
            return List.copyOf(fields);
        }
    };

    private ObjectFields() {
    }

    static List<Field> instanceFields(Class<?> type) {
        return FIELDS.get(type);
    }

    static void copy(Object source, Object target) {
        for (Field field : instanceFields(source.getClass())) {
            try {
                field.set(target, field.get(source));
            } catch (IllegalAccessException | IllegalArgumentException failure) {
                throw new IllegalStateException("Cannot copy field "
                        + field.getDeclaringClass().getName() + "#" + field.getName()
                        + " from " + source.getClass().getName()
                        + " to " + target.getClass().getName() + ".", failure);
            }
        }
    }

    static Object[] snapshot(Object target) {
        List<Field> fields = instanceFields(target.getClass());
        Object[] values = new Object[fields.size()];
        for (int index = 0; index < fields.size(); index++) {
            Field field = fields.get(index);
            try {
                values[index] = field.get(target);
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException("Cannot read field "
                        + field.getDeclaringClass().getName() + "#" + field.getName()
                        + " of " + target.getClass().getName() + ".", failure);
            }
        }
        return values;
    }

    static boolean same(Object[] first, Object[] second) {
        if (first.length != second.length) {
            return false;
        }
        for (int index = 0; index < first.length; index++) {
            if (!Objects.deepEquals(first[index], second[index])) {
                return false;
            }
        }
        return true;
    }
}
