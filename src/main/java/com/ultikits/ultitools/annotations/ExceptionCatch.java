package com.ultikits.ultitools.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Annotation to mark methods or classes for automatic exception catching.
 * <p>
 * When a method annotated with @ExceptionCatch throws an exception of the specified type,
 * it will be caught and handled by the AOP framework instead of propagating up.
 * <p>
 * Class-level advice also intercepts eligible getters and self-calls. Each call incurs
 * interception overhead even when no exception is thrown. For frequent cached reads,
 * annotate individual methods or move the reads to a separate bean.
 * <p>
 * As of 7.13.0, a {@link com.ultikits.ultitools.exceptions.Refusal} passes through to whoever asked, without
 * the log entry or the handler, unless {@link #value()} names {@code Refusal.class} itself. One that arrives
 * inside a {@code CompletionException} is caught only if {@code value} names that type too.
 * <p>
 * In modules and connected plugins, select a custom handler by bean name on each
 * annotation. The framework calls it without consulting {@code supports} or {@code getOrder}.
 * <p>
 * Usage example:
 * <pre>{@code
 * @Service
 * public class UserService {
 *
 *     @ExceptionCatch(value = {NullPointerException.class, IllegalArgumentException.class})
 *     public User findUser(String id) {
 *         return userRepository.findById(id);
 *         // If NPE or IAE is thrown, it will be caught and null returned
 *     }
 *
 *     @ExceptionCatch(silent = true)
 *     public void logAction(String action) {
 *         // Any exception will be silently caught without logging
 *     }
 * }
 * }</pre>
 *
 * @author wisdomme
 * @since 6.2.0
 * @see com.ultikits.ultitools.aop.ExceptionInterceptor
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ExceptionCatch {

    /**
     * The exception types to catch.
     * <p>
     * Defaults to catching all exceptions ({@link Exception}) except a {@code Refusal}.
     *
     * @return the exception types to catch
     */
    Class<? extends Throwable>[] value() default {Exception.class};

    /**
     * Whether to silently catch exceptions without logging.
     * <p>
     * When false (default), caught exceptions will be logged as warnings.
     * When true, exceptions are silently swallowed.
     *
     * @return true if exceptions should be caught silently
     */
    boolean silent() default false;

    /**
     * The name of a custom exception handler bean to use.
     * <p>
     * If specified, the handler bean must implement
     * {@link com.ultikits.ultitools.aop.ExceptionHandler}.
     * The handler will be retrieved from the container by this name.
     *
     * @return the name of the exception handler bean, or empty string for default handling
     */
    String handler() default "";

    /**
     * A fallback return value expression used only when no custom handler runs.
     * A resolved {@link com.ultikits.ultitools.aop.ExceptionHandler} takes precedence:
     * its return value or thrown exception goes to the caller. A {@code null} result is valid for
     * reference returns, but a proxy for a primitive-returning method throws
     * {@link NullPointerException} when unboxing {@code null}. Return a non-null value from the named
     * handler for primitive-returning methods and do not use {@code defaultValue = "null"}.
     * If no handler is named or the named handler cannot be resolved, the advice uses this expression.
     * <p>
     * Supports simple expressions:
     * <ul>
     *   <li>"null" - returns null</li>
     *   <li>"true" or "false" - returns boolean</li>
     *   <li>Numeric literals - returns the number</li>
     *   <li>"empty" - returns empty collection/array/string</li>
     * </ul>
     * <p>
     * If no handler runs and the expression is empty, the method's return type default value is used
     * (null for references, zero for numeric primitives, false for boolean and NUL for char).
     *
     * @return the default value expression
     */
    String defaultValue() default "";
}
