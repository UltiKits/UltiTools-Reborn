package com.ultikits.ultitools.annotations.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Validates that a numeric config value falls within the specified range.
 * If the value is out of range, the module refuses to load naming the field, the actual value,
 * and the violated bounds - the config file is never rewritten (D-01). On a reload the reload is
 * refused instead and the running values are kept. The refusal shows {@code <redacted>} instead of the
 * value when the setting is secret-shaped: its key or its Java field name contains {@code password},
 * {@code secret}, {@code token}, {@code credential}, {@code key}, {@code auth}, {@code private} or
 * {@code cert} in any letter case (as of 7.12.2; before, a load or reload always showed the number).
 * <p>
 * Since 6.3.0 (#625) the value must satisfy {@code min <= value && value <= max}, compared as a
 * {@code double}: NaN ({@code .nan} in YAML) is out of every range, and positive or negative infinity
 * ({@code .inf}, {@code -.inf}) is out of range unless the bound on that side is itself that infinity,
 * for example {@code max = Double.POSITIVE_INFINITY}.
 * <p>
 * {@code @Range} checks numbers only: a primitive number or a {@code Number} such as {@code Integer} or
 * {@code BigDecimal}.
 * <p>
 * On a value type it cannot check, the module is refused at load, before the file is read, naming the field and the
 * annotation (since 6.3.0, #631; maintainer decision of 2026-10-06). So is this annotation on a field of a config class
 * that is not a {@code @ConfigEntry} setting.
 * <p>
 * It takes effect only on a field that is itself a {@code @ConfigEntry} setting of a config class, judged by that field's
 * declared type. A declared type that can hold a value the annotation checks - {@code Object}, {@code Serializable},
 * {@code Comparable}, {@code CharSequence}, {@code Number} or another supertype of a checked kind - is accepted, and the
 * value bound at load is checked; only a type that can never hold a checkable value is a declaration error. A bound
 * value of a kind the annotation cannot read (text under {@code @Range}, a number under {@code @Pattern}) is a violation
 * like any other: the module is refused at load, and a reload is refused with the running values kept. On a field of a value type, a nested class or anything a converter produces it is never checked and not
 * reported (maintainer decision of 2026-10-06): validate such fields in the module's converter.
 * <p>
 * As of 7.10.0, {@code onViolation = OnViolation.USE_DEFAULT} makes a load or reload replace a violating value in the file
 * with the declared default and warn, instead of refusing.
 * <p>
 * As of 7.10.0 it is also checked on a component of a record the framework reads itself (see {@code ConfigEntry}), at any
 * depth of a setting's value. {@code USE_DEFAULT} then replaces the whole setting with its declared default. A
 * component that is {@code null} because its key may be left out is not checked.
 *
 * @see com.ultikits.ultitools.annotations.ConfigEntry
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Range {
    /** Minimum allowed value (inclusive). Default: -Double.MAX_VALUE */
    double min() default -Double.MAX_VALUE;

    /** Maximum allowed value (inclusive). Default: Double.MAX_VALUE */
    double max() default Double.MAX_VALUE;

    /**
     * What a load or reload does with a violating value in the file. Default: refuse.
     *
     * @since 7.10.0
     */
    OnViolation onViolation() default OnViolation.REFUSE;
}
