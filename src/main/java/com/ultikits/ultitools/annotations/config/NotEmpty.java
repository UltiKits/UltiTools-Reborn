package com.ultikits.ultitools.annotations.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares that a config value must not be empty. The outcome depends on the value kind:
 * <ul>
 *   <li><b>Text</b> ({@code String} or {@code char}): a value that is null or empty after trimming refuses the module
 *       at load, or the reload, naming the field (D-01).</li>
 *   <li><b>List, set, map or array</b> (since 6.3.0, #630): a value that a load or reload binds empty - the file holds it
 *       empty or null, or every entry failed to bind - is replaced in memory by the field's declared default, and one
 *       WARNING names the file, the key, the value kind, the value as written and the default (both
 *       {@code <redacted>} for a secret-shaped setting, as for {@link Pattern}). The module loads. A
 *       panel write that would empty the value is refused, like any other constraint violation.</li>
 * </ul>
 * In both cases the config file is never written. The declared default of a list, set, map or array must itself satisfy
 * the field's constraints - be non-empty and inside the field's {@code @Size}, if any: a default that does not refuses
 * the module at load as a declaration error naming the field and the constraint, whatever the file holds.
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
 * As of 7.10.0 it is also checked on a component of a record the framework reads itself (see {@code ConfigEntry}), at any
 * depth of a setting's value. An empty component always refuses, a list or map included: it has no default of its own. A
 * component that is {@code null} because its key may be left out is not checked.
 *
 * @see com.ultikits.ultitools.annotations.ConfigEntry
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface NotEmpty {
}
