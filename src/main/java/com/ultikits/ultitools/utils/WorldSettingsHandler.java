package com.ultikits.ultitools.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.ultikits.ultitools.compat.Platform;
import com.ultikits.ultitools.compat.ServerInternals;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.websocket.CloudChannel;
import com.ultikits.ultitools.websocket.CloudRequest;
import com.ultikits.ultitools.websocket.CloudRequestHandler;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.jetbrains.annotations.ApiStatus;

/**
 * Answers {@code world.settings.get}, {@code world.settings.update} and {@code world.save} (contract 2.4.0); internal,
 * not for module use. Payloads are validated on the dispatching thread; every Bukkit call runs on the server thread.
 *
 * <p><b>Switches.</b> The capability is declared whatever the switches say, so this handler checks them: reading needs
 * {@link Capability#MONITORING}, changing and saving need {@link Capability#WORLD_SETTINGS}. A switch that is off is
 * answered {@code disabled_by_config} with its configuration path.</p>
 *
 * <p><b>Changes.</b> Each change of an update is applied and answered on its own. Other plugins can cancel or replace a
 * change of a rule, the time or the weather, and the server does not report it, so every setting is read back: a value
 * other than the requested one is {@code managed_by_plugin}.</p>
 *
 * <p><b>Audit.</b> Each update and save writes one entry naming the world and the settings, never the values; rule ids
 * the server does not know are only counted, so a request cannot fill the log with its own text. A save
 * that outlives {@link #SAVE_DEADLINE_MS} writes {@code UNKNOWN} first and its outcome later. Reads are not
 * recorded.</p>
 */
@ApiStatus.Internal
final class WorldSettingsHandler implements CloudRequestHandler {

    static final String GET = "world.settings.get";
    static final String UPDATE = "world.settings.update";
    static final String SAVE = "world.save";
    /** Answers a save before the gateway gives up at 30 seconds; the save itself is not interrupted. */
    static final long SAVE_DEADLINE_MS = 25_000L;
    static final String SAVE_TIMED_OUT = "The world was not saved in time. The save may still finish.";
    static final String HARDCORE = "This world is in hardcore mode, so its difficulty is always hard.";

    private static final String RESULT = ".result";
    private static final String INTERNAL_ERROR = "internal_error";
    private static final String INTERNAL_ERROR_MESSAGE = "The request could not be processed.";
    private static final String INVALID_VALUE = "invalid_value";
    private static final String OUT_OF_RANGE = "The server does not accept this value for this rule.";
    private static final String UNKNOWN_SETTING = "unknown_setting";
    private static final String RULE = "rule";
    private static final String DIFFICULTY = "difficulty";
    private static final String PVP = "pvp";
    private static final String PVP_RULE = "minecraft:pvp";
    private static final String TIME = "time";
    private static final String WEATHER = "weather";
    private static final String CLEAR = "clear";
    private static final String RAIN = "rain";
    private static final String THUNDER = "thunder";
    private static final String VALUE = "value";
    private static final String WORLD = "world";
    private static final String PANEL_ACTOR = "panel";
    private static final int NAME_MAX = 128;
    private static final int MAX_CHANGES = 100;
    private static final int MAX_RULES = 300;

    private static final Logger LOGGER = Logger.getLogger(WorldSettingsHandler.class.getName());

    private final Executor mainThread;
    private final Predicate<Capability> switches;
    private final Consumer<RemoteActionLog.Entry> actionLog;
    private final ScheduledExecutorService timers;
    private final Supplier<List<GameRule<?>>> registeredRules;

    /**
     * @param mainThread runs every Bukkit call
     * @param switches   whether an operator switch is on now
     * @param actionLog  receives one entry per decided update and save
     * @param timers     runs the reply deadline of a save
     */
    WorldSettingsHandler(Executor mainThread, Predicate<Capability> switches,
                         Consumer<RemoteActionLog.Entry> actionLog, ScheduledExecutorService timers) {
        this(mainThread, switches, actionLog, timers, () -> Arrays.asList(GameRule.values()));
    }

