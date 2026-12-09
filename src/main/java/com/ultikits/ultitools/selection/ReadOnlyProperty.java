package com.ultikits.ultitools.selection;

import java.util.Optional;

import org.jetbrains.annotations.ApiStatus;

/**
 * A read-only, live view of one property of a handle target.
 *
 * <p>Accessor objects are cheap views; they do not capture the value. Every method resolves the
 * owning handle's target again and must be called on the thread that owns the queried worlds and
 * entities; on Paper this is the server thread.
 *
 * @param <T> property value type
 * @since 7.6.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface ReadOnlyProperty<T> {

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
    T get();

    /**
     * Returns the current value as an optional.
     *
     * @return the current value, or an empty optional when the target is absent
     */
    Optional<T> toOptional();
}
