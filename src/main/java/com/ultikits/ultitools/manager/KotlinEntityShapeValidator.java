package com.ultikits.ultitools.manager;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.utils.KotlinDetector;
import com.ultikits.ultitools.utils.ReflectionUtil;

/**
 * Validates the shape of Kotlin {@code @Table} entities when they are registered.
 * <p>
 * The relational and JSON stores materialise a row by letting Gson allocate the entity, then
 * copy field values onto a detached instance. Two Kotlin idioms that look natural in source are
 * not persistable through those paths, and both failed silently rather than loudly before this
 * check existed:
 * <ul>
 *   <li>a {@code val} property compiles to a final field. {@code BeanCopyUtil} deliberately skips
 *       final fields, so an {@code update(...)} would copy nothing and report success;</li>
 *   <li>a primary constructor without defaults means there is no no-arg constructor. Gson then
 *       bypasses the constructor entirely, so property initialisers and Kotlin's non-null checks
 *       never run, and a hand-edited or older file can leave a non-null property null.</li>
 * </ul>
 * A delegated property has no annotated backing field at all, so a {@code @Column} on it is not a
 * representable mapping; the check refuses a {@code $delegate} field defensively even though the
 * Kotlin compiler currently rejects that annotation placement itself.
 * <p>
 * Java entities are not inspected: their shape contract and diagnostics are unchanged. One
 * violation list is collected across every entity so a module with several Kotlin entities learns
 * all of them in one startup message; entities are sorted by name so the message is stable across
 * runs.
 *
 * @author qianmo
 * @since 7.4.0
 */
final class KotlinEntityShapeValidator {

    private KotlinEntityShapeValidator() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Refuses the registration of any Kotlin entity the data layer cannot persist correctly.
     *
     * @param entities the entity classes about to become a {@link DataScope}'s owned entities
     * @throws DataAccessException when at least one Kotlin entity has an unsupported shape
     */
    static void validate(Set<Class<?>> entities) {
        if (entities == null || entities.isEmpty()) {
            return;
        }
        List<String> violations = new ArrayList<>();
        entities.stream()
                .filter(entity -> entity.isAnnotationPresent(Table.class))
                .filter(KotlinDetector::isKotlinClass)
                .sorted(Comparator.comparing(Class::getName))
                .forEach(entity -> {
                    List<String> entityViolations = violationsFor(entity);
                    if (!entityViolations.isEmpty()) {
                        violations.add(entity.getName() + ": " + String.join("; ", entityViolations));
                    }
                });
        if (violations.isEmpty()) {
            return;
        }
        throw new DataAccessException(ErrorCode.DATA_ENTITY_INVALID,
                "Kotlin entities cannot be registered in this shape:\n  - "
                        + String.join("\n  - ", violations)
                        + "\nDeclare entity properties as mutable 'var' properties, give every "
                        + "property a default so Kotlin emits a no-arg constructor (or add a "
                        + "secondary no-arg constructor), and do not use delegated properties.");
    }

    private static List<String> violationsFor(Class<?> entity) {
        List<String> violations = new ArrayList<>();
        if (KotlinDetector.objectInstance(entity) != null) {
            violations.add("it is an 'object' declaration; declare a class with a no-arg "
                    + "constructor instead");
            return violations;
        }
        for (Field field : ReflectionUtil.getFields(entity)) {
            if (KotlinDetector.isDelegateField(field)) {
                violations.add("field '" + field.getName() + "' is a delegated property; the data "
                        + "layer binds plain backing fields, so replace the delegate with a "
                        + "plain 'var'");
                continue;
            }
            if (field.isAnnotationPresent(Column.class) && KotlinDetector.isFinalInstanceField(field)) {
                violations.add("property '" + field.getName() + "' compiles to a final field (a "
                        + "'val'); updates cannot copy it, so writes would be silently dropped - "
                        + "declare it 'var'");
            }
        }
        if (!hasUsableNoArgConstructor(entity)) {
            violations.add("it has no no-arg constructor; Gson bypasses the Kotlin constructor, so "
                    + "default values and non-null checks are lost - give every property a default "
                    + "so Kotlin emits one, or add a secondary no-arg constructor");
        }
        return violations;
    }

    private static boolean hasUsableNoArgConstructor(Class<?> entity) {
        try {
            Constructor<?> constructor = entity.getDeclaredConstructor();
            return !Modifier.isPrivate(constructor.getModifiers());
        } catch (NoSuchMethodException | SecurityException e) {
            return false;
        }
    }
}