    /** @param registeredRules every rule the server has registered, in registry order */
    WorldSettingsHandler(Executor mainThread, Predicate<Capability> switches,
                         Consumer<RemoteActionLog.Entry> actionLog, ScheduledExecutorService timers,
                         Supplier<List<GameRule<?>>> registeredRules) {
        this.mainThread = mainThread;
        this.switches = switches;
        this.actionLog = actionLog;
        this.timers = timers;
        this.registeredRules = registeredRules;
    }

    @Override
    public void handle(CloudRequest request, CloudChannel channel) {
        PayloadReader reader = new PayloadReader(request.id(), request.payload());
        boolean update = UPDATE.equals(request.type());
        reader.keys(update ? new String[] {WORLD, "changes"} : new String[] {WORLD});
        String name = reader.string(WORLD, 1, NAME_MAX, null);
        List<Change> changes = update ? changes(request.id(), reader.array("changes", 1, MAX_CHANGES)) : List.of();

        Call call = new Call(channel, request, name, new AtomicBoolean());
        Capability needed = GET.equals(request.type()) ? Capability.MONITORING : Capability.WORLD_SETTINGS;
        if (!switches.test(needed)) {
            JsonObject details = new JsonObject();
            details.addProperty("setting", needed.getConfigPath());
            refuse(call, "disabled_by_config", needed.refusalMessage(), details);
        } else if (SAVE.equals(request.type())) {
            save(call);
        } else if (update) {
            mainThread.execute(() -> onWorld(call, world -> update(call, world, changes)));
        } else {
            mainThread.execute(() -> onWorld(call, world -> call.ok(settings(world))));
        }
    }

    /** Runs {@code work} on the named world; a missing world and a failure are answered here. */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private void onWorld(Call call, Consumer<World> work) {
        try {
            World world = Bukkit.getWorld(call.world());
            if (world == null) {
                refuse(call, "world_not_found", call.world() + " does not exist", null);
                return;
            }
            work.accept(world);
        } catch (RuntimeException failure) {
            logFailure(call.type(), failure);
            refuse(call, INTERNAL_ERROR, INTERNAL_ERROR_MESSAGE, null);
        }
    }

    // ---- world.settings.get ----

    private JsonObject settings(World world) {
        JsonObject data = new JsonObject();
        data.addProperty(WORLD, world.getName());
        data.addProperty(DIFFICULTY, difficulty(world));
        data.addProperty(PVP, world.getPVP());
        data.add(TIME, Platform.hasTimeOfDay(world) ? new JsonPrimitive(world.getTime()) : JsonNull.INSTANCE);
        data.add(WEATHER, hasWeather(world) ? new JsonPrimitive(weather(world)) : JsonNull.INSTANCE);
        JsonArray rules = new JsonArray();
        for (GameRule<?> rule : rules(world)) {
            JsonObject entry = rules.size() < MAX_RULES ? ruleEntry(world, rule) : null;
            if (entry != null) {
                rules.add(entry);
            }
        }
        data.add("rules", rules);
        data.add("managed", new JsonArray());
        data.addProperty("writable", switches.test(Capability.WORLD_SETTINGS));
        data.addProperty("setting", Capability.WORLD_SETTINGS.getConfigPath());
        return data;
    }

    /** The true/false and integer rules this world has, without PvP, which the contract carries as its own setting. */
    private List<GameRule<?>> rules(World world) {
        List<GameRule<?>> rules = new ArrayList<>();
        for (GameRule<?> rule : registeredRules.get()) {
            boolean supported = rule.getType() == Boolean.class || rule.getType() == Integer.class;
            if (supported && !PVP_RULE.equals(Platform.ruleId(rule)) && world.isGameRule(Platform.ruleId(rule))) {
                rules.add(rule);
            }
        }
        return rules;
    }

    /** One rule as the contract shows it, or {@code null} for one whose id or value the contract cannot carry. */
    private static JsonObject ruleEntry(World world, GameRule<?> rule) {
        String id = Platform.ruleId(rule);
        JsonPrimitive value = primitive(world.getGameRuleValue(rule));
        if (id.length() > NAME_MAX || value == null) {
            return null;
        }
        JsonObject entry = new JsonObject();
        entry.addProperty("id", id);
        entry.addProperty("type", value.isBoolean() ? "boolean" : "integer");
        entry.add(VALUE, value);
        JsonPrimitive initial = primitive(world.getGameRuleDefault(rule));
        entry.add("default", initial == null ? JsonNull.INSTANCE : initial);
        if (value.isNumber()) {
            addRange(entry, ServerInternals.ruleRange(world, rule));
        }
        return entry;
    }

