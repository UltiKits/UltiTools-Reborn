package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.toggles.TreeFeatures;
import com.ultikits.testfixtures.toggles.TreeModule;
import com.ultikits.testfixtures.toggles.TreePlugin;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.RelationalTestEngines;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.services.PlayerToggle;
import com.ultikits.ultitools.services.PlayerToggle.Reason;
import com.ultikits.ultitools.services.PlayerToggles;
import com.ultikits.ultitools.text.Text;
import com.ultikits.ultitools.utils.ReflectionUtil;
import com.ultikits.ultitools.utils.TestHelper;
import com.zaxxer.hikari.HikariDataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result;
import org.bukkit.event.player.PlayerJoinEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.MockedStatic;

/** {@link PlayerToggles} on the real JSON and SQLite stores and, when configured, on real MySQL. */
@Timeout(60)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@DisplayName("Players keep what they chose for each toggle")
class PlayerTogglesTest {
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-0000000a11ce");

    @SuppressWarnings("PMD.AbstractClassWithoutAbstractMethod")
    abstract static class Harness {
        @TempDir Path temporary;
        ServerMock server;
        UltiTools framework;
        ManualScheduler.Engine clock;
        final List<Running> servers = new ArrayList<>();
        final List<LogRecord> log = new ArrayList<>();
        private MockedStatic<UltiTools> singleton;
        private final Handler capture = new Handler() {
            @Override public void publish(LogRecord entry) { synchronized (log) { log.add(entry); } }
            @Override public void flush() { /* Records are stored directly. */ }
            @Override public void close() { /* Nothing to release. */ }
        };

        /** One simulated server. */
        record Running(DataStore store, PlayerDataManager data, PlayerToggleManager toggles) { }

        /** A store as another process would open it: nothing is shared but the stored data. */
        abstract DataStore openStore();

        @BeforeEach
        void setUpServer() throws ReflectiveOperationException {
            server = MockBukkit.mock();
            clock = new ManualScheduler.Engine();
            FrameworkScheduling.install(clock.scheduler("UltiTools"));
            framework = mock(UltiTools.class);
            when(framework.isEnabled()).thenReturn(true);
            when(framework.getName()).thenReturn("UltiTools");
            when(framework.getDataFolder()).thenReturn(temporary.toFile());
            when(framework.getConfig()).thenReturn(new YamlConfiguration());
            when(framework.getLogger()).thenReturn(Bukkit.getLogger());
            var loader = MockBukkit.createMockPlugin().getPluginLoader();
            when(framework.getPluginLoader()).thenReturn(loader);
            when(framework.getServer()).thenReturn(server);
            singleton = mockStatic(UltiTools.class, CALLS_REAL_METHODS);
            setInstance(framework);
            singleton.when(UltiTools::getPluginVersion).thenReturn(71400);
            Bukkit.getLogger().addHandler(capture);
        }

        @AfterEach
        void tearDownServer() throws ReflectiveOperationException {
            List.copyOf(servers).forEach(this::stop);
            FrameworkScheduling.uninstall(clock.scheduler("UltiTools"));
            clock.close();
            Bukkit.getLogger().removeHandler(capture);
            singleton.close();
            setInstance(null);
            MockBukkit.unmock();
        }

        /** A static mock would only be seen by the test's own thread. */
        private static void setInstance(UltiTools instance) throws ReflectiveOperationException {
            var field = UltiTools.class.getDeclaredField("ultiTools");
            field.setAccessible(true); // NOPMD - the framework has no public way to replace its instance
            field.set(null, instance);
        }

        Running start() {
            return start(openStore());
        }

        Running start(DataStore store) {
            when(framework.getDataStore()).thenReturn(store);
            PlayerDataManager data = new PlayerDataManager();
            Bukkit.getPluginManager().registerEvents(data, framework);
            Running running = new Running(store, data, new PlayerToggleManager(data));
            Bukkit.getPluginManager().registerEvents(running.toggles, framework);
            servers.add(running);
            return running;
        }

        /** The last steps of a server stop. */
        void stop(Running running) {
            HandlerList.unregisterAll(running.data);
            HandlerList.unregisterAll(running.toggles);
            running.toggles.close();
            running.store.destroyAllOperators();
            servers.remove(running);
        }

        /** Runs server ticks until the future is complete. */
        <T> T await(CompletableFuture<T> future) {
            awaitUntil(future::isDone);
            return future.join();
        }

        void awaitUntil(BooleanSupplier reached) {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!reached.getAsBoolean() && System.nanoTime() < deadline) {
                clock.advanceTicks(1);
                try {
                    Thread.sleep(2);
                } catch (InterruptedException interrupted) {
                    throw new IllegalStateException(interrupted);
                }
            }
            assertThat(reached.getAsBoolean()).isTrue();
        }

