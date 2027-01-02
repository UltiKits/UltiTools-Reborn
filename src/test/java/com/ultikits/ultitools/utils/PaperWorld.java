package com.ultikits.ultitools.utils;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.withSettings;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.ultikits.ultitools.compat.Platform;
import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.event.world.TimeSkipEvent;
import org.mockbukkit.mockbukkit.world.WorldMock;
import org.mockito.MockMakers;

/**
 * A MockBukkit world with the parts of Paper 26.3 the world settings need and MockBukkit 4.123.0 lacks: world clocks and time,
 * dimension properties set apart from the environment, {@code save}, the range check and the cancellation of a game
 * rule change, and hard difficulty in hardcore. Each follows {@code CraftWorld} of build 258. Create it with
 * {@link #named}, which adds the clock methods that the oldest supported API does not declare.
 */
class PaperWorld extends WorldMock {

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
    /** The defaults of the rules this world has beside MockBukkit's, by id. */
    final Map<String, Object> added = new HashMap<>();
    private final Map<String, Object> changed = new HashMap<>();
    /** What {@code /gamerule} takes for each rule, which the world tells before 1.21.11. */
    final Map<String, RuleType> ruleTypes = new HashMap<>();

    static PaperWorld named(String name) {
        return mock(PaperWorld.class, withSettings().mockMaker(MockMakers.SUBCLASS).useConstructor(name)
                .extraInterfaces(WithRuleTypes.class).stubOnly().defaultAnswer(call -> {
            Object[] clocks = call.getArguments();
            return switch (call.getMethod().getName()) {
                case "getDefaultClock" -> ((PaperWorld) call.getMock()).clock ? mock(call.getMethod().getReturnType()) : null;
                case "getGameRuleDefinitions" -> ((PaperWorld) call.getMock()).ruleTypes;
                case "getFullTime" -> ((PaperWorld) call.getMock()).fullTime();
                case "setFullTime" -> {
                    ((PaperWorld) call.getMock()).fullTime = (long) clocks[clocks.length - 1];
                    yield null;
                }
                default -> call.callRealMethod();
            };
        }));
    }

    PaperWorld(String name) {
        setName(name);
    }

    @Override
    public NamespacedKey getKey() {
        return key == null ? super.getKey() : key;
    }

    @Override
    public boolean isFixedTime() {
        return !clock;
    }

    @Override
    public void setTime(long time) {
        if (!clock) {
            throw new IllegalArgumentException("Cannot set time in world without world clock");
        }
        long skip = Math.floorMod(time - fullTime, 24_000L);
        TimeSkipEvent event = timeSkip(skip);
        Bukkit.getPluginManager().callEvent(event);
        if (!event.isCancelled()) {
            fullTime += event.getSkipAmount();
        }
    }

    /** Newer servers also name the clock. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private TimeSkipEvent timeSkip(long skip) {
        try {
            Constructor<?> constructor = TimeSkipEvent.class.getConstructors()[0];
            Object[] arguments = new Object[constructor.getParameterCount()];
            arguments[0] = this;
            if (arguments.length == 4) {
                arguments[1] = mock(constructor.getParameterTypes()[1]);
            }
            arguments[arguments.length - 2] = Enum.valueOf(
                    (Class) constructor.getParameterTypes()[arguments.length - 2], "CUSTOM");
            arguments[arguments.length - 1] = skip;
            return (TimeSkipEvent) constructor.newInstance(arguments);
        } catch (ReflectiveOperationException changed) {
            throw new AssertionError(changed);
        }
    }

    private long fullTime() {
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
        String id = Platform.ruleId(rule);
        if (added != null && added.containsKey(id)) { // null while the super constructor runs
            changed.put(id, value);
            return true;
        }
        return super.setGameRule(rule, replaceRule == null ? value : rule.getType().cast(replaceRule));
    }

    @Override
    public boolean isGameRule(String id) {
        return added.containsKey(id) || super.isGameRule(id);
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T getGameRuleValue(GameRule<T> rule) {
        String id = Platform.ruleId(rule);
        Object value = changed.getOrDefault(id, added.get(id));
        return value == null ? super.getGameRuleValue(rule) : (T) value;
    }

    /** An older MockBukkit has no defaults, but a new world of it has them as its values. */
    @Override
    @SuppressWarnings("unchecked")
    public <T> T getGameRuleDefault(GameRule<T> rule) {
        Object initial = added.get(Platform.ruleId(rule));
        return initial == null ? new WorldMock().getGameRuleValue(rule) : (T) initial;
    }

    @Override
    public void save(boolean flush) {
        whileSaving.run();
        saves.add(flush);
    }

    public interface WithRuleTypes {
        Map<String, RuleType> getGameRuleDefinitions();
    }

    /** Shaped like {@code GameRules$Type}. */
    public record RuleType(ArgumentType<?> type) {
        public RequiredArgumentBuilder<Object, ?> createArgument(String name) {
            return RequiredArgumentBuilder.argument(name, type);
        }
    }
}
