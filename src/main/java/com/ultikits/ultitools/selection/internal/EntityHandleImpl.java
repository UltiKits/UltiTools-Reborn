package com.ultikits.ultitools.selection.internal;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;

import com.ultikits.ultitools.selection.EntityHandle;
import com.ultikits.ultitools.selection.ReadOnlyProperty;

/** Live entity handle backed by a UUID. */
public final class EntityHandleImpl implements EntityHandle {

    private final UUID uuid;

    public EntityHandleImpl(UUID uuid) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
    }

    @Override
    public UUID uuid() {
        return uuid;
    }

    @Override
    public boolean isPresent() {
        return optionalEntity().isPresent();
    }

    @Override
    public Optional<Entity> toOptional() {
        return optionalEntity();
    }

    @Override
    public void ifPresent(Consumer<? super Entity> action) {
        Objects.requireNonNull(action, "action");
        optionalEntity().ifPresent(action);
    }

    @Override
    public ReadOnlyProperty<EntityType> type() {
        return new ReadOnlyProperty<>() {
            @Override
            public boolean isPresent() {
                return optionalEntity().isPresent();
            }

            @Override
            public EntityType get() {
                return requireEntity().getType();
            }

            @Override
            public Optional<EntityType> toOptional() {
                return optionalEntity().map(Entity::getType);
            }
        };
    }

    @Override
    public ReadOnlyProperty<Location> location() {
        return new ReadOnlyProperty<>() {
            @Override
            public boolean isPresent() {
                return optionalEntity().isPresent();
            }

            @Override
            public Location get() {
                return requireEntity().getLocation().clone();
            }

            @Override
            public Optional<Location> toOptional() {
                return optionalEntity().map(entity -> entity.getLocation().clone());
            }
        };
    }

    @Override
    public boolean isValid() {
        Optional<Entity> entity = optionalEntity();
        return entity.isPresent() && entity.get().isValid();
    }

    @Override
    public boolean teleport(Location destination) {
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(destination.getWorld(), "destination.world");
        return requireEntity().teleport(destination);
    }

    @Override
    public void remove() {
        requireEntity().remove();
    }

    private Optional<Entity> optionalEntity() {
        SelectionSupport.requireServerThread();
        return Optional.ofNullable(Bukkit.getEntity(uuid));
    }

    private Entity requireEntity() {
        return optionalEntity().orElseThrow(() -> new NoSuchElementException(
                "Entity is not loaded: " + uuid));
    }

    @Override
    public String toString() {
        return "EntityHandle[" + uuid + "]";
    }
}
