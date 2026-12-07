package com.ultikits.ultitools.utils;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;

import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

/**
 * Detects the Kotlin declarations this framework has to handle differently, without depending on
 * Kotlin at runtime.
 * <p>
 * The framework must keep working when a module is written in Kotlin while the framework's own
 * class loader has no {@code kotlin-stdlib} at all: modules own their class loaders, and a module
 * may shade or bundle its own Kotlin runtime. Loading {@code kotlin.Metadata} reflectively would
 * therefore either fail or, worse, silently report a Kotlin class as Java. Every check here is
 * structural instead:
 * <ul>
 *   <li>{@link #isKotlinClass(Class)} reads the class file's own bytes and looks for the
 *       {@code Lkotlin/Metadata;} annotation descriptor. It never loads a Kotlin type and never
 *       throws: an unreadable class resource answers {@code false}, which only costs Kotlin-aware
 *       diagnostic wording, never correctness.</li>
 *   <li>{@link #objectInstance(Class)} reads the {@code INSTANCE} field Kotlin emits for an
 *       {@code object} declaration. This does not need metadata at all, so an isolated class
 *       loader cannot hide an object bean.</li>
 *   <li>{@link #isSuspendMethod(Method)} and {@link #hasDefaultArgumentMarker(Constructor)} look
 *       at parameter type names, which are present in the method descriptor regardless of whether
 *       the corresponding Kotlin class can be loaded.</li>
 * </ul>
 * <p>
 * All answers are cached by {@link ClassValue}, so the class-file read happens once per class and
 * the cache dies with the class loader that owns the class. Instances are not needed and the
 * class cannot be extended.
 *
 * @author qianmo
 * @since 7.4.0
 */
@ApiStatus.Internal
public final class KotlinDetector {

    /** Dotted name of the annotation Kotlin adds to every Kotlin declaration. */
    private static final String KOTLIN_METADATA_DESCRIPTOR = "Lkotlin/Metadata;";

    /** Dotted name of the marker type a default-argument constructor appends. */
    private static final String DEFAULT_ARGUMENT_MARKER = "kotlin.jvm.internal.DefaultConstructorMarker";

    /** Dotted name of the continuation parameter every suspend function appends. */
    private static final String CONTINUATION = "kotlin.coroutines.Continuation";

    private static final byte[] METADATA_MARKER =
            KOTLIN_METADATA_DESCRIPTOR.getBytes(StandardCharsets.US_ASCII);

