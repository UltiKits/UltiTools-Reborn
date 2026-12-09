package com.ultikits.ultitools.selection;

import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.jetbrains.annotations.ApiStatus;

/**
 * A live reference to one entity, resolved by UUID.
 *
 * <p>Except for {@link #uuid()} and obtaining accessor objects, operations must be called on
 * the thread that owns the queried worlds and entities; on Paper this is the server thread.
 * An entity that is not currently loaded is absent until it is loaded again.
 *
 * @since 7.6.0
 */
@ApiStatus.Experimental
@ApiStatus.NonExtendable
public interface EntityHandle extends Handle<Entity> {

    /**
     * Returns the stable entity identifier.
     *
     * @return the entity UUID
     */
    UUID uuid();

    /**
     * Returns a read-only view of the entity's current type.
     *
     * @return the type accessor
     */
    ReadOnlyProperty<EntityType> type();

    /**
     * Returns a read-only view of the entity's current location. Each read returns a copy.
     *
     * @return the location accessor
     */
    ReadOnlyProperty<Location> location();

    /**
     * Returns whether the entity currently exists and is valid. Returns {@code false} when the
     * handle is absent.
     *
     * @return {@code true} when the entity is present and valid
     */
    boolean isValid();

    /**
     * Teleports the entity to the destination.
     *
     * @param destination target location; its world must not be {@code null}
     * @return the result reported by Bukkit's {@link Entity#teleport(Location)}
     * @throws NullPointerException     if {@code destination} or its world is {@code null}
     * @throws IllegalStateException    if the caller does not own the queried worlds and entities,
     *                                  or the server is not running
     * @throws java.util.NoSuchElementException if the entity is absent
     */
    boolean teleport(Location destination);

    /**
     * Removes the entity from the server.
     *
     * @throws IllegalStateException    if the caller does not own the queried worlds and entities,
     *                                  or the server is not running
     * @throws java.util.NoSuchElementException if the entity is absent
     */
    void remove();
}
