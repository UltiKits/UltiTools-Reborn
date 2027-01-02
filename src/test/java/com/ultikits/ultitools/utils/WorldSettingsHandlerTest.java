package com.ultikits.ultitools.utils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.ultikits.ultitools.compat.Platform;
import com.ultikits.ultitools.contract.ContractFixtures;
import com.ultikits.ultitools.contract.ContractSchemas;
import com.ultikits.ultitools.contract.RecordingChannel;
import com.ultikits.ultitools.entities.Capability;
import com.ultikits.ultitools.manager.RemoteActionLog;
import com.ultikits.ultitools.websocket.CloudLimits;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.TimeSkipEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

/** Every reply is framed by the production {@link FramedChannel} and that exact frame is checked with the schema. */
@DisplayName("world settings: read, change one by one with read-back, save")
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
class WorldSettingsHandlerTest {

    private static final String ID = "01JB2Z8Y3K4M5N6P7Q8R9S0TVW";
    private static final String KEEP = Platform.ruleId(GameRule.KEEP_INVENTORY);
    private static final String RANGES = "com.ultikits.ultitools.utils.WorldSettingsHandlerTest#ranges";
    private static final String TICKS = Platform.ruleId(GameRule.RANDOM_TICK_SPEED);

    private final PlayerActionHandlerTest.QueuedMainThread mainThread = new PlayerActionHandlerTest.QueuedMainThread();
    private final Set<Capability> on = EnumSet.of(Capability.MONITORING, Capability.WORLD_SETTINGS);
    private final List<RemoteActionLog.Entry> audit = new ArrayList<>();
    private final RecordingChannel wire = new RecordingChannel();
    private final FramedChannel channel = new FramedChannel(wire::accept, () -> true, CloudLimits::defaults,
            Ulid::next, () -> 1761274800000L);
    private final AtomicReference<Runnable> expiry = new AtomicReference<>();
    private final ScheduledExecutorService timers = mock(ScheduledExecutorService.class);
    private List<GameRule<?>> rules;
    private ServerMock server;
    private PaperWorld world;
    private Teller rangeToldBy = Modifier.isFinal(GameRule.class.getModifiers()) ? Teller.WORLD : Teller.RULE;

    @BeforeEach
    void setUp() {
        MockBukkitHelper.ensureCleanState();
        server = MockBukkit.mock();
        world = PaperWorld.named("world");
        server.addWorld(world);
        rules = new ArrayList<>(Arrays.asList(GameRule.values()));
        when(timers.schedule(any(Runnable.class), eq(25_000L), eq(TimeUnit.MILLISECONDS))).thenAnswer(call -> {
            expiry.set(call.getArgument(0));
            return null;
        });
    }

    @AfterEach
    void tearDown() {
        MockBukkitHelper.safeUnmock();
    }

    @Nested
    @DisplayName("world.settings.get")
    class Read {

        @Test
        @DisplayName("lists the server's rules with id, type, value and default, without PvP")
        void listsTheRules() {
            world.setGameRule(GameRule.KEEP_INVENTORY, true);
            world.setGameRule(GameRule.RANDOM_TICK_SPEED, 7);
            JsonObject data = read();

            JsonObject keep = rule(data, KEEP);
            assertThat(keep.toString()).isEqualTo(
                    "{\"id\":\"" + KEEP + "\",\"type\":\"boolean\",\"value\":true,\"default\":false}");
            JsonObject ticks = rule(data, TICKS);
            assertThat(ticks.get("type").getAsString()).isEqualTo("integer");
            assertThat(ticks.get("value").getAsInt()).isEqualTo(7);
            assertThat(ticks.get("default").getAsInt()).isEqualTo(3);
            assertThat(pvpIsARule()).as("PvP is a rule where rules have a namespace").isEqualTo(KEEP.startsWith("minecraft:"));
            assertThat(rule(data, "minecraft:pvp")).isNull();
            // The MockBukkit of an older version has a world with values for a part of the rules.
            long known = rules.stream().filter(rule -> world.isGameRule(Platform.ruleId(rule))
                    && world.getGameRuleValue(rule) != null).count();
            assertThat(known).isGreaterThan(20);
            assertThat(data.getAsJsonArray("rules")).hasSize((int) known - (pvpIsARule() ? 1 : 0));
            assertThat(data.getAsJsonArray("managed")).isEmpty();
            assertThat(audit).as("reads are not recorded").isEmpty();
        }