    /** Adds the ends that really limit the rule; {@code range} is {@code null} when the server does not show it. */
    private static void addRange(JsonObject entry, IntegerArgumentType range) {
        if (range == null) {
            return;
        }
        if (range.getMinimum() != Integer.MIN_VALUE) {
            entry.addProperty("min", range.getMinimum());
        }
        if (range.getMaximum() != Integer.MAX_VALUE) {
            entry.addProperty("max", range.getMaximum());
        }
    }

    private static JsonPrimitive primitive(Object value) {
        if (value instanceof Boolean flag) {
            return new JsonPrimitive(flag);
        }
        return value instanceof Integer number ? new JsonPrimitive(number) : null;
    }

    private static String difficulty(World world) {
        return world.getDifficulty().name().toLowerCase(Locale.ROOT);
    }

    /** The server's own condition for running weather in a world ({@code Level#canHaveWeather}). */
    private static boolean hasWeather(World world) {
        return world.hasSkyLight() && !world.hasCeiling()
                && !NamespacedKey.minecraft("the_end").equals(world.getKey());
    }

    private static String weather(World world) {
        if (!world.hasStorm()) {
            return CLEAR;
        }
        return world.isThundering() ? THUNDER : RAIN;
    }

    // ---- world.settings.update ----

    private static List<Change> changes(String id, JsonArray items) {
        List<Change> changes = new ArrayList<>();
        for (JsonElement item : items) {
            PayloadReader reader = new PayloadReader(id, item.isJsonObject() ? item.getAsJsonObject() : null);
            String target = reader.enumValue("target", RULE, DIFFICULTY, PVP, TIME, WEATHER);
            String rule = null;
            if (RULE.equals(target)) {
                reader.keys(new String[] {"target", "id", VALUE});
                rule = reader.string("id", 1, NAME_MAX, null);
            } else {
                reader.keys(new String[] {"target", VALUE});
            }
            changes.add(new Change(target, rule, value(reader, target)));
        }
        return changes;
    }