        /** Waits until the player's row was read. */
        PlayerMock join(PlayerToggle toggle) {
            PlayerMock player = new PlayerMock(server, "Alice", ALICE);
            server.addPlayer(player);
            awaitUntil(() -> toggle.reason(player) != Reason.UNAVAILABLE);
            return player;
        }

        static PlayerToggle toggle(Running running, String module, String id, BooleanSupplier byDefault) {
            return running.toggles.serviceFor(true, module).define(id, Text.plain(id), byDefault).register();
        }

        DataOperator<PlayerToggleRow> rows(Running running) {
            return running.store.getOperator(
                    new DataScope("UltiTools", temporary.toFile(), Set.of(PlayerToggleRow.class)), PlayerToggleRow.class);
        }

        /** Written with literals: this is the published format, so never adapt it to a code change. */
        void write(Running running, int format, String choices) throws ReflectiveOperationException {
            PlayerToggleRow row = new PlayerToggleRow();
            row.setId("00000000-0000-0000-0000-0000000a11ce");
            set(row, "format", format);
            set(row, "choices", choices);
            rows(running).insert(row);
        }

        private static void set(PlayerToggleRow row, String field, Object value) throws ReflectiveOperationException {
            var column = PlayerToggleRow.class.getDeclaredField(field);
            column.setAccessible(true); // NOPMD - the literals must not go through the code under test
            column.set(row, value);
        }

        String stored(Running running) {
            return rows(running).getById(ALICE.toString()).getChoices();
        }