        @ParameterizedTest(name = "told by: {0}")
        @MethodSource(RANGES)
        @DisplayName("an integer rule carries the ends of its range that the server really limits")
        void carriesTheRange(Teller teller) {
            rangeToldBy = teller;
            add("limited", 5, IntegerArgumentType.integer(0, 32));
            add("open_ended", 5, IntegerArgumentType.integer(1));
            add("unlimited", 5, IntegerArgumentType.integer());
            JsonObject data = read();

            assertThat(rule(data, "test:limited").get("min").getAsInt()).isZero();
            assertThat(rule(data, "test:limited").get("max").getAsInt()).isEqualTo(32);
            assertThat(rule(data, "test:open_ended").get("min").getAsInt()).isEqualTo(1);
            assertThat(rule(data, "test:open_ended").has("max")).isFalse();
            assertThat(rule(data, "test:unlimited").has("min")).isFalse();
            assertThat(rule(data, "test:unlimited").has("max")).isFalse();
        }

        @Test
        @DisplayName("more rules than the contract carries: the first 300; an id over 128 characters is left out")
        void narrowsTheRules() {
            rules.clear();
            add("x".repeat(124), 1, null);
            add("y".repeat(123), 1, null);
            for (int i = 0; i < 301; i++) {
                add("rule_" + i, Integer.MAX_VALUE, null);
            }
            JsonObject data = read();

            assertThat(data.getAsJsonArray("rules")).hasSize(300);
            assertThat(rule(data, "test:" + "x".repeat(124))).as("129 characters").isNull();
            assertThat(rule(data, "test:" + "y".repeat(123))).as("128 characters").isNotNull();
            assertThat(rule(data, "test:rule_298")).isNotNull();
            assertThat(rule(data, "test:rule_299")).isNull();
        }

        @Test
        @DisplayName("a rule this world does not have is not listed and cannot be changed")
        void leavesOutUnavailableRules() {
            rules.add(rule("experiment", 1, null));
            assertThat(rule(read(), "test:experiment")).isNull();
            assertRefused(change("{\"target\":\"rule\",\"id\":\"test:experiment\",\"value\":1}"), "unknown_setting");
        }

        @ParameterizedTest(name = "clock {0}, sky light {1}, ceiling {2}, {3}: time {4}, weather {5}")
        @CsvSource({
                "true,  true,  false, overworld, true,  true",
                "false, false, true,  the_nether, false, false",
                "true,  true,  false, the_end,   true,  false",
                "true,  true,  true,  caves,     true,  false",
                "false, true,  false, the_nether, false, true",
                "true,  false, false, custom,    true,  false"})
        @DisplayName("time and weather follow the world's own properties")
        void followsTheWorldsProperties(boolean clock, boolean sky, boolean ceiling, String key, boolean time,
                                        boolean weather) {
            world.clock = clock;
            world.skyLight = sky;
            world.ceiling = ceiling;
            world.key = NamespacedKey.minecraft(key);
            JsonObject data = read();
            assertThat(data.get("time").isJsonNull()).isEqualTo(!time);
            assertThat(data.get("weather").isJsonNull()).isEqualTo(!weather);

            JsonArray results = update("{\"target\":\"time\",\"value\":1000}",
                    "{\"target\":\"weather\",\"value\":\"rain\"}").getAsJsonObject("data").getAsJsonArray("results");
            assertThat(code(results, 0)).isEqualTo(time ? null : "unknown_setting");
            assertThat(code(results, 1)).isEqualTo(weather ? null : "unknown_setting");
            assertThat(world.hasStorm()).isEqualTo(weather);
        }