    private static Object value(PayloadReader reader, String target) {
        switch (target) {
            case DIFFICULTY:
                return reader.enumValue(VALUE, "peaceful", "easy", "normal", "hard");
            case WEATHER:
                return reader.enumValue(VALUE, CLEAR, RAIN, THUNDER);
            case TIME:
                return reader.integer(VALUE, 0, 23_999);
            case PVP:
                return reader.bool(VALUE);
            default:
                JsonElement value = reader.required(VALUE);
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
                    return value.getAsBoolean();
                }
                return (int) reader.integer(VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
    }

    private void update(Call call, World world, List<Change> changes) {
        JsonArray results = new JsonArray();
        List<String> applied = new ArrayList<>();
        List<String> refused = new ArrayList<>();
        Set<String> known = new HashSet<>();
        registeredRules.get().forEach(rule -> known.add(Platform.ruleId(rule)));
        int unknown = 0;
        for (Change change : changes) {
            Refusal refusal = attempt(world, change);
            if (refusal == null) {
                applied.add(change.name());
            } else if (change.rule() == null || known.contains(change.rule())) {
                refused.add(change.name());
            } else {
                unknown++;
            }
            results.add(result(refusal));
        }
        if (unknown > 0) {
            refused.add(unknown + " unknown");
        }
        if (applied.isEmpty()) {
            record(RemoteActionLog.Entry.denied(Capability.WORLD_SETTINGS, UPDATE,
                    world.getName() + ": " + String.join(", ", refused), PANEL_ACTOR, "No setting was changed."));
        } else {
            record(RemoteActionLog.Entry.allowed(Capability.WORLD_SETTINGS, UPDATE,
                    world.getName() + ": " + String.join(", ", applied)
                            + (refused.isEmpty() ? "" : "; refused: " + String.join(", ", refused)), PANEL_ACTOR));
        }
        JsonObject data = new JsonObject();
        data.add("results", results);
        if (refused.isEmpty()) {
            call.ok(data);
        } else {
            call.channel().replyPartial(call.request().id(), UPDATE + RESULT, data, null, null);
        }
    }

    /** One entry of {@code results}; {@code refusal} is {@code null} for a change that was applied. */
    private static JsonObject result(Refusal refusal) {
        JsonObject result = new JsonObject();
        result.addProperty("ok", refusal == null);
        result.addProperty("code", refusal == null ? null : refusal.code());
        result.addProperty("message", refusal == null ? null : refusal.message());
        return result;
    }

    /** Applies one change; a failure refuses only this change. */
    @SuppressWarnings("PMD.AvoidCatchingGenericException")
    private Refusal attempt(World world, Change change) {
        try {
            return apply(world, change);
        } catch (RuntimeException failure) {
            logFailure(UPDATE, failure);
            return new Refusal(null, "This setting could not be changed.");
        }
    }

    /** @return why the change was refused, or {@code null} when the world now has the requested value */
    private Refusal apply(World world, Change change) {
        Object wanted = change.value();
        switch (change.target()) {
            case DIFFICULTY:
                if (world.isHardcore() && !"hard".equals(wanted)) {
                    return new Refusal(INVALID_VALUE, HARDCORE);
                }
                world.setDifficulty(Difficulty.valueOf(((String) wanted).toUpperCase(Locale.ROOT)));
                return readBack(wanted.equals(difficulty(world)));
            case PVP:
                world.setPVP((Boolean) wanted);
                return readBack(wanted.equals(world.getPVP()));
            case TIME:
                if (!Platform.hasTimeOfDay(world)) {
                    return new Refusal(UNKNOWN_SETTING, "This world has no time of day.");
                }
                world.setTime((Long) wanted);
                return readBack(wanted.equals(world.getTime()));
            case WEATHER:
                if (!hasWeather(world)) {
                    return new Refusal(UNKNOWN_SETTING, "This world has no weather.");
                }
                return readBack(changeWeather(world, (String) wanted));
            default:
                for (GameRule<?> rule : rules(world)) {
                    if (Platform.ruleId(rule).equals(change.rule())) {
                        return changeRule(world, rule, wanted);
                    }
                }
                return new Refusal(UNKNOWN_SETTING, "This server has no game rule with this id.");
        }
    }

    private static Refusal readBack(boolean matches) {
        return matches ? null
                : new Refusal("managed_by_plugin", "Another plugin on this server cancelled or replaced this change.");
    }

    /**
     * Checks the range here because only Paper 1.21.11 and newer do it when a rule is set. If the server does not show
     * the range of a rule, the value goes to the server unchecked, and an older one takes any whole number.
     */
    private static <T> Refusal changeRule(World world, GameRule<T> rule, Object wanted) {
        if (!rule.getType().isInstance(wanted)) {
            return new Refusal(INVALID_VALUE, rule.getType() == Boolean.class
                    ? "This rule is either true or false." : "This rule takes a whole number.");
        }
        if (wanted instanceof Integer number && !inRange(ServerInternals.ruleRange(world, rule), number)) {
            return new Refusal(INVALID_VALUE, OUT_OF_RANGE);
        }
        try {
            world.setGameRule(rule, rule.getType().cast(wanted));
        } catch (IllegalArgumentException outOfRange) {
            // Thrown by the server's own range check, before it changes anything or calls a plugin.
            return new Refusal(INVALID_VALUE, OUT_OF_RANGE);
        }
        return readBack(wanted.equals(world.getGameRuleValue(rule)));
    }

    private static boolean inRange(IntegerArgumentType range, int number) {
        return range == null || number >= range.getMinimum() && number <= range.getMaximum();
    }

    /**
     * Rain and thunder are two flags, each with its own cancellable event, so a refused change could otherwise leave
     * half of itself behind. The server also resets the remaining durations even when the event was cancelled.
     *
     * @return whether the world now has the requested weather; when not, the previous state is put back
     */
    private static boolean changeWeather(World world, String wanted) {
        if (wanted.equals(weather(world))) {
            return true;
        }
        boolean storm = world.hasStorm();
        boolean thundering = world.isThundering();
        int stormLeft = world.getWeatherDuration();
        int thunderLeft = world.getThunderDuration();
        int clearLeft = world.getClearWeatherDuration();
        if (CLEAR.equals(wanted)) {
            clearWeather(world);
        } else {
            startRain(world, THUNDER.equals(wanted));
        }
        if (wanted.equals(weather(world))) {
            return true;
        }
        if (world.hasStorm() != storm) {
            world.setStorm(storm);
        }
        if (world.isThundering() != thundering) {
            world.setThundering(thundering);
        }
        world.setWeatherDuration(stormLeft);
        world.setThunderDuration(thunderLeft);
        world.setClearWeatherDuration(clearLeft);
        return false;
    }

    /** Ends the rain first; the thunder flag is only touched once the rain has really ended. */
    private static void clearWeather(World world) {
        world.setStorm(false);
        if (!world.hasStorm()) {
            world.setThundering(false);
        }
    }

    /** Sets the thunder flag first; the rain only starts once that flag has the wanted value. */
    private static void startRain(World world, boolean thunder) {
        world.setThundering(thunder);
        if (world.isThundering() == thunder) {
            world.setStorm(true);
        }
    }

    // ---- world.save ----

    /**
     * Saves with a flush, so {@code ok} means the server finished the save call and did not only queue the files. The
     * server logs a write error to the console and does not report it to the caller. The server thread is busy until
     * the call returns; how long depends on how much of the world is loaded and changed.
     */
    private void save(Call call) {
        // Handed over first: if the server thread takes no more work, no deadline is left to answer a second time.
        mainThread.execute(() -> onWorld(call, world -> {
            world.save(true);
            record(RemoteActionLog.Entry.allowed(Capability.WORLD_SETTINGS, SAVE, call.world(), PANEL_ACTOR));
            call.ok(new JsonObject());
        }));
        try {
            timers.schedule(() -> call.once(() -> {
                record(RemoteActionLog.Entry.unknown(Capability.WORLD_SETTINGS, SAVE, call.world(), PANEL_ACTOR,
                        SAVE_TIMED_OUT));
                call.error(INTERNAL_ERROR, SAVE_TIMED_OUT, null);
            }), SAVE_DEADLINE_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopping) {
            LOGGER.fine("UltiCloud: a world save has no reply deadline because the connection is closing.");
        }
    }

    // ---- replies and audit ----

    /** Answers a request that changed nothing; a refused update or save is also recorded. */
    private void refuse(Call call, String code, String message, JsonObject details) {
        if (!GET.equals(call.type())) {
            record(RemoteActionLog.Entry.denied(Capability.WORLD_SETTINGS, call.type(), call.world(), PANEL_ACTOR,
                    message));
        }
        call.once(() -> call.error(code, message, details));
    }

    private void record(RemoteActionLog.Entry entry) {
        actionLog.accept(entry);
    }

    private static void logFailure(String type, RuntimeException failure) {
        LOGGER.log(Level.WARNING, "UltiCloud: " + type + " failed (exception=" + failure.getClass().getName() + ").",
                failure);
    }

    /** One request and whether it was answered: a save can be answered by its deadline or by its outcome. */
    private record Call(CloudChannel channel, CloudRequest request, String world, AtomicBoolean answered) {
        String type() {
            return request.type();
        }

        void once(Runnable reply) {
            if (answered.compareAndSet(false, true)) {
                reply.run();
            }
        }

        void ok(JsonObject data) {
            once(() -> channel.replyOk(request.id(), type() + RESULT, data));
        }

        void error(String code, String message, JsonObject details) {
            channel.replyError(request.id(), type() + RESULT, code, message, details);
        }
    }

    /** One validated change; {@code rule} is the rule id of a rule change and {@code null} otherwise. */
    private record Change(String target, String rule, Object value) {
        /** How the action log names the setting; never the value. */
        String name() {
            return rule == null ? target : rule;
        }
    }

    /** Why one change was refused; the contract allows a {@code null} code. */
    private record Refusal(String code, String message) { }
}
