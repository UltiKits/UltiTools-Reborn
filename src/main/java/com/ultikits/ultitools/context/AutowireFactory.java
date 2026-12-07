package com.ultikits.ultitools.context;

import com.ultikits.ultitools.annotations.Autowired;
import com.ultikits.ultitools.exceptions.ContainerException;
import com.ultikits.ultitools.exceptions.Diagnostic;
import com.ultikits.ultitools.exceptions.ErrorCode;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.ApiStatus;

/**
 * Simple autowire factory to replace Spring's AutowireCapableBeanFactory.
 */
@SuppressWarnings("PMD.AvoidAccessibilityAlteration") // Autowiring requires reflection
@ApiStatus.Internal
public class AutowireFactory {

    private final SimpleContainer container;

    public AutowireFactory(SimpleContainer container) {
        this.container = container;
    }

    /**
     * Autowire bean dependencies.
     * <p>
     * Fields are injected first, exactly as before, and {@code @Autowired} methods are invoked
     * afterwards, superclass declarations before subclass ones. A method declaration overridden by
     * a subclass without {@code @Autowired} is not injected: the override is the declaration that
     * runs, and the author removed the annotation deliberately. When the subclass override keeps
     * {@code @Autowired}, only the most specific declaration is invoked, once.
     * <p>
     * An unresolvable {@code @Autowired(required = true)} dependency aborts the owning module:
     * this method throws {@link ContainerException} instead of leaving the field or method
     * argument {@code null}. Other modules are unaffected, because each module owns its own
     * {@link SimpleContainer}. {@code @Autowired(required = false)} is the documented escape for a
     * genuinely optional dependency, which still resolves to {@code null} silently. Autowiring
     * stops at the first unresolvable required dependency rather than continuing and reporting only
     * the last one. See issue #201 (D-08).
     *
     * @param bean the bean to autowire
     * @throws ContainerException if a {@code required = true} dependency cannot be resolved, or an
     *                            injected method throws
     */
    public void autowireBean(Object bean) {
        autowireFields(bean);
        autowireMethods(bean);
    }

    private void autowireFields(Object bean) {
        Class<?> clazz = bean.getClass();

        // Process fields from current class and all superclasses
        while (clazz != null && clazz != Object.class) {
            Field[] fields = clazz.getDeclaredFields();

            for (Field field : fields) {
                Autowired autowired = field.getAnnotation(Autowired.class);
                if (autowired != null) {
                    try {
                        field.setAccessible(true);
                        Object dependency = container.getBean(field.getType());
                        if (dependency != null) {
                            field.set(bean, dependency);
                        } else if (autowired.required()) {
                            throw ContainerException.requiredDependencyUnresolved(field);
                        }
                    } catch (IllegalAccessException e) {
                        throw new IllegalStateException(new Diagnostic(ErrorCode.BEAN_AUTOWIRE_FIELD_INACCESSIBLE,
                                "Failed to autowire field " + field.getDeclaringClass().getName() + "."
                                        + field.getName() + ".").render(), e);
                    }
                }
            }

            clazz = clazz.getSuperclass();
        }
    }

    /**
     * Invokes every {@code @Autowired} method once, from the topmost annotated declaration down.
     * <p>
     * The hierarchy is walked root-first so a superclass method runs before a subclass method.
     * Overridden declarations are collapsed by signature: a subclass declaration replaces its
     * superclass declaration, and an unannotated subclass override cancels the superclass
     * injection. A private subclass method cannot override, so it does not cancel one.
     */
    private void autowireMethods(Object bean) {
        List<Class<?>> hierarchy = new ArrayList<>();
        for (Class<?> clazz = bean.getClass(); clazz != null && clazz != Object.class; clazz = clazz.getSuperclass()) {
            hierarchy.add(clazz);
        }
        Collections.reverse(hierarchy);

        Map<String, Method> selected = new LinkedHashMap<>();
        for (Class<?> level : hierarchy) {
            for (Method method : level.getDeclaredMethods()) {
                if (method.isBridge() || method.isSynthetic()) {
                    continue;
                }
                boolean annotated = method.isAnnotationPresent(Autowired.class);
                if (annotated && Modifier.isStatic(method.getModifiers())) {
                    throw new ContainerException(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                            "@Autowired is declared on static method " + describe(method)
                                    + ". A static method has no bean instance to inject into; remove "
                                    + "@Autowired or make the method an instance method.");
                }
                String signature = signatureOf(method);
                if (annotated) {
                    selected.put(signature, method);
                } else if (!Modifier.isPrivate(method.getModifiers())) {
                    // A subclass declaration without @Autowired overrides the superclass one: the
                    // override is what runs, so injecting the base method would be surprising and
                    // would call the override's body with no annotation behind it.
                    selected.remove(signature);
                }
            }
        }

        for (Method method : selected.values()) {
            injectMethod(bean, method);
        }
    }

    private void injectMethod(Object bean, Method method) {
        Autowired autowired = method.getAnnotation(Autowired.class);
        Class<?>[] parameterTypes = method.getParameterTypes();
        Object[] arguments = new Object[parameterTypes.length];
        for (int index = 0; index < parameterTypes.length; index++) {
            Object dependency = container.getBean(parameterTypes[index]);
            if (dependency == null) {
                if (parameterTypes[index].isPrimitive()) {
                    throw new ContainerException(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                            "Cannot inject " + parameterTypes[index].getName() + " into parameter "
                                    + (index + 1) + " of @Autowired method " + describe(method)
                                    + ": a bean cannot satisfy a primitive parameter.");
                }
                if (autowired.required()) {
                    throw new ContainerException(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                            "Required @Autowired dependency " + parameterTypes[index].getName()
                                    + " for parameter " + (index + 1) + " of method " + describe(method)
                                    + " could not be resolved. Register the dependency, or mark the "
                                    + "method @Autowired(required = false) if it is genuinely optional.");
                }
            }
            arguments[index] = dependency;
        }

        method.setAccessible(true);
        try {
            method.invoke(bean, arguments);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            throw new ContainerException(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                    "Failed to invoke @Autowired method " + describe(method) + ": "
                            + Diagnostic.descriptionOf(cause), cause);
        } catch (IllegalAccessException | IllegalArgumentException e) {
            throw new ContainerException(ErrorCode.DEPENDENCY_INJECTION_FAILED,
                    "Failed to invoke @Autowired method " + describe(method) + ": "
                            + Diagnostic.descriptionOf(e), e);
        }
    }

    private static String signatureOf(Method method) {
        List<String> parameterNames = new ArrayList<>();
        for (Class<?> parameterType : method.getParameterTypes()) {
            parameterNames.add(parameterType.getName());
        }
        return method.getName() + "(" + String.join(",", parameterNames) + ")";
    }

    private static String describe(Method method) {
        return method.getDeclaringClass().getName() + "#" + method.getName();
    }
}
