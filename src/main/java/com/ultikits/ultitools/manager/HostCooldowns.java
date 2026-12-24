package com.ultikits.ultitools.manager;

import com.ultikits.ultitools.annotations.PlayerCache;
import com.ultikits.ultitools.services.Cooldowns;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

import org.bukkit.entity.Player;

/**
 * The {@link Cooldowns} of one host. {@link PlayerCacheManager} removes a quitting player's entry
 * and runs the periodic expiry sweep, exactly as it does for {@code @CmdCD}; the host's teardown
 * stops that tracking, after which nothing in the framework refers to this instance.
 */
final class HostCooldowns implements Cooldowns, PlayerCacheManager.ExpiringPlayerCache {

    /**
     * Player to (key to end time on the {@link #nanoTime} clock). An inner map is only changed
     * inside an atomic operation on this map, so a sweep cannot drop a cooldown being started.
     */
    @PlayerCache
    private final Map<UUID, Map<String, Long>> endTimes = new ConcurrentHashMap<>();

    private final LongSupplier nanoTime;

    HostCooldowns() {
        this(System::nanoTime);
    }

    HostCooldowns(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    @Override
    public boolean tryStart(Player player, String key, Duration duration) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(key, "key");
        if (duration.isNegative()) {
            throw new IllegalArgumentException("Cooldown duration must not be negative: " + duration);
        }
        long nanos = TimeUnit.NANOSECONDS.convert(duration); // saturates instead of overflowing
        AtomicBoolean started = new AtomicBoolean();
        endTimes.compute(player.getUniqueId(), (id, current) -> {
            Map<String, Long> running = current == null ? new ConcurrentHashMap<>() : current;
            long now = nanoTime.getAsLong();
            if (left(running.get(key), now) == 0) {
                started.set(true);
                if (nanos > 0) {
                    running.put(key, now + nanos);
                }
            }
            return running.isEmpty() ? null : running;
        });
        return started.get();
    }

    @Override
    public Duration remaining(Player player, String key) {
        Objects.requireNonNull(key, "key");
        Map<String, Long> running = endTimes.get(player.getUniqueId());
        return running == null ? Duration.ZERO : Duration.ofNanos(left(running.get(key), nanoTime.getAsLong()));
    }

    /** Compares by difference, as {@link System#nanoTime()} values may wrap around. */
    private static long left(Long end, long now) {
        return end == null ? 0 : Math.max(0, end - now);
    }

    @Override
    public void sweepExpired() {
        for (UUID id : endTimes.keySet()) {
            endTimes.computeIfPresent(id, (player, running) -> {
                long now = nanoTime.getAsLong();
                running.values().removeIf(end -> left(end, now) == 0);
                return running.isEmpty() ? null : running;
            });
        }
    }
}
