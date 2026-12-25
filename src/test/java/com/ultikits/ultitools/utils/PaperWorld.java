package com.ultikits.ultitools.utils;

import io.papermc.paper.world.WorldClock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.event.world.ClockTimeSkipEvent;
import org.bukkit.event.world.TimeSkipEvent;
import org.mockbukkit.mockbukkit.world.WorldMock;

/**
 * A MockBukkit world with the parts of Paper 26.3 the world settings need and MockBukkit 4.123.0 lacks: world clocks and time,
 * dimension properties set apart from the environment, {@code save}, the range check and the cancellation of a game
 * rule change, and hard difficulty in hardcore. Each follows {@code CraftWorld} of build 258.
 */
class PaperWorld extends WorldMock {

    private static final WorldClock CLOCK = () -> NamespacedKey.minecraft("overworld");

    boolean clock = true;
    private long fullTime;
    boolean skyLight = true;
    boolean ceiling;
    NamespacedKey key = NamespacedKey.minecraft("overworld");
    /** Runs inside {@link #save(boolean)}. */
    Runnable whileSaving = () -> { };
    final List<Boolean> saves = new ArrayList<>();
    /** Stands in for a listener of the game rule change event: true cancels the change. */
    boolean cancelRules;
    /** Stands in for a listener that replaces the requested value. */
    Object replaceRule;
    /** The highest integer the server's codec takes, or null for any; null while the super constructor runs. */
    Integer highest;
    /** Rules this world has beside MockBukkit's, by id; null while the super constructor runs. */
    final Map<String, GameRule<?>> added = new HashMap<>();

    PaperWorld(String name) {
        setName(name);
    }

    @Override
    public NamespacedKey getKey() {
        return key == null ? super.getKey() : key;
    }

    @Override
    public WorldClock getDefaultClock() {
        return clock ? CLOCK : null;
    }

    @Override
    public long getFullTime(WorldClock which) {
        return getFullTime();
    }

    @Override
    public void setFullTime(WorldClock which, long time) {
        setFullTime(time);
    }

    @Override
    public boolean isClockPaused(WorldClock which) {
        return false;
    }

    @Override
    public void setClockPaused(WorldClock which, boolean paused) {
        throw new UnsupportedOperationException();
    }

    @Override
    public float getClockRate(WorldClock which) {
        return 1F;
    }

    @Override
    public void setClockRate(WorldClock which, float rate) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void setTime(long time) {
        if (!clock) {
            throw new IllegalArgumentException("Cannot set time in world without world clock");
        }
        long skip = Math.floorMod(time - fullTime, 24_000L);
        TimeSkipEvent event = new TimeSkipEvent(this, CLOCK, ClockTimeSkipEvent.SkipReason.CUSTOM, skip);
        Bukkit.getPluginManager().callEvent(event);
        if (!event.isCancelled()) {
            fullTime += event.getSkipAmount();
        }
    }

    /** MockBukkit's own setter calls an event constructor this Paper version does not have. */
    @Override
    public void setFullTime(long time) {
        fullTime = time;
    }

    @Override
    public long getFullTime() {
        return clock ? fullTime : 0;
    }

    @Override
    public boolean hasSkyLight() {
        return skyLight;
    }

    @Override
    public boolean hasCeiling() {
        return ceiling;
    }

    @Override
    public void setStorm(boolean storm) {
        super.setStorm(storm);
        // Paper clears both, whether or not the event was cancelled.
        setWeatherDuration(0);
        setClearWeatherDuration(0);
    }

    @Override
    public void setThundering(boolean thundering) {
        super.setThundering(thundering);
        setThunderDuration(0);
        setClearWeatherDuration(0);
    }

    @Override
    public void setDifficulty(Difficulty difficulty) {
        super.setDifficulty(isHardcore() ? Difficulty.HARD : difficulty);
    }

    /** On the server PvP is a game rule, so the same listener can cancel it. */
    @Override
    public void setPVP(boolean pvp) {
        if (!cancelRules) {
            super.setPVP(pvp);
        }
    }

    @Override
    public <T> boolean setGameRule(GameRule<T> rule, T value) {
        if (highest != null && value instanceof Integer number && (number < 0 || number > highest)) {
            throw new IllegalArgumentException("Invalid value: " + number);
        }
        if (cancelRules) {
            return false;
        }
        return super.setGameRule(rule, replaceRule == null ? value : rule.getType().cast(replaceRule));
    }

    @Override
    public boolean isGameRule(String id) {
        return added.containsKey(id) || super.isGameRule(id);
    }

    @Override
    public <T> T getGameRuleValue(GameRule<T> rule) {
        return added.containsKey(rule.getKey().toString()) ? rule.getDefaultValue() : super.getGameRuleValue(rule);
    }

    @Override
    public void save(boolean flush) {
        whileSaving.run();
        saves.add(flush);
    }
}
