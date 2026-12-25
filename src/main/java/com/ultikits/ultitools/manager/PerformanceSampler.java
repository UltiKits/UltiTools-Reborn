package com.ultikits.ultitools.manager;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.ToIntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.jetbrains.annotations.ApiStatus;

/**
 * The load of the last minute, as the contract's {@code performance} object: the average and the highest tick time,
 * and how many entities and loaded chunks all worlds have together.
 *
 * <p><b>Tick times</b> are collected here from the end of every tick, because the server's own average covers only
 * five seconds. They are added up in buckets of about one second, so the minute is exact to about one second. A tick
 * counts when it ends. A paused server ends no ticks, so one minute into the pause both values are unknown.</p>
 *
 * <p><b>Counts</b> are read at most once a minute.</p>
 *
 * <p><b>Threads.</b> {@link #tickEnded} and {@link #sample} run on the Bukkit main thread only. {@link #latest} may be
 * called from any thread; it reads what the last {@link #sample} published.</p>
 */
@ApiStatus.Internal
final class PerformanceSampler {

    private static final Logger LOGGER = Logger.getLogger(PerformanceSampler.class.getName());
    private static final long WINDOW_NANOS = TimeUnit.MINUTES.toNanos(1);
    private static final long BUCKET_NANOS = TimeUnit.SECONDS.toNanos(1);
    /** A bucket spans at least a second, so these always cover the window. */
    private static final int BUCKETS = 62;
    private static final double MAX_TICK_MILLIS = 600_000.0;
    private static final long MAX_COUNT = 10_000_000L;
    private static final long UNKNOWN = -1L;

    private final LongSupplier nanos;

    // Main thread only. Bucket `current` is being filled; one without ticks is empty.
    private final double[] sums = new double[BUCKETS];
    private final double[] highest = new double[BUCKETS];
    private final int[] ticks = new int[BUCKETS];
    private final long[] lastTickAt = new long[BUCKETS];
    private int current;
    private long bucketStart;
    private boolean counted;
    private long countedAt;
    private long entities = UNKNOWN;
    private long chunks = UNKNOWN;

    private volatile Reading reading;

    /** One published sample; a negative value is unknown. */
    private record Reading(long at, double average, double highest, long entities, long chunks) { }

    /** @param nanos a clock that never goes back */
    PerformanceSampler(LongSupplier nanos) {
        this.nanos = nanos;
    }

    /**
     * Adds one tick. Runs on every server tick: it allocates nothing and takes no lock.
     *
     * @param millis how long the tick took
     */
    void tickEnded(double millis) {
        long now = nanos.getAsLong();
        int bucket = current;
        if (ticks[bucket] > 0 && now - bucketStart >= BUCKET_NANOS) {
            bucket = bucket + 1 == BUCKETS ? 0 : bucket + 1;
            current = bucket;
            ticks[bucket] = 0;
        }
        if (ticks[bucket] == 0) {
            bucketStart = now;
            sums[bucket] = 0.0;
            highest[bucket] = 0.0;
        }
        ticks[bucket]++;
        sums[bucket] += millis;
        if (millis > highest[bucket]) {
            highest[bucket] = millis;
        }
        lastTickAt[bucket] = now;
    }

    /** Publishes the last minute, and counts entities and chunks when the last count is a minute old. */
    void sample() {
        long now = nanos.getAsLong();
        if (!counted || now - countedAt >= WINDOW_NANOS) {
            counted = true;
            countedAt = now;
            entities = total(World::getEntityCount);
            chunks = total(World::getChunkCount);
        }
        double sum = 0.0;
        double max = 0.0;
        long count = 0;
        for (int i = 0; i < BUCKETS; i++) {
            if (ticks[i] > 0 && now - lastTickAt[i] < WINDOW_NANOS) {
                sum += sums[i];
                count += ticks[i];
                max = Math.max(max, highest[i]);
            }
        }
        reading = new Reading(now, count == 0 ? UNKNOWN : sum / count, count == 0 ? UNKNOWN : max, entities, chunks);
    }

    private static long total(ToIntFunction<World> count) {
        try {
            long total = 0;
            for (World world : Bukkit.getWorlds()) {
                total += count.applyAsInt(world);
            }
            return total;
        } catch (RuntimeException unavailable) {
            LOGGER.log(Level.FINE, "UltiCloud: the server gave no entity or chunk count.", unavailable);
            return UNKNOWN;
        }
    }

    /**
     * @return a new {@code performance} object, or {@code null} before the first sample. Every value is {@code null}
     *         in it when the main thread has not sampled for a minute
     */
    JsonObject latest() {
        Reading last = reading;
        if (last == null) {
            return null;
        }
        return nanos.getAsLong() - last.at() < WINDOW_NANOS
                ? payload(last.average(), last.highest(), last.entities(), last.chunks())
                : payload(UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);
    }

    /**
     * Checks and rebuilds a stored object.
     *
     * @param stored a {@code performance} object from the history file
     * @return the same values inside the contract's bounds
     * @throws RuntimeException when a value is missing or is not a number
     */
    static JsonObject restored(JsonObject stored) {
        return payload(number(stored, "msptAvg"), number(stored, "msptMax"), (long) number(stored, "entities"),
                (long) number(stored, "loadedChunks"));
    }

    private static double number(JsonObject stored, String key) {
        return stored.get(key).isJsonNull() ? UNKNOWN : stored.get(key).getAsDouble();
    }

    private static JsonObject payload(double average, double highest, long entities, long chunks) {
        JsonObject performance = new JsonObject();
        addMillis(performance, "msptAvg", average);
        addMillis(performance, "msptMax", highest);
        addCount(performance, "entities", entities);
        addCount(performance, "loadedChunks", chunks);
        return performance;
    }

    private static void addMillis(JsonObject performance, String key, double millis) {
        if (millis >= 0.0) {
            performance.addProperty(key, Math.round(Math.min(millis, MAX_TICK_MILLIS) * 100.0) / 100.0);
        } else {
            performance.add(key, JsonNull.INSTANCE);
        }
    }

    private static void addCount(JsonObject performance, String key, long count) {
        if (count >= 0L) {
            performance.addProperty(key, Math.min(count, MAX_COUNT));
        } else {
            performance.add(key, JsonNull.INSTANCE);
        }
    }
}