        @Test
        @DisplayName("a pending thunder flag without rain is clear weather, as players see it")
        void thunderFlagWithoutRainIsClear() {
            world.setThundering(true);
            assertThat(read().get("weather").getAsString()).isEqualTo("clear");
        }

        @Test
        @DisplayName("the time of day is read from a full time of many days")
        void timeStaysInsideTheDay() {
            world.setFullTime(24_000L * 900 + 23_999L);
            assertThat(read().get("time").getAsLong()).isEqualTo(23_999L);
        }

        @Test
        @DisplayName("a world name of 128 characters fits; an unknown world is world_not_found")
        void namesAtTheLimit() {
            PaperWorld longest = PaperWorld.named("w".repeat(128));
            server.addWorld(longest);
            assertThat(send("world.settings.get", "{\"world\":\"" + longest.getName() + "\"}")
                    .get("status").getAsString()).isEqualTo("ok");
            for (String type : new String[] {"world.settings.get", "world.save"}) {
                assertThat(send(type, "{\"world\":\"" + "n".repeat(128) + "\"}").get("code").getAsString())
                        .isEqualTo("world_not_found");
            }
            assertThat(audit).singleElement().satisfies(entry ->
                    assertThat(entry.getAction()).isEqualTo("world.save"));
        }
    }

    @Nested
    @DisplayName("world.settings.update")
    class Change {

        @Test
        @DisplayName("one refused change does not stop the others, and its old value stays")
        void refusalsAreIndependent() {
            world.highest = 4096;
            JsonObject payload = update(
                    "{\"target\":\"rule\",\"id\":\"" + TICKS + "\",\"value\":5000}",
                    "{\"target\":\"rule\",\"id\":\"" + KEEP + "\",\"value\":1}",
                    "{\"target\":\"rule\",\"id\":\"" + TICKS + "\",\"value\":true}",
                    "{\"target\":\"rule\",\"id\":\"minecraft:no_such_rule\",\"value\":1}",
                    "{\"target\":\"rule\",\"id\":\"minecraft:pvp\",\"value\":false}",
                    "{\"target\":\"difficulty\",\"value\":\"easy\"}",
                    "{\"target\":\"pvp\",\"value\":false}");

            assertThat(payload.get("status").getAsString()).isEqualTo("partial");
            JsonArray results = payload.getAsJsonObject("data").getAsJsonArray("results");
            assertThat(codes(results)).containsExactly("invalid_value", "invalid_value", "invalid_value",
                    "unknown_setting", "unknown_setting", null, null);
            assertThat(world.getGameRuleValue(GameRule.RANDOM_TICK_SPEED)).isEqualTo(3);
            assertThat(world.getGameRuleValue(GameRule.KEEP_INVENTORY)).isFalse();
            assertThat(world.getDifficulty()).isEqualTo(Difficulty.EASY);
            assertThat(world.getPVP()).isFalse();
            assertThat(audit).singleElement().satisfies(entry -> {
                assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED);
                assertThat(entry.getTarget()).isEqualTo("world: difficulty, pvp; refused: " + TICKS + ", " + KEEP
                        + ", " + TICKS + (pvpIsARule() ? ", minecraft:pvp, 1 unknown" : ", 2 unknown"));
            });
        }

