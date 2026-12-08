package com.ultikits.ultitools.selection.internal;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;

import com.ultikits.ultitools.selection.NumericProperty;
import com.ultikits.ultitools.selection.PlayerHandle;
import com.ultikits.ultitools.selection.ReadOnlyProperty;

/** Live player handle backed by a UUID. */
public final class PlayerHandleImpl implements PlayerHandle {

    private final UUID uuid;

    public PlayerHandleImpl(UUID uuid) {
        this.uuid = Objects.requireNonNull(uuid, "uuid");
    }

    @Override
    public UUID uuid() {
        return uuid;
    }

    @Override
    public boolean isPresent() {
        return optionalPlayer().isPresent();
    }

    @Override
    public Optional<Player> toOptional() {
        return optionalPlayer();
    }

    @Override
    public void ifPresent(Consumer<? super Player> action) {
        Objects.requireNonNull(action, "action");
        optionalPlayer().ifPresent(action);
    }

    @Override
    public ReadOnlyProperty<String> name() {
        return new ReadOnlyProperty<>() {
            @Override
            public boolean isPresent() {
                return optionalPlayer().isPresent();
            }

            @Override
            public String get() {
                return requirePlayer().getName();
            }

            @Override
            public Optional<String> toOptional() {
                return optionalPlayer().map(Player::getName);
            }
        };
    }

    @Override
    public NumericProperty health() {
        return new NumericProperty() {
            @Override
            public boolean isPresent() {
                return optionalPlayer().isPresent();
            }

            @Override
            public double get() {
                return requirePlayer().getHealth();
            }

            @Override
            public void set(double value) {
                if (!Double.isFinite(value)) {
                    throw new IllegalArgumentException("health must be finite: " + value);
                }
                requirePlayer().setHealth(value);
            }

            @Override
            public java.util.OptionalDouble toOptional() {
                Optional<Player> player = optionalPlayer();
                return player.isPresent()
                        ? java.util.OptionalDouble.of(player.get().getHealth())
                        : java.util.OptionalDouble.empty();
            }
        };
    }

    @Override
    public ReadOnlyProperty<Location> location() {
        return new ReadOnlyProperty<>() {
            @Override
            public boolean isPresent() {
                return optionalPlayer().isPresent();
            }

            @Override
            public Location get() {
                return requirePlayer().getLocation().clone();
            }

            @Override
            public Optional<Location> toOptional() {
                return optionalPlayer().map(player -> player.getLocation().clone());
            }
        };
    }

    @Override
    public boolean teleport(Location destination) {
        Objects.requireNonNull(destination, "destination");
        Objects.requireNonNull(destination.getWorld(), "destination.world");
        return requirePlayer().teleport(destination);
    }

    private Optional<Player> optionalPlayer() {
        SelectionSupport.requireServerThread();
        return Optional.ofNullable(Bukkit.getPlayer(uuid));
    }

    private Player requirePlayer() {
        return optionalPlayer().orElseThrow(() -> new NoSuchElementException(
                "Player is not online: " + uuid));
    }

    @Override
    public String toString() {
        return "PlayerHandle[" + uuid + "]";
    }
}
