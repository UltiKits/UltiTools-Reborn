package com.ultikits.ultitools.selection;

import java.util.OptionalDouble;

import org.jetbrains.annotations.ApiStatus;

/**
 * A live, mutable view of one numeric property of a handle target.
 *
 * <p>Accessor objects are cheap views; they do not capture the value. Every method resolves the
 * owning handle's target again and must be called on the thread that owns the queried worlds and
 * entities; on Paper this is the server thread.
 *
 * @since 7.6.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface NumericProperty {

    /**
     * Returns whether the owning handle target currently exists.
     *
     * @return {@code true} when the target is present
     */
    boolean isPresent();

    /**
     * Returns the current value.
     *
     * @return the current value
     * @throws java.util.NoSuchElementException if the owning handle target is absent
     */
    double get();

    /**
     * Writes the current value.
     *
     * @param value new value
     * @throws IllegalArgumentException if {@code value} is NaN or infinite, or the server rejects
     *                                  the value
     * @throws java.util.NoSuchElementException if the owning handle target is absent
     */
    void set(double value);

    /**
     * Returns the current value as an optional.
     *
     * @return the current value, or an empty optional when the target is absent
     */
    OptionalDouble toOptional();
}