        @ParameterizedTest(name = "told by: {0}")
        @MethodSource(RANGES)
        @DisplayName("a value outside the range is refused and not set, although this server would take it")
        void refusesWhatIsOutsideTheRange(Teller teller) {
            rangeToldBy = teller;
            add("limited", 2, IntegerArgumentType.integer(0, 32));
            add("open_ended", 5, IntegerArgumentType.integer(1));
            add("unlimited", 5, IntegerArgumentType.integer());
            JsonArray results = update(rule("limited", -1), rule("limited", 33), rule("open_ended", 0),
                    rule("open_ended", Integer.MAX_VALUE), rule("unlimited", Integer.MIN_VALUE))
                    .getAsJsonObject("data").getAsJsonArray("results");

            assertThat(codes(results)).containsExactly("invalid_value", "invalid_value", "invalid_value", null, null);
            assertThat(rule(read(), "test:limited").get("value").getAsInt()).isEqualTo(2);
            assertThat(codes(update(rule("limited", 0), rule("limited", 32)).getAsJsonObject("data")
                    .getAsJsonArray("results"))).containsExactly(null, null);
            assertThat(rule(read(), "test:limited").get("value").getAsInt()).isEqualTo(32);
        }

        @Test
        @DisplayName("without a range to read, no end is sent and the server decides")
        void leavesAnUnknownRangeToTheServer() {
            rangeToldBy = Teller.WORLD;
            add("other", 5, null);
            world.ruleTypes.remove("test:other");
            world.highest = 10;
            assertThat(rule(read(), "test:other").has("min")).isFalse();
            assertThat(codes(update(rule("other", 11), rule("other", 10)).getAsJsonObject("data")
                    .getAsJsonArray("results"))).containsExactly("invalid_value", null);
        }