    /**
     * Whether a class was compiled by Kotlin, computed from its class file once.
     * <p>
     * {@link ClassValue} is the right cache here rather than a map: it does not pin module classes
     * for the life of the JVM, so a reloaded module's classes can be unloaded with their loader.
     */
    private static final ClassValue<Boolean> KOTLIN_CLASS = new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return readsKotlinMetadata(type);
        }
    };

    private KotlinDetector() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Whether {@code type} is a Kotlin declaration.
     * <p>
     * Detection is metadata-only: it looks for the {@code kotlin.Metadata} annotation descriptor in
     * the class file and never resolves or loads any Kotlin class. A class whose bytes cannot be
     * read (an unusual loader, a sealed package, a security manager) answers {@code false}; callers
     * must treat this as "no Kotlin-specific advice", never as a correctness decision.
     *
     * @param type the class to inspect, may be {@code null}
     * @return true when the class carries Kotlin metadata
     */
    public static boolean isKotlinClass(@Nullable Class<?> type) {
        return type != null && KOTLIN_CLASS.get(type);
    }

    /**
     * Returns the singleton instance of a Kotlin {@code object} declaration, or {@code null} when
     * the class is not one.
     * <p>
     * Kotlin compiles {@code object Foo} to a final class with a private constructor and one
     * {@code public static final Foo INSTANCE} field. Reading that field is the only way to get
     * the instance the author's own code sees; constructing a second instance would duplicate
     * state and break the declaration's contract. The field is structural, so this works even when
     * the Kotlin metadata itself cannot be read.
     * <p>
     * A Java class that exposes the same {@code public static final INSTANCE} shape is treated the
     * same way: that is the established singleton convention, and using its published instance is
     * still the correct choice for a bean.
     *
     * @param type the class to inspect, may be {@code null}
     * @return the {@code INSTANCE} value, or {@code null} when the class declares none
     */
    public static @Nullable Object objectInstance(@Nullable Class<?> type) {
        if (type == null) {
            return null;
        }
        try {
            Field instance = type.getDeclaredField("INSTANCE");
            int modifiers = instance.getModifiers();
            if (!Modifier.isStatic(modifiers) || !Modifier.isFinal(modifiers)
                    || !type.isAssignableFrom(instance.getType())) {
                return null;
            }
            // INSTANCE is public on every Kotlin object and on the Java singleton shape this
            // convention covers, so the field is readable without altering its visibility.
            return instance.get(null);
        } catch (NoSuchFieldException | IllegalAccessException | SecurityException | LinkageError e) {
            // Not an object declaration, or its initialization failed and is reported by the
            // caller's own construction path instead.
            return null;
        }
    }

    /**
     * Whether {@code method} is a Kotlin {@code suspend} function.
     * <p>
     * The Kotlin compiler appends a {@code kotlin.coroutines.Continuation} parameter to every
     * suspend function. The parameter type is read by name, so the check still answers when the
     * continuation class itself cannot be linked.
     *
     * @param method the method to inspect, may be {@code null}
     * @return true when the method is a suspend function
     */
    public static boolean isSuspendMethod(@Nullable Method method) {
        if (method == null || Modifier.isStatic(method.getModifiers())) {
            return false;
        }
        try {
            Class<?>[] parameterTypes = method.getParameterTypes();
            return parameterTypes.length > 0
                    && CONTINUATION.equals(parameterTypes[parameterTypes.length - 1].getName());
        } catch (LinkageError | TypeNotPresentException e) {
            return false;
        }
    }

    /**
     * Whether {@code constructor} is the synthetic bridge Kotlin emits for default arguments.
     * <p>
     * A primary constructor with default values produces two constructors: the real one the author
     * declared and a synthetic one with two extra trailing parameters (a bit mask and a
     * {@code DefaultConstructorMarker}). Choosing the widest constructor would pick that bridge,
     * whose marker parameter is not a bean, so it is excluded from constructor selection.
     *
     * @param constructor the constructor to inspect, may be {@code null}
     * @return true when the constructor is a Kotlin default-argument bridge
     */
    public static boolean isKotlinSyntheticConstructor(@Nullable Constructor<?> constructor) {
        return constructor != null && (constructor.isSynthetic() || hasDefaultArgumentMarker(constructor));
    }

    /**
     * Whether any parameter of {@code constructor} is Kotlin's default-argument marker.
     *
     * @param constructor the constructor to inspect, may be {@code null}
     * @return true when the marker parameter is present
     */
    public static boolean hasDefaultArgumentMarker(@Nullable Constructor<?> constructor) {
        if (constructor == null) {
            return false;
        }
        try {
            for (Class<?> parameterType : constructor.getParameterTypes()) {
                if (DEFAULT_ARGUMENT_MARKER.equals(parameterType.getName())) {
                    return true;
                }
            }
            return false;
        } catch (LinkageError | TypeNotPresentException e) {
            return false;
        }
    }

    /**
     * Whether {@code field} is a final instance field, which is what a Kotlin {@code val} property
     * compiles to.
     *
     * @param field the field to inspect, may be {@code null}
     * @return true when the field is a non-static final field
     */
    public static boolean isFinalInstanceField(@Nullable Field field) {
        if (field == null) {
            return false;
        }
        int modifiers = field.getModifiers();
        return Modifier.isFinal(modifiers) && !Modifier.isStatic(modifiers);
    }

    /**
     * Whether {@code field} is the backing field of a delegated Kotlin property.
     * <p>
     * {@code val x by ...} compiles to a field named {@code x$delegate}; the framework binds plain
     * backing fields, so a delegated property is not a config or entity property it can serve.
     *
     * @param field the field to inspect, may be {@code null}
     * @return true when the field name carries Kotlin's delegate suffix
     */
    public static boolean isDelegateField(@Nullable Field field) {
        return field != null && field.getName().endsWith("$delegate");
    }

    /**
     * Reads {@code type}'s class file and reports whether it carries Kotlin metadata.
     * <p>
     * Searching the constant pool bytes for the annotation descriptor is the metadata-only
     * equivalent of {@code type.getAnnotation(kotlin.Metadata.class)}: it needs no Kotlin class on
     * the framework's class path, and it cannot initialize the class under inspection.
     */
    private static boolean readsKotlinMetadata(Class<?> type) {
        String resource = "/" + type.getName().replace('.', '/') + ".class";
        try (InputStream stream = type.getResourceAsStream(resource)) {
            if (stream == null) {
                return false;
            }
            byte[] classFile = stream.readAllBytes();
            return contains(classFile, METADATA_MARKER);
        } catch (IOException | RuntimeException | LinkageError e) {
            return false;
        }
    }

    /** Returns whether {@code haystack} contains the exact {@code needle} byte sequence. */
    private static boolean contains(byte[] haystack, byte[] needle) {
        if (needle.length == 0 || haystack.length < needle.length) {
            return false;
        }
        int lastStart = haystack.length - needle.length;
        for (int start = 0; start <= lastStart; start++) {
            int offset = 0;
            while (offset < needle.length && haystack[start + offset] == needle[offset]) {
                offset++;
            }
            if (offset == needle.length) {
                return true;
            }
        }
        return false;
    }
}