        List<String> warnings() {
            synchronized (log) {
                return log.stream().filter(entry -> entry.getLevel().equals(Level.WARNING)).map(LogRecord::getMessage).toList();
            }
        }
    }

    abstract static class Contract extends Harness {
        @Test
        void onlyAPlayerWhoNeverChoseFollowsTheDefaultAndAChoiceSurvivesARestart() {
            boolean[] byDefault = {true};
            Running first = start();
            PlayerToggle fell = toggle(first, "Trees", "fell-tree", () -> byDefault[0]);
            PlayerToggle glow = toggle(first, "Trees", "glow", () -> byDefault[0]);
            PlayerMock alice = join(fell);
            assertThat(fell.isOn(alice)).isTrue();
            assertThat(fell.reason(alice)).isEqualTo(Reason.DEFAULT);

            await(fell.choose(ALICE, true));
            byDefault[0] = false;
            assertThat(fell.isOn(alice)).isTrue();
            assertThat(fell.reason(alice)).isEqualTo(Reason.CHOSEN);
            assertThat(glow.isOn(alice)).isFalse();
            await(fell.choose(ALICE, false));
            assertThat(fell.isOn(alice)).isFalse();

            stop(first);
            byDefault[0] = true;
            Running second = start();
            PlayerToggle again = toggle(second, "Trees", "fell-tree", () -> byDefault[0]);
            awaitUntil(() -> again.reason(alice) != Reason.UNAVAILABLE);
            assertThat(again.isOn(alice)).isFalse();
            assertThat(again.reason(alice)).isEqualTo(Reason.CHOSEN);
        }

        @Test
        void anOfflinePlayerCanBeAskedAndChanged() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            assertThat(await(fell.storedChoice(ALICE))).isEmpty();
            await(fell.choose(ALICE, false));
            assertThat(await(fell.storedChoice(ALICE))).contains(false);
            assertThat(fell.id()).isEqualTo("module:Trees/fell-tree");
            assertThat(stored(servers.getFirst())).isEqualTo("{\"module:Trees/fell-tree\":\"off\"}");
        }

        @Test
        void entriesAndValuesThatNobodyKnowsAreKept() throws Exception {
            Running running = start();
            write(running, 1, "{\"module:Gone/x\":\"friends\",\"module:Trees/fell-tree\":\"on\",\"module:Gone/y\":{\"a\":[1.50,null]}}");
            PlayerToggle fell = toggle(running, "Trees", "fell-tree", () -> false);
            PlayerMock alice = join(fell);
            assertThat(fell.isOn(alice)).isTrue();

            await(fell.choose(ALICE, false));

            assertThat(stored(running)).isEqualTo(
                    "{\"module:Gone/x\":\"friends\",\"module:Trees/fell-tree\":\"off\",\"module:Gone/y\":{\"a\":[1.50,null]}}");
        }

        @Test
        void aRowHoldsMoreChoicesThanADefaultColumn() {
            Running running = start();
            List<PlayerToggle> toggles = IntStream.range(0, 200)
                    .mapToObj(i -> toggle(running, "Trees" + i, "a-toggle-with-a-rather-long-id", () -> false)).toList();
            for (PlayerToggle toggle : toggles) { await(toggle.choose(ALICE, true)); }
            assertThat(stored(running)).hasSizeGreaterThan(9000);
            assertThat(await(toggles.getFirst().storedChoice(ALICE))).contains(true);
            assertThat(await(toggles.getLast().storedChoice(ALICE))).contains(true);
        }

        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
            "2|{\"module:Trees/fell-tree\":\"on\"}|its format is 2 and this version reads 1",
            "1|{\"module:Trees/fell-tree\":\"on|its choices are not valid JSON",
            "1|[]|its choices are not a JSON object"})
        void aRowThatThisVersionCannotReadCountsAsUnknownAndStaysAsItIs(int format, String choices, String problem) throws Exception {
            Running running = start();
            write(running, format, choices);
            PlayerToggle fell = toggle(running, "Trees", "fell-tree", () -> false);
            PlayerToggle lock = running.toggles.serviceFor(true, "Chests").define("auto-lock", Text.plain("Lock"), () -> false)
                    .whenUnavailable(true).register();
            PlayerMock alice = new PlayerMock(server, "Alice", ALICE);
            server.addPlayer(alice);
            awaitUntil(() -> {
                fell.isOn(alice);
                return !warnings().isEmpty();
            });

            assertThat(fell.reason(alice)).isEqualTo(Reason.UNAVAILABLE);
            assertThat(fell.isOn(alice)).isFalse();
            assertThat(lock.isOn(alice)).isTrue();
            // Once, although it was asked several times and by two toggles.
            assertThat(warnings()).singleElement().asString().contains(ALICE.toString(), "ultitools_player_toggles", problem);
            CompletableFuture<Void> change = fell.choose(ALICE, true);
            awaitUntil(change::isDone);
            assertThatThrownBy(change::get).hasRootCauseInstanceOf(DataAccessException.class).hasMessageContaining(problem);
            CompletableFuture<Optional<Boolean>> read = fell.storedChoice(ALICE);
            awaitUntil(read::isDone);
            assertThatThrownBy(read::get).hasRootCauseInstanceOf(DataAccessException.class).hasMessageContaining(problem);
            assertThat(rows(running).getById(ALICE.toString()).getFormat()).isEqualTo(format);
            assertThat(stored(running)).isEqualTo(choices);
        }

        @Test
        void aValueOfALaterVersionIsUnknownUntilThePlayerChoosesAgain() throws Exception {
            Running running = start();
            write(running, 1, "{\"module:Trees/fell-tree\":\"friends\"}");
            PlayerToggle fell = toggle(running, "Trees", "fell-tree", () -> true);
            PlayerToggle other = toggle(running, "Trees", "glow", () -> true);
            PlayerMock alice = join(other);
            assertThat(fell.reason(alice)).isEqualTo(Reason.UNAVAILABLE);
            await(fell.choose(ALICE, false));
            assertThat(fell.isOn(alice)).isFalse();
            assertThat(fell.reason(alice)).isEqualTo(Reason.CHOSEN);
        }
    }

    /** The JSON store belongs to one process; two processes can open the same database. */
    abstract static class DatabaseContract extends Contract {
        @Test
        void twoServersThatChangeDifferentTogglesKeepBoth() {
            Running first = start();
            PlayerToggle fell = toggle(first, "Trees", "fell-tree", () -> false);
            Running second = start();
            PlayerToggle glow = toggle(second, "Trees", "glow", () -> false);
            PlayerMock alice = join(fell);
            awaitUntil(() -> glow.reason(alice) != Reason.UNAVAILABLE);

            // Both servers still have the copy from the join, so each of them starts from an old one.
            await(fell.choose(ALICE, true));
            await(glow.choose(ALICE, true));

            assertThat(stored(first)).isEqualTo("{\"module:Trees/fell-tree\":\"on\",\"module:Trees/glow\":\"on\"}");
        }

        @Test
        void aChoiceSurvivesAKilledServer() {
            Running killed = start();
            await(toggle(killed, "Trees", "fell-tree", () -> true).choose(ALICE, false));

            assertThat(await(toggle(start(), "Trees", "fell-tree", () -> true).storedChoice(ALICE))).contains(false);
        }
    }

    @Nested
    class Json extends Contract {
        @Override DataStore openStore() { return new JsonStore(temporary.resolve("data").toString()); }
    }

    @Nested
    class Sqlite extends DatabaseContract {
        @Override DataStore openStore() { return new SQLiteDataStore(); }
    }

    /** One pool per simulated server, wired like the production store. */
    private static final class MysqlStore implements DataStore {
        private final HikariDataSource pool = RelationalTestEngines.realMysql();
        private DataOperator<?> operator;

        @Override public String getStoreType() { return "mysql"; }
        @Override @SuppressWarnings("unchecked")
        public synchronized <T extends BaseDataEntity<String>> DataOperator<T> getOperatorUnchecked(DataScope scope, Class<T> type) {
            if (operator == null) {
                MysqlDataOperator<T> created = new MysqlDataOperator<>(pool, type);
                created.setTransactionManager(new DataSourceTransactionManager(pool));
                operator = created;
            }
            return (DataOperator<T>) operator;
        }
        @Override public void destroyAllOperators() { pool.close(); }
    }

    @Nested
    @DisplayName("Real MySQL (throwaway local database)")
    @EnabledIfSystemProperty(named = RelationalTestEngines.MYSQL_URL_PROPERTY, matches = ".+")
    class RealMysql extends DatabaseContract {
        @BeforeEach
        void drop() throws SQLException {
            try (HikariDataSource pool = RelationalTestEngines.realMysql()) {
                RelationalTestEngines.dropTableIfExists(pool, "ultitools_player_toggles");
            }
        }

        @Override DataStore openStore() { return new MysqlStore(); }
    }

    /** What decides an answer, and what the storage does wrong; independent of the backend. */
    @Nested
    class Answers extends Harness {
        private final SQLiteDataStore sqlite = new SQLiteDataStore();
        private volatile boolean refusingTables;
        private volatile boolean refusingReads;
        private final AtomicInteger refused = new AtomicInteger();
        private final AtomicInteger reads = new AtomicInteger();
        private volatile CountDownLatch slowRead = new CountDownLatch(0);

        /** SQLite behind a store that can fail, as a database that is down. */
        @Override
        DataStore openStore() {
            return new DataStore() {
                @Override public String getStoreType() { return "sqlite"; }
                @Override public void destroyAllOperators() { sqlite.destroyAllOperators(); }
                @Override
                @SuppressWarnings("unchecked")
                public <T extends BaseDataEntity<String>> DataOperator<T> getOperatorUnchecked(DataScope scope, Class<T> type) {
                    if (refusingTables) { throw down(); }
                    DataOperator<T> real = sqlite.getOperatorUnchecked(scope, type);
                    return (DataOperator<T>) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{DataOperator.class},
                            (proxy, method, arguments) -> {
                                if (refusingReads) {
                                    refused.incrementAndGet();
                                    throw down();
                                }
                                if ("getById".equals(method.getName())) {
                                    reads.incrementAndGet();
                                    slowRead.await();
                                }
                                try {
                                    return method.invoke(real, arguments);
                                } catch (InvocationTargetException failure) {
                                    throw failure.getCause();
                                }
                            });
                }
            };
        }

        private static DataAccessException down() {
            return new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "storage is down");
        }

        @ParameterizedTest
        @CsvSource({
            // permission, chosen, default, whenUnavailable -> on, reason
            "missing,, true, true, false, NO_PERMISSION",
            "missing, true, true, true, false, NO_PERMISSION",
            "granted, true, false,, true, CHOSEN",
            "granted, false, true, true, false, CHOSEN",
            "granted,, true, false, true, DEFAULT",
            ", false, true, true, false, CHOSEN",
            ",, false, true, false, DEFAULT"})
        void theFirstRuleThatAppliesDecides(String permission, Boolean chosen, boolean byDefault, Boolean whenUnavailable,
                boolean on, Reason reason) {
            Running running = start();
            PlayerToggles.Builder definition = running.toggles.serviceFor(false, "Trees")
                    .define("fell-tree", Text.plain("Fell"), () -> byDefault);
            if (permission != null) { definition.permission("trees.fell"); }
            if (whenUnavailable != null) { definition.whenUnavailable(whenUnavailable); }
            PlayerToggle fell = definition.register();
            PlayerMock alice = join(toggle(running, "Other", "read", () -> true));
            if ("granted".equals(permission)) { alice.addAttachment(MockBukkit.createMockPlugin("Permissions"), "trees.fell", true); }
            if (chosen != null) { await(fell.choose(ALICE, chosen)); }

            assertThat(fell.isOn(alice)).isEqualTo(on);
            assertThat(fell.reason(alice)).isEqualTo(reason);
        }

        @ParameterizedTest
        @CsvSource({"true,, true", "false,, false", "true, false, false", "false, true, true"})
        void anUnknownChoiceFollowsTheAuthorsAnswerForThatOrElseTheDefault(boolean byDefault, Boolean whenUnavailable, boolean on) {
            Running running = start();
            PlayerToggles.Builder definition = running.toggles.serviceFor(true, "Trees")
                    .define("fell-tree", Text.plain("Fell"), () -> byDefault);
            if (whenUnavailable != null) { definition.whenUnavailable(whenUnavailable); }
            PlayerToggle fell = definition.register();
            await(fell.choose(ALICE, !on));
            refusingReads = true;
            PlayerMock alice = new PlayerMock(server, "Alice", ALICE);
            server.addPlayer(alice);
            awaitUntil(() -> refused.get() > 0);

            assertThat(fell.reason(alice)).isEqualTo(Reason.UNAVAILABLE);
            assertThat(fell.isOn(alice)).isEqualTo(on);
            CompletableFuture<Void> change = fell.choose(ALICE, on);
            awaitUntil(change::isDone);
            assertThat(change).isCompletedExceptionally();

            refusingReads = false;
            awaitUntil(() -> fell.reason(alice) != Reason.UNAVAILABLE);
            assertThat(fell.isOn(alice)).isNotEqualTo(on);
        }

        @Test
        void aTableThatCannotBeOpenedStopsNobodyAndIsTriedAgain() {
            refusingTables = true;
            Running running = start();
            PlayerToggle fell = toggle(running, "Trees", "fell-tree", () -> true);
            PlayerToggle glow = toggle(running, "Trees", "glow", () -> false);
            PlayerMock alice = new PlayerMock(server, "Alice", ALICE);
            server.addPlayer(alice);
            clock.advanceTicks(20 * 60);

            assertThat(fell.reason(alice)).isEqualTo(Reason.UNAVAILABLE);
            assertThat(fell.isOn(alice)).isTrue();
            assertThat(glow.isOn(alice)).isFalse();
            assertThat(fell.choose(ALICE, false)).isCompletedExceptionally();
            assertThat(fell.storedChoice(ALICE)).isCompletedExceptionally();
            assertThat(warnings()).singleElement().asString().contains("ultitools_player_toggles");

            refusingTables = false;
            awaitUntil(() -> fell.reason(alice) == Reason.DEFAULT);
            await(fell.choose(ALICE, false));
            assertThat(fell.isOn(alice)).isFalse();
        }

        /** Only the first half of joining. {@code server.addPlayer} runs both halves, as Paper does. */
        private Result login(Result before) { return login(before, ALICE); }

        private Result login(Result before, UUID id) {
            var event = new AsyncPlayerPreLoginEvent("Player", InetAddress.getLoopbackAddress(), id);
            event.setLoginResult(before);
            CompletableFuture.runAsync(() -> Bukkit.getPluginManager().callEvent(event)).join();
            return event.getLoginResult();
        }

        /** Runs {@code join} and returns what a listener of the join is told. No scheduler task runs meanwhile. */
        private String answerInJoinListener(PlayerToggle toggle, Runnable join) {
            List<String> answers = new ArrayList<>();
            Listener listener = new Listener() { };
            Bukkit.getPluginManager().registerEvent(PlayerJoinEvent.class, listener, EventPriority.NORMAL, (same, event) -> {
                Player player = ((PlayerJoinEvent) event).getPlayer();
                answers.add(toggle.isOn(player) + " " + toggle.reason(player));
            }, framework);
            join.run();
            HandlerList.unregisterAll(listener);
            assertThat(answers).hasSize(1);
            return answers.getFirst();
        }

        private void loginAndJoin() { server.addPlayer(new PlayerMock(server, "Alice", ALICE)); }

        private void joinAfterLogin() {
            Bukkit.getPluginManager().callEvent(new PlayerJoinEvent(new PlayerMock(server, "Alice", ALICE), Component.empty()));
        }

        @Test
        void aJoinListenerIsToldWhatThePlayerChose() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            await(fell.choose(ALICE, false));
            assertThat(answerInJoinListener(fell, this::loginAndJoin)).isEqualTo("false CHOSEN");
        }

        @Test
        void aChoiceMadeBetweenLoginAndJoinIsNotLost() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            login(Result.ALLOWED);
            await(fell.choose(ALICE, false));
            assertThat(answerInJoinListener(fell, this::joinAfterLogin)).isEqualTo("false CHOSEN");
        }

        @Test
        void joiningAgainWhileStillOnlineAlsoTellsTheListener() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            PlayerMock before = join(fell);
            login(Result.ALLOWED);
            // Paper disconnects the older connection after the login of the new one.
            before.disconnect();
            assertThat(fell.reason(before)).isEqualTo(Reason.UNAVAILABLE);
            assertThat(answerInJoinListener(fell, this::joinAfterLogin)).isEqualTo("true DEFAULT");
        }

        @Test
        void theSettingsPageOfTheOlderConnectionAndTheLoginDoNotUndoAChoice() {
            Running running = start();
            PlayerToggle fell = toggle(running, "Trees", "fell-tree", () -> true);
            clock.advanceTicks(1); // Registering the first toggle looks for online players one tick later.
            PlayerMock before = join(fell);
            login(Result.ALLOWED);
            await(running.toggles.reread(ALICE)); // Opening the page reads the row again.
            await(fell.choose(ALICE, false));
            assertThat(fell.reason(before)).isEqualTo(Reason.CHOSEN);
            before.disconnect();
            assertThat(answerInJoinListener(fell, this::joinAfterLogin)).isEqualTo("false CHOSEN");

            await(fell.choose(ALICE, true));
            await(running.toggles.reread(ALICE));
            assertThat(fell.reason(before)).isEqualTo(Reason.CHOSEN);
            assertThat(fell.isOn(before)).isTrue();
        }

        @Test
        void aPlayerWhoseChoicesCannotBeReadIsStillLetIn() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            await(fell.choose(ALICE, false));
            refusingReads = true;
            assertThat(login(Result.ALLOWED)).isEqualTo(Result.ALLOWED);
            assertThat(answerInJoinListener(fell, this::loginAndJoin)).isEqualTo("true UNAVAILABLE");
            refusingReads = false;
            awaitUntil(() -> fell.reason(server.getPlayer(ALICE)) == Reason.CHOSEN);
        }

        @Test
        void aSlowReadHoldsThePlayerUpForTwoSeconds() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            await(fell.choose(ALICE, false));
            CountDownLatch answered = new CountDownLatch(1);
            slowRead = answered;
            long start = System.nanoTime();
            assertThat(login(Result.ALLOWED)).isEqualTo(Result.ALLOWED);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isBetween(Duration.ofSeconds(2), Duration.ofSeconds(8));
            assertThat(answerInJoinListener(fell, this::joinAfterLogin)).isEqualTo("true UNAVAILABLE");
            answered.countDown();
            awaitUntil(() -> fell.reason(new PlayerMock(server, "Alice", ALICE)) == Reason.CHOSEN);
        }

        private static long readers() {
            return Thread.getAllStackTraces().keySet().stream().filter(thread -> "UltiTools player data".equals(thread.getName())).count();
        }

        /** Runs {@code work} and returns how often the log said that choices are not read before the join. */
        private static int reportsDuring(Runnable work) {
            AtomicInteger reports = new AtomicInteger();
            Logger logger = Logger.getLogger("com.ultikits.ultitools.playerdata.internal.StoredPlayerData");
            Handler counter = new Handler() {
                @Override public void publish(LogRecord entry) {
                    if (entry.getMessage().contains("logging in")) { reports.incrementAndGet(); }
                }
                @Override public void flush() { /* Nothing is buffered. */ }
                @Override public void close() { /* Nothing to release. */ }
            };
            logger.addHandler(counter);
            try {
                work.run();
            } finally {
                logger.removeHandler(counter);
            }
            return reports.get();
        }

        @Test
        void manyLoginsAtOnceShareAFewReadsAndNobodyWaitsForATurn() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            await(fell.choose(ALICE, false));
            int before = reads.get();
            long threads = readers();
            CountDownLatch answered = new CountDownLatch(1);
            slowRead = answered;
            List<CompletableFuture<Result>> logins = new ArrayList<>();
            int reports = reportsDuring(() -> {
                for (int player = 0; player < 300; player++) {
                    UUID id = new UUID(7, player);
                    CompletableFuture<Result> login = new CompletableFuture<>();
                    Thread.startVirtualThread(() -> login.complete(login(Result.ALLOWED, id)));
                    logins.add(login);
                }
                assertThat(logins).allSatisfy(login -> assertThat(login.join()).isEqualTo(Result.ALLOWED));
                assertThat(readers() - threads).isLessThanOrEqualTo(4);
                assertThat(reads.get() - before).isEqualTo(4);

                long start = System.nanoTime();
                assertThat(login(Result.ALLOWED)).isEqualTo(Result.ALLOWED);
                assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
            });
            assertThat(reports).isEqualTo(1);

            answered.countDown();
            awaitUntil(() -> readers() <= threads);
            assertThat(answerInJoinListener(fell, this::loginAndJoin)).isEqualTo("false CHOSEN");
        }

        @Test
        void onlyAThousandPlayersWhoNeverJoinAreKept() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            for (int player = 0; player < 1100; player++) {
                assertThat(login(Result.ALLOWED, new UUID(7, player))).isEqualTo(Result.ALLOWED);
            }
            assertThat(reads).hasValue(1000);
            assertThat(answerInJoinListener(fell, this::loginAndJoin)).isEqualTo("true UNAVAILABLE");
            ((PlayerMock) server.getPlayer(ALICE)).disconnect();
            clock.advanceTicks(20 * 60 * 20);
            assertThat(answerInJoinListener(fell, this::loginAndJoin)).isEqualTo("true DEFAULT");
        }

        private int plannedTasks() { return ((List<?>) ReflectionUtil.getFieldValue(clock, "tasks")).size(); }

        @Test
        void loggingInAgainAndAgainPlansOneCleanup() {
            toggle(start(), "Trees", "fell-tree", () -> true);
            login(Result.ALLOWED);
            clock.advanceTicks(1);
            int planned = plannedTasks();
            for (int again = 0; again < 20; again++) { login(Result.ALLOWED); }
            clock.advanceTicks(1);
            assertThat(plannedTasks()).isEqualTo(planned);
        }

        @Test
        void whatWasReadIsDroppedWhenThePlayerNeverJoins() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> true);
            login(Result.ALLOWED);
            clock.advanceTicks(20 * 60 * 20);
            assertThat(answerInJoinListener(fell, this::joinAfterLogin)).isEqualTo("true UNAVAILABLE");
        }

        @Test
        void nothingIsReadForARefusedPlayerOrWithoutAToggle() {
            Running running = start();
            PlayerToggleManager.Owned trees = running.toggles.serviceFor(true, "Trees");
            login(Result.ALLOWED);
            trees.define("fell-tree", Text.plain("Fell"), () -> true).register();
            assertThat(login(Result.KICK_BANNED)).isEqualTo(Result.KICK_BANNED);
            assertThat(reads).hasValue(0);
            login(Result.ALLOWED);
            assertThat(reads).hasValue(1);
            trees.withdraw();
            login(Result.ALLOWED);
            assertThat(reads).hasValue(1);
        }

        @Test
        void aDefaultThatThrowsReachesTheAuthorAlsoWhileTheChoiceIsUnknown() {
            PlayerToggle fell = toggle(start(), "Trees", "fell-tree", () -> { throw new IllegalStateException("not configured"); });
            PlayerMock alice = new PlayerMock(server, "Alice", ALICE);
            assertThatThrownBy(() -> fell.isOn(alice)).isInstanceOf(IllegalStateException.class).hasMessage("not configured");
            PlayerMock online = join(fell);
            assertThatThrownBy(() -> fell.isOn(online)).isInstanceOf(IllegalStateException.class).hasMessage("not configured");
        }

        @Test
        void otherThreadsCanAsk() throws Exception {
            PlayerToggle fell = running().define("fell-tree", Text.plain("Fell"), () -> true).permission("trees.fell").register();
            PlayerMock alice = join(toggle(servers.getFirst(), "Other", "read", () -> true));
            assertThat(CompletableFuture.supplyAsync(() -> fell.isOn(alice) + " " + fell.reason(alice)).get())
                    .isEqualTo("false NO_PERMISSION");
        }

        private PlayerToggles running() { return start().toggles.serviceFor(true, "Trees"); }

        @ParameterizedTest
        @ValueSource(strings = {"", "Fell", "fell.tree", "fell/tree", "fell tree",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
        void anIdOfAnotherFormIsRefused(String id) {
            PlayerToggles toggles = running();
            assertThatThrownBy(() -> toggles.define(id, Text.plain("Fell"), () -> true))
                    .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("'" + id + "' of module:Trees");
        }

        @Test
        void aBlankPermissionAndASecondToggleWithTheSameIdAreRefused() {
            PlayerToggles toggles = running();
            PlayerToggles.Builder fell = toggles.define("fell-tree", Text.plain("Fell"), () -> true);
            assertThatThrownBy(() -> fell.permission(" ")).isInstanceOf(IllegalArgumentException.class);
            fell.register();
            assertThatThrownBy(fell::register).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("module:Trees").hasMessageContaining("fell-tree");
            assertThat(servers.getFirst().toggles.registered()).hasSize(1);
        }
    }

    /** Both kinds of consumer, written with public API only. */
    @Nested
    class Injected extends Harness {
        private PluginManager plugins;
        private Running running;

        @Override DataStore openStore() { return new SQLiteDataStore(); }

        @BeforeEach
        void wire() {
            DependenceManagers dependencies = mock(DependenceManagers.class);
            when(dependencies.getContext()).thenReturn(new SimpleContainer());
            when(framework.getDependenceManagers()).thenReturn(dependencies);
            when(framework.getConfigManager()).thenReturn(mock(ConfigManager.class));
            when(framework.getCommandManager()).thenReturn(mock(CommandManager.class));
            when(framework.getListenerManager()).thenReturn(mock(ListenerManager.class));
            DataStore store = openStore();
            when(framework.getDataStore()).thenReturn(store);
            plugins = new PluginManager();
            when(framework.getPluginManager()).thenReturn(plugins);
            MockBukkit.createMockPlugin("UltiTools");
            PluginManager.moduleLifecycle().registerPlayerQuitListener(plugins);
            running = new Running(store, plugins.playerData, plugins.playerToggles);
            servers.add(running);
        }

        @AfterEach
        void forget() {
            TreeFeatures.latest = null;
            TreeFeatures.flying = null;
            TreeFeatures.CLEANUP.clear();
        }

        private Runnable attach(boolean moduleHost) {
            if (moduleHost) { return attachModule("1.0.0"); }
            var plugin = MockBukkit.loadSimple(TreePlugin.class);
            UltiToolsAPI.connect(plugin);
            return () -> UltiToolsAPI.disconnect(plugin);
        }

        private Runnable attachModule(String version) {
            TreeModule module = new TreeModule(temporary, version, true);
            assertThat(plugins.register(module)).isTrue();
            return () -> plugins.unregister(module);
        }

        private List<String> ids() {
            return running.toggles.registered().stream().map(PlayerToggle::id).toList();
        }

        @Test
        void bothKindsOfOwnerUseTheSameIdWithoutMeetingAndWithdrawOnlyTheirOwn() {
            Runnable unload = attach(true);
            PlayerToggle ofModule = TreeFeatures.latest.fell;
            Runnable disconnect = attach(false);
            PlayerToggle ofPlugin = TreeFeatures.latest.fell;
            PlayerMock alice = join(ofModule);
            await(ofModule.choose(ALICE, false));
            assertThat(ofModule.isOn(alice)).isFalse();
            assertThat(ofPlugin.isOn(alice)).isTrue();
            assertThat(ids()).containsExactly("module:Trees/fell-tree", "module:Trees/fly",
                    "plugin:TreePlugin/fell-tree", "plugin:TreePlugin/fly");

            unload.run();
            assertThat(ids()).containsExactly("plugin:TreePlugin/fell-tree", "plugin:TreePlugin/fly");
            disconnect.run();
            assertThat(ids()).isEmpty();
            // Its owner is gone, but the choice is kept for the next start.
            assertThat(stored(running)).isEqualTo("{\"module:Trees/fell-tree\":\"off\"}");
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void theChoicesOfAPlayerAreKnownWhenThePlayerJoins(boolean moduleHost) {
            Runnable detach = attach(moduleHost);
            PlayerMock alice = new PlayerMock(server, "Alice", ALICE);
            server.addPlayer(alice);
            // No scheduler task has run since.
            assertThat(TreeFeatures.latest.fell.reason(alice)).isEqualTo(Reason.DEFAULT);
            detach.run();
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void cleanupCodeStillLearnsWhatThePlayerChose(boolean moduleHost) {
            Runnable detach = attach(moduleHost);
            TreeFeatures features = TreeFeatures.latest;
            TreeFeatures.flying = join(features.fly);
            await(features.fly.choose(ALICE, true));

            detach.run();
            features.cleanUp("onDisable");

            assertThat(TreeFeatures.CLEANUP).containsExactlyElementsOf(moduleHost
                    ? List.of("onUnregister: land", "@PreDestroy: land", "onDisable: land")
                    : List.of("@PreDestroy: land", "onDisable: land"));
            assertThatThrownBy(() -> features.toggles.define("late", Text.plain("Late"), () -> true).register())
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("was unloaded");
        }

        @Test
        void twoCopiesOfAModuleOverlapAndOnlyTheOneThatLeavesIsWithdrawn() {
            attachModule("1.0.0");
            PlayerToggle old = TreeFeatures.latest.fell;

            // This copy registers its toggles, but then does not start.
            assertThat(plugins.register(new TreeModule(temporary, "2.0.0", false))).isFalse();
            assertThat(TreeFeatures.latest.fell).isNotSameAs(old);
            assertThat(running.toggles.registered()).hasSize(2).first().isSameAs(old);

            attachModule("3.0.0");
            assertThat(running.toggles.registered()).hasSize(2).first().isSameAs(TreeFeatures.latest.fell);
        }

        @Test
        void aServerWithoutAToggleGetsNoTable() {
            var context = new SimpleContainer();
            plugins.bindHostServices(new Object(), "Other", context, new RegistrationLedger());
            PlayerToggles toggles = context.getBean(PlayerToggles.class);
            toggles.define("unused", Text.plain("Unused"), () -> true);
            server.addPlayer();
            assertThat(temporary.resolve("sqliteDB")).doesNotExist();
            assertThat((Map<?, ?>) ReflectionUtil.getFieldValue(plugins.playerData, "hosts")).isEmpty();

            await(toggles.define("used", Text.plain("Used"), () -> true).register().choose(ALICE, true));
            assertThat(temporary.resolve("sqliteDB/UltiTools.db")).exists();
        }

        /** No scheduler task runs any more, as while Paper stops the framework. */
        @Test
        void aChoiceMadeLastIsStoredBeforeStorageCloses() throws ExecutionException, InterruptedException {
            attach(true);
            CompletableFuture<Void> last = TreeFeatures.latest.fell.choose(ALICE, false);
            plugins.close();
            plugins.finishPlayerToggles();
            assertThat(last).isDone();
            last.get();
            assertThat(stored(running)).isEqualTo("{\"module:Trees/fell-tree\":\"off\"}");
            assertThat(TreeFeatures.latest.fell.choose(ALICE, true)).isCompletedExceptionally();
        }
    }
}