        @Test
        @DisplayName("all refused is still partial, and recorded as denied")
        void allRefusedIsPartial() {
            JsonObject payload = update("{\"target\":\"rule\",\"id\":\"nope\",\"value\":1}");
            assertThat(payload.get("status").getAsString()).isEqualTo("partial");
            assertThat(audit).singleElement().satisfies(entry -> {
                assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED);
                assertThat(entry.getTarget()).isEqualTo("world: 1 unknown");
            });
        }

        @Test
        @DisplayName("rule ids the server does not know are counted in the action log, not copied into it")
        void unknownIdsAreOnlyCounted() {
            String[] changes = new String[100];
            for (int i = 0; i < 100; i++) {
                changes[i] = "{\"target\":\"rule\",\"id\":\"" + "\uD83D\uDE00".repeat(64) + "\",\"value\":" + i + "}";
            }
            changes[0] = "{\"target\":\"pvp\",\"value\":false}";
            update(changes);
            assertThat(audit).singleElement().satisfies(entry ->
                    assertThat(entry.getTarget()).isEqualTo("world: pvp; refused: 99 unknown"));
        }

        @Test
        @DisplayName("a PvP change another plugin cancels is managed_by_plugin, and PvP stays")
        void pvpCancelled() {
            world.cancelRules = true;
            assertRefused(change("{\"target\":\"pvp\",\"value\":false}"), "managed_by_plugin");
            assertThat(world.getPVP()).isTrue();
        }

        @Test
        @DisplayName("100 changes are applied in order and answered in order")
        void hundredChangesInOrder() {
            String[] changes = new String[100];
            for (int i = 0; i < 100; i++) {
                changes[i] = "{\"target\":\"rule\",\"id\":\"" + (i == 50 ? "z".repeat(128) : TICKS) + "\",\"value\":" + i + "}";
            }
            JsonArray results = update(changes).getAsJsonObject("data").getAsJsonArray("results");
            assertThat(results).hasSize(100);
            assertThat(code(results, 50)).isEqualTo("unknown_setting");
            assertThat(world.getGameRuleValue(GameRule.RANDOM_TICK_SPEED)).isEqualTo(99);
        }

        @Test
        @DisplayName("hardcore: any difficulty but hard is invalid and says why; hard is accepted")
        void hardcoreKeepsHard() {
            world.setHardcore(true);
            world.setDifficulty(Difficulty.HARD);
            JsonObject refused = change("{\"target\":\"difficulty\",\"value\":\"peaceful\"}");
            assertRefused(refused, "invalid_value");
            assertThat(refused.toString()).contains("hardcore");
            assertThat(world.getDifficulty()).isEqualTo(Difficulty.HARD);
            assertThat(change("{\"target\":\"difficulty\",\"value\":\"hard\"}").get("status").getAsString())
                    .isEqualTo("ok");
        }

        @Test
        @DisplayName("a rule another plugin cancels or replaces is managed_by_plugin")
        void ruleChangedByAPlugin() {
            world.cancelRules = true;
            assertRefused(change("{\"target\":\"rule\",\"id\":\"" + TICKS + "\",\"value\":9}"), "managed_by_plugin");
            assertThat(world.getGameRuleValue(GameRule.RANDOM_TICK_SPEED)).isEqualTo(3);
            world.cancelRules = false;
            world.replaceRule = 4;
            assertRefused(change("{\"target\":\"rule\",\"id\":\"" + TICKS + "\",\"value\":9}"), "managed_by_plugin");
        }

        @Test
        @DisplayName("a time change another plugin cancels is managed_by_plugin, and the time stays")
        void timeCancelled() {
            world.setTime(500);
            listen(new Listener() {
                @EventHandler
                public void onSkip(TimeSkipEvent event) {
                    event.setCancelled(true);
                }
            });
            assertRefused(change("{\"target\":\"time\",\"value\":13000}"), "managed_by_plugin");
            assertThat(world.getTime()).isEqualTo(500L);
        }

        @ParameterizedTest(name = "{0} to {1}")
        @CsvSource({"clear,rain", "clear,thunder", "rain,clear", "rain,thunder", "thunder,clear", "thunder,rain"})
        @DisplayName("each weather can be reached from each other weather, or keeps its old state when cancelled")
        void weatherChanges(String from, String to) {
            for (int cancelled = 0; cancelled < 4; cancelled++) {
                world.setStorm(!"clear".equals(from));
                world.setThundering("thunder".equals(from));
                world.setWeatherDuration(11);
                world.setThunderDuration(12);
                world.setClearWeatherDuration(13);
                CancelWeather listener = new CancelWeather((cancelled & 1) != 0, (cancelled & 2) != 0);
                listen(listener);
                JsonObject payload = change("{\"target\":\"weather\",\"value\":\"" + to + "\"}");
                if ("ok".equals(payload.get("status").getAsString())) {
                    assertThat(read().get("weather").getAsString()).isEqualTo(to);
                    assertThat(cancelled).as("a change with every event cancelled is refused").isNotEqualTo(3);
                } else {
                    assertThat(cancelled).as("only a cancelled change is refused").isNotZero();
                    assertRefused(payload, "managed_by_plugin");
                    assertThat(world.hasStorm()).isEqualTo(!"clear".equals(from));
                    assertThat(world.isThundering()).isEqualTo("thunder".equals(from));
                    assertThat(world.getWeatherDuration()).isEqualTo(11);
                    assertThat(world.getThunderDuration()).isEqualTo(12);
                    assertThat(world.getClearWeatherDuration()).isEqualTo(13);
                }
                org.bukkit.event.HandlerList.unregisterAll(listener);
            }
        }

        @Test
        @DisplayName("asking for the weather a world already has leaves its remaining duration alone")
        void sameWeatherKeepsItsDuration() {
            world.setClearWeatherDuration(1_000_000);
            assertThat(change("{\"target\":\"weather\",\"value\":\"clear\"}").get("status").getAsString())
                    .isEqualTo("ok");
            assertThat(world.getClearWeatherDuration()).isEqualTo(1_000_000);
        }

        @Test
        @DisplayName("a change that throws refuses only itself, without exception text")
        void throwingChangeIsContained() {
            world.replaceRule = "not a number";
            JsonObject payload = update("{\"target\":\"rule\",\"id\":\"" + TICKS + "\",\"value\":9}",
                    "{\"target\":\"pvp\",\"value\":false}");
            assertThat(codes(payload.getAsJsonObject("data").getAsJsonArray("results"))).containsExactly(null, null);
            assertThat(payload.get("status").getAsString()).isEqualTo("partial");
            assertThat(payload.toString()).doesNotContain("Cast").doesNotContain("not a number");
            assertThat(world.getPVP()).isFalse();
        }

        @Test
        @DisplayName("nothing touches the world before the server thread runs")
        void waitsForTheServerThread() {
            dispatch(frame("world.settings.update",
                    "{\"world\":\"world\",\"changes\":[{\"target\":\"pvp\",\"value\":false}]}"));
            assertThat(world.getPVP()).isTrue();
            assertThat(wire.frames()).isEmpty();
            mainThread.drain(server);
            assertThat(world.getPVP()).isFalse();
        }
    }

    @Nested
    @DisplayName("world.save")
    class Save {

        @Test
        @DisplayName("saves only this world, flushed, and answers once")
        void savesTheWorld() {
            PaperWorld other = PaperWorld.named("other");
            server.addWorld(other);
            assertThat(send("world.save", "{\"world\":\"world\"}").get("status").getAsString()).isEqualTo("ok");
            assertThat(world.saves).containsExactly(true);
            assertThat(other.saves).isEmpty();
            expiry.get().run();
            assertThat(wire.frames()).as("one answer").isEmpty();
            assertThat(audit).singleElement().satisfies(entry ->
                    assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.ALLOWED));
        }

        @Test
        @DisplayName("a save that outlives the deadline is answered as unfinished, never as saved")
        void slowSaveIsNotReportedAsSaved() {
            world.whileSaving = () -> expiry.get().run();
            JsonObject payload = send("world.save", "{\"world\":\"world\"}");
            assertThat(payload.get("code").getAsString()).isEqualTo("internal_error");
            assertThat(payload.get("message").getAsString()).isEqualTo(WorldSettingsHandler.SAVE_TIMED_OUT);
            assertThat(audit).extracting(RemoteActionLog.Entry::getVerdict).containsExactly(
                    RemoteActionLog.Verdict.UNKNOWN, RemoteActionLog.Verdict.ALLOWED);
        }

        @Test
        @DisplayName("a failing save is internal_error without exception text")
        void failingSave() {
            world.whileSaving = () -> {
                throw new IllegalStateException("disk secret");
            };
            JsonObject payload = send("world.save", "{\"world\":\"world\"}");
            assertThat(payload.get("code").getAsString()).isEqualTo("internal_error");
            assertThat(payload.toString()).doesNotContain("secret");
            assertThat(audit).singleElement().satisfies(entry ->
                    assertThat(entry.getVerdict()).isEqualTo(RemoteActionLog.Verdict.DENIED));
        }

        @Test
        @DisplayName("a server thread that takes no more work leaves no deadline to answer a second time")
        void rejectedByTheServerThread() {
            AgentMessageRouter router = new AgentMessageRouter("worlds:settings"::equals, name -> "off");
            router.register("world.save", new WorldSettingsHandler(work -> {
                throw new IllegalStateException("disabled");
            }, on::contains, audit::add, timers));
            router.dispatch(frame("world.save", "{\"world\":\"world\"}").toString(), channel);
            assertThat(wire.frames()).singleElement().satisfies(reply -> assertThat(
                    reply.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("internal_error"));
            verifyNoInteractions(timers);
        }

        @Test
        @DisplayName("a stopped timer still answers with the real outcome")
        void stoppedTimer() {
            doThrow(new RejectedExecutionException("stopping")).when(timers)
                    .schedule(any(Runnable.class), eq(25_000L), eq(TimeUnit.MILLISECONDS));
            assertThat(send("world.save", "{\"world\":\"world\"}").get("status").getAsString()).isEqualTo("ok");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"world.settings.get", "world.settings.update", "world.save"})
    @DisplayName("valid fixtures are answered; invalid ones are rejected before anything is scheduled")
    void fixtures(String type) {
        for (JsonObject valid : validFrames(type)) {
            valid.getAsJsonObject("payload").addProperty("world", "world");
            dispatch(valid);
            mainThread.drain(server);
            assertThat(wire.frames()).singleElement().satisfies(frame ->
                    assertThat(frame.get("type").getAsString()).isEqualTo(type + ".result"));
            wire.clear();
        }
        List<ContractFixtures.Fixture> invalid = ContractFixtures.invalidFrames(type);
        assertThat(invalid).isNotEmpty();
        List<JsonObject> rejected = new ArrayList<>();
        invalid.forEach(fixture -> rejected.add(fixture.frame()));
        rejected.add(frame(type, "{\"world\":\"" + "w".repeat(129) + "\"}"));
        rejected.add(frame(type, "{\"world\":\"world\",\"extra\":1}"));
        rejected.add(frame(type, "{\"world\":null}"));
        rejected.add(frame(type, "{\"world\":\"world\",\"changes\":[1]}"));
        rejected.add(frame(type, "{\"world\":\"world\",\"changes\":[{\"target\":\"time\",\"value\":24000}]}"));
        for (JsonObject frame : rejected) {
            assertThat(ContractSchemas.isValid(frame)).as(frame.toString()).isFalse();
            dispatch(frame);
            assertThat(mainThread.isEmpty()).isTrue();
            assertThat(wire.frames()).singleElement().satisfies(reply -> assertThat(
                    reply.getAsJsonObject("payload").get("code").getAsString()).isEqualTo("invalid_message"));
            wire.clear();
        }
    }

    // ---- support ----

    private static List<JsonObject> validFrames(String type) {
        List<JsonObject> frames = new ArrayList<>();
        String[] names = "world.settings.get".equals(type) ? new String[] {"basic", "at-limits"}
                : "world.save".equals(type) ? new String[] {"basic"} : new String[] {"every-target", "at-limits"};
        for (String name : names) {
            frames.add(ContractFixtures.object("fixtures/agent/" + type + "/valid/" + name + ".json"));
        }
        return frames;
    }

    private void add(String name, int initial, IntegerArgumentType argument) {
        rules.add(rule(name, initial, argument));
        world.added.put("test:" + name, initial);
        if (rangeToldBy == Teller.WORLD) {
            world.ruleTypes.put("test:" + name, new PaperWorld.RuleType(argument));
        }
    }

    private static String rule(String name, int value) {
        return "{\"target\":\"rule\",\"id\":\"test:" + name + "\",\"value\":" + value + "}";
    }

    /** From 1.21.11 a rule can tell its range; before that, and where the class of a rule is final, only the world can. */
    static Stream<Teller> ranges() {
        return Modifier.isFinal(GameRule.class.getModifiers()) ? Stream.of(Teller.WORLD) : Stream.of(Teller.values());
    }

    private void listen(Listener listener) {
        server.getPluginManager().registerEvents(listener, MockBukkit.createMockPlugin());
    }

    private void dispatch(JsonObject frame) {
        AgentMessageRouter router = new AgentMessageRouter("worlds:settings"::equals, name -> "off");
        WorldSettingsHandler handler = new WorldSettingsHandler(mainThread, on::contains, audit::add, timers,
                () -> rules);
        for (String type : new String[] {"world.settings.get", "world.settings.update", "world.save"}) {
            router.register(type, handler);
        }
        router.dispatch(frame.toString(), channel);
    }

    /** Sends one request, runs the server thread and returns the payload of the only reply. */
    private JsonObject send(String type, String payload) {
        dispatch(frame(type, payload));
        mainThread.drain(server);
        List<JsonObject> frames = wire.frames();
        wire.clear();
        assertThat(frames).hasSize(1);
        ContractSchemas.assertFrameValid(frames.get(0));
        assertThat(frames.get(0).get("type").getAsString()).isEqualTo(type + ".result");
        assertThat(frames.get(0).get("replyTo").getAsString()).isEqualTo(ID);
        return frames.get(0).getAsJsonObject("payload");
    }

    private JsonObject read() {
        return send("world.settings.get", "{\"world\":\"world\"}").getAsJsonObject("data");
    }

    private JsonObject update(String... changes) {
        return send("world.settings.update",
                "{\"world\":\"world\",\"changes\":[" + String.join(",", changes) + "]}");
    }

    private JsonObject change(String change) {
        return update(change);
    }

    private static void assertRefused(JsonObject payload, String code) {
        assertThat(payload.get("status").getAsString()).as(payload.toString()).isEqualTo("partial");
        JsonArray results = payload.getAsJsonObject("data").getAsJsonArray("results");
        assertThat(codes(results)).containsExactly(code);
        assertThat(results.get(0).getAsJsonObject().get("ok").getAsBoolean()).isFalse();
        assertThat(results.get(0).getAsJsonObject().get("message").getAsString()).isNotEmpty();
    }

    private static List<String> codes(JsonArray results) {
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) {
            codes.add(code(results, i));
        }
        return codes;
    }

    private static String code(JsonArray results, int index) {
        JsonElement code = results.get(index).getAsJsonObject().get("code");
        return code.isJsonNull() ? null : code.getAsString();
    }

    private static JsonObject rule(JsonObject data, String id) {
        for (JsonElement rule : data.getAsJsonArray("rules")) {
            if (id.equals(rule.getAsJsonObject().get("id").getAsString())) {
                return rule.getAsJsonObject();
            }
        }
        return null;
    }

    private static JsonObject frame(String type, String payload) {
        JsonObject frame = new JsonObject();
        frame.addProperty("v", 2);
        frame.addProperty("id", ID);
        frame.addProperty("type", type);
        frame.addProperty("ts", 1761274800000L);
        frame.add("payload", JsonParser.parseString(payload));
        return frame;
    }

    /** A rule shaped like the server's: its handle has the argument type {@code /gamerule} parses the value with. */
    @SuppressWarnings("unchecked")
    private GameRule<Integer> rule(String name, int initial, IntegerArgumentType argument) {
        var settings = withSettings().stubOnly().defaultAnswer(call -> switch (call.getMethod().getName()) {
            case "getKey" -> new NamespacedKey("test", name);
            case "getName" -> "test:" + name;
            case "getType" -> Integer.class;
            case "getDefaultValue" -> initial;
            case "getHandle" -> new Handle(rangeToldBy == Teller.WRAPPED ? new Wrapper(new Wrapped(argument)) : argument);
            default -> RETURNS_DEFAULTS.answer(call);
        });
        return mock(GameRule.class, rangeToldBy == Teller.WORLD ? settings : settings.extraInterfaces(WithHandle.class));
    }

    private boolean pvpIsARule() {
        return rules.stream().map(Platform::ruleId).anyMatch("minecraft:pvp"::equals);
    }

    public interface WithHandle {
        Handle getHandle();
    }

    public record Handle(ArgumentType<?> argument) { }

    /** Who tells the range; from 26.4 the rule does, with the argument type inside an argument of the server's own. */
    enum Teller { WORLD, RULE, WRAPPED }

    public record Wrapper(Wrapped argument) implements ArgumentType<Integer> {
        @Override
        public Integer parse(StringReader reader) {
            throw new UnsupportedOperationException();
        }
    }

    public static final class Wrapped extends HasOriginal {
        Wrapped(ArgumentType<?> original) {
            super(original);
        }
    }

    public abstract static class HasOriginal {
        private final ArgumentType<?> original;

        HasOriginal(ArgumentType<?> original) {
            this.original = original;
        }
    }

    private static final class CancelWeather implements Listener {
        private final boolean storm;
        private final boolean thunder;

        CancelWeather(boolean storm, boolean thunder) {
            this.storm = storm;
            this.thunder = thunder;
        }

        @EventHandler
        public void onStorm(WeatherChangeEvent event) {
            event.setCancelled(storm);
        }

        @EventHandler
        public void onThunder(ThunderChangeEvent event) {
            event.setCancelled(thunder);
        }
    }
}
