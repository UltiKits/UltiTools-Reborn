package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.ultikits.testfixtures.owed.PrizeDesk;
import com.ultikits.testfixtures.owed.PrizeModule;
import com.ultikits.testfixtures.owed.PrizePlugin;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.command.engine.CommandTestSupport;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.commands.CoreCommandMessageTestSupport;
import com.ultikits.ultitools.commands.UltiToolsCommands;
import com.ultikits.ultitools.context.SimpleContainer;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.CommitOutcomeUnknownException;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.RelationalTestEngines;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.StatementInterceptor;
import com.ultikits.ultitools.scheduling.ManualScheduler;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.ultikits.ultitools.scheduling.internal.FrameworkScheduling;
import com.ultikits.ultitools.services.OwedItems;
import com.ultikits.ultitools.services.OwedItems.Outcome;
import com.ultikits.ultitools.utils.PluginYmlReader;
import com.ultikits.ultitools.utils.TestHelper;
import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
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
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/** {@link OwedItems} on the real JSON and SQLite stores and, when configured, on real MySQL (#1877). */
@Timeout(60)
@ExtendWith(TestHelper.UltiToolsStateExtension.class)
@DisplayName("Items owed to a player are delivered at most once (#1877)")
class OwedItemsTest {
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-0000000a11ce");

    /** MockBukkit cannot save player data, so this records what a save would have kept. */
    private static final class SavedPlayer extends PlayerMock {
        private int savedDiamonds = -1;
        /** Still online on the other simulated server after leaving this one. */
        private boolean onlineElsewhere;

        SavedPlayer(ServerMock server) { super(server, "Alice", ALICE); }
        @Override public boolean isOnline() { return onlineElsewhere || super.isOnline(); }
        @Override public void saveData() { savedDiamonds = diamonds(this); }
    }

    private static int diamonds(PlayerMock player) {
        return Arrays.stream(player.getInventory().getStorageContents())
                .filter(item -> item != null && item.getType() == Material.DIAMOND).mapToInt(ItemStack::getAmount).sum();
    }

    private static List<ItemStack> diamonds(int... amounts) {
        return Arrays.stream(amounts).mapToObj(amount -> new ItemStack(Material.DIAMOND, amount)).toList();
    }

    @SuppressWarnings("PMD.AbstractClassWithoutAbstractMethod")
    abstract static class Harness {
        @TempDir Path temporary;
        ServerMock server;
        UltiTools framework;
        ManualScheduler.Engine clock;
        final List<OwedItemManager> managers = new ArrayList<>();
        final List<DataStore> stores = new ArrayList<>();
        final List<LogRecord> log = new ArrayList<>();
        private MockedStatic<UltiTools> singleton;
        private final Handler capture = new Handler() {
            @Override public void publish(LogRecord entry) { synchronized (log) { log.add(entry); } }
            @Override public void flush() { /* Records are stored directly. */ }
            @Override public void close() { /* Nothing to release. */ }
        };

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
            singleton.when(UltiTools::getPluginVersion).thenReturn(71000);
            Bukkit.getLogger().addHandler(capture);
        }

        @AfterEach
        void tearDownServer() throws ReflectiveOperationException {
            FrameworkScheduling.uninstall(clock.scheduler("UltiTools"));
            clock.close();
            managers.forEach(HandlerList::unregisterAll);
            managers.forEach(OwedItemManager::close);
            stores.forEach(DataStoreManager::unregister);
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

        /** Starts a server: a manager with its own store. Later calls to the framework use this store. */
        OwedItemManager start() {
            DataStore store = openStore();
            stores.add(store);
            return start(store);
        }

        OwedItemManager start(DataStore store) {
            when(framework.getDataStore()).thenReturn(store);
            OwedItemManager manager = new OwedItemManager();
            managers.add(manager);
            manager.serviceFor(true, "Opens the store");
            await(manager.serviceFor(true, "Opens the store").deliver(new PlayerMock(server, "Nobody")));
            return manager;
        }

        /** Kills every running server: its listeners and its scheduled tasks are gone, and nothing is saved. */
        void crash() {
            managers.forEach(HandlerList::unregisterAll);
            FrameworkScheduling.uninstall(clock.scheduler("UltiTools"));
            clock = new ManualScheduler.Engine();
            FrameworkScheduling.install(clock.scheduler("UltiTools"));
        }

        /** Runs server ticks until the stage is complete. */
        <T> T await(CompletionStage<T> stage) {
            CompletableFuture<T> future = stage.toCompletableFuture();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!future.isDone() && System.nanoTime() < deadline) {
                clock.advanceTicks(1);
                pause();
            }
            return future.join();
        }

        static void pause() {
            try {
                Thread.sleep(2);
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        }

        SavedPlayer join() {
            SavedPlayer player = new SavedPlayer(server);
            server.addPlayer(player);
            return player;
        }

        /** Also fills armour and offhand: a real server never puts items there by itself, MockBukkit does. */
        static void fillAllButTheFirstSlot(PlayerMock player) {
            for (int slot = 1; slot < player.getInventory().getSize(); slot++) {
                player.getInventory().setItem(slot, new ItemStack(Material.STONE, 64));
            }
        }

        DataOperator<OwedItemRow> rows() {
            return framework.getDataStore().getOperator(
                    new DataScope("UltiTools", temporary.toFile(), java.util.Set.of(OwedItemRow.class)), OwedItemRow.class);
        }

        OwedItemRow row() {
            assertThat(rows().getAll()).hasSize(1);
            return rows().getAll().getFirst();
        }

        /** Runs server ticks until the row looks like this. */
        void awaitRow(String id, Predicate<OwedItemRow> expected) {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (!expected.test(rows().getById(id)) && System.nanoTime() < deadline) {
                clock.advanceTicks(1);
                pause();
            }
            assertThat(rows().getById(id)).matches(expected);
        }

        /**
         * Waits without running a tick, so a claimed row stays claimed. The row is claimed before its delivery is
         * scheduled, so this also waits until the storage threads are done. Otherwise a delivery from before a
         * {@link #crash} could still reach the scheduler of the next start.
         */
        void awaitState(String state) {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (rows().getAll(WhereCondition.eq("state", state)).isEmpty() && System.nanoTime() < deadline) { pause(); }
            assertThat(row().getState()).isEqualTo(state);
            managers.forEach(manager -> manager.unfinished().toCompletableFuture().join());
        }

        /**
         * No commit succeeds from the {@code from}th on. Either SQLite never sees them, or it stores the first one
         * and nothing answers after it. The framework reports both as an unknown outcome.
         * With {@code from} zero and {@code stored}, no statement is answered at all.
         */
        void loseCommits(int from, boolean stored) {
            AtomicInteger commits = new AtomicInteger();
            ((SQLiteDataOperator<OwedItemRow>) rows()).intercept(new StatementInterceptor() {
                @Override public <T> T around(Connection connection, String sql, Call<T> call) throws SQLException {
                    boolean commit = COMMIT.equals(sql);
                    int seen = commit ? commits.incrementAndGet() : commits.get();
                    if (seen < from || !stored && !commit) { return call.run(); }
                    if (stored && commit && seen == from) { call.run(); }
                    throw new SQLException("connection lost", "08006");
                }
            });
        }

        void reconnect() { ((SQLiteDataOperator<OwedItemRow>) rows()).intercept(null); }

        List<String> logged(Level level) {
            synchronized (log) {
                return log.stream().filter(entry -> entry.getLevel().equals(level)).map(LogRecord::getMessage).toList();
            }
        }
    }

    abstract static class Contract extends Harness {
        @Test
        void anOnlinePlayerReceivesTheItemsAndIsSavedBeforeTheRecordSaysSo() {
            OwedItems shop = start().serviceFor(true, "Shop");
            SavedPlayer alice = join();

            // 130 exceeds a stack: the server cannot serialize such an item, so it is stored as three.
            assertThat(await(shop.give(ALICE, diamonds(130), "prize"))).isEqualTo(Outcome.DELIVERED);

            assertThat(diamonds(alice)).isEqualTo(130);
            assertThat(alice.savedDiamonds).isEqualTo(130);
            OwedItemRow row = row();
            assertThat(row.getState()).isEqualTo(OwedItemRow.DELIVERED);
            assertThat(row.getFinished()).isPositive();
            assertThat(row.readItems()).isEqualTo(diamonds(64, 64, 2));
        }

        @Test
        void anOfflinePlayerReceivesThemOnTheNextJoinEvenAfterARestart() {
            assertThat(await(start().serviceFor(true, "Shop").give(ALICE, diamonds(5), "prize"))).isEqualTo(Outcome.WAITING);
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);

            crash();
            start();
            SavedPlayer alice = join();
            awaitDelivered();

            assertThat(diamonds(alice)).isEqualTo(5);
        }

        @Test
        void whatDoesNotFitStaysStoredAndIsNeverDropped() {
            OwedItems shop = start().serviceFor(true, "Shop");
            SavedPlayer alice = join();
            fillAllButTheFirstSlot(alice);

            assertThat(await(shop.give(ALICE, diamonds(64, 30, 1), "prize"))).isEqualTo(Outcome.WAITING);

            assertThat(diamonds(alice)).isEqualTo(64);
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);
            assertThat(row().readItems()).isEqualTo(diamonds(30, 1));
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.WAITING);
            assertThat(row().readItems()).isEqualTo(diamonds(30, 1));

            alice.getInventory().setItem(1, null);
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.DELIVERED);
            assertThat(diamonds(alice)).isEqualTo(95);
            assertThat(alice.savedDiamonds).isEqualTo(95);
            assertThat(alice.getWorld().getEntitiesByClass(Item.class)).isEmpty();
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.DELIVERED);
            assertThat(diamonds(alice)).isEqualTo(95);
        }

        @Test
        void aDeliveryCutOffByACrashIsNeverRepeated() {
            OwedItems shop = start().serviceFor(true, "Shop");
            join();
            shop.give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);

            // The next start cannot know whether the player got the items.
            crash();
            OwedItems restarted = start().serviceFor(true, "Shop");
            SavedPlayer alice = rejoin();

            assertThat(await(restarted.deliver(alice))).isEqualTo(Outcome.UNCLEAR);
            assertThat(diamonds(alice)).isZero();
            OwedItemRow row = row();
            assertThat(row.getState()).isEqualTo(OwedItemRow.DELIVERING);
            assertThat(row.getServer()).endsWith(":" + server.getPort() + ")");
            assertThat(row.getStarted()).isPositive();
            assertThat(row.readItems()).isEqualTo(diamonds(5));
        }

        @Test
        void aPlayerWhoLeavesFirstIsStillOwed() {
            OwedItems shop = start().serviceFor(true, "Shop");
            SavedPlayer alice = join();
            CompletionStage<Outcome> given = shop.give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            clock.retire(alice);

            assertThat(await(given)).isEqualTo(Outcome.WAITING);
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);
            assertThat(diamonds(alice)).isZero();

            SavedPlayer back = rejoin();
            awaitDelivered();
            assertThat(diamonds(back)).isEqualTo(5);
        }

        @Test
        void aDeadPlayerReceivesThemAfterRespawning() {
            OwedItems shop = start().serviceFor(true, "Shop");
            SavedPlayer alice = join();
            alice.setHealth(0);
            assertThat(await(shop.give(ALICE, diamonds(5), "prize"))).isEqualTo(Outcome.WAITING);
            assertThat(diamonds(alice)).isZero();

            alice.respawn();
            PlayerPostRespawnEvent respawned = mock(PlayerPostRespawnEvent.class);
            when(respawned.getPlayer()).thenReturn(alice);
            managers.getFirst().onRespawn(respawned);
            awaitDelivered();
            assertThat(diamonds(alice)).isEqualTo(5);
        }

        @Test
        void anOwnerDeliversOnlyItsOwnAndAJoinDeliversAll() {
            OwedItemManager manager = start();
            OwedItems shop = manager.serviceFor(true, "Shop");
            OwedItems sameNamedPlugin = manager.serviceFor(false, "Shop");
            await(shop.give(ALICE, diamonds(5), "prize"));
            // Not joined through the server, so no join event interferes.
            SavedPlayer alice = new SavedPlayer(server);

            assertThat(await(sameNamedPlugin.deliver(alice))).isEqualTo(Outcome.DELIVERED);
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);

            // The owner is not loaded any more. Another one still injects the service.
            SavedPlayer joined = join();
            awaitDelivered();
            assertThat(diamonds(joined)).isEqualTo(5);
        }

        @Test
        void recordsOfFormatOneStayReadableAndNewerOnesAreLeftAlone() throws Exception {
            OwedItems shop = start().serviceFor(true, "Shop");
            // Written with literals: this is the published format, so never adapt it to a code change.
            OwedItemRow old = new OwedItemRow();
            write(old, "11111111-1111-1111-1111-111111111111", 1);
            OwedItemRow newer = new OwedItemRow();
            write(newer, "22222222-2222-2222-2222-222222222222", 2);
            rows().insertAll(List.of(old, newer));

            SavedPlayer alice = join();
            awaitRow(old.getId(), row -> row.getState().equals("DELIVERED"));
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.WAITING);
            assertThat(diamonds(alice)).isEqualTo(7);
            assertThat(rows().getById(old.getId()).getState()).isEqualTo("DELIVERED");
            assertThat(rows().getById(newer.getId())).usingRecursiveComparison().isEqualTo(newer);
            assertThat(logged(Level.WARNING)).anyMatch(line -> line.contains(newer.getId())
                    && line.contains("its format is 2 and this version reads 1"));
        }

        private static void write(OwedItemRow row, String id, int format) throws ReflectiveOperationException {
            row.setId(id);
            set(row, "format", format);
            set(row, "owner", "module:Shop");
            set(row, "player", "00000000-0000-0000-0000-0000000a11ce");
            set(row, "reason", "prize");
            set(row, "items", Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(diamonds(7))));
            set(row, "state", "WAITING");
            set(row, "created", 1_798_000_000_000L);
        }

        private static void set(OwedItemRow row, String field, Object value) throws ReflectiveOperationException {
            var column = OwedItemRow.class.getDeclaredField(field);
            column.setAccessible(true); // NOPMD - the literals must not go through the code under test
            column.set(row, value);
        }

        @Test
        void finishedRecordsAreRemovedAfterThirtyDaysAndNothingElse() throws Exception {
            OwedItems shop = start().serviceFor(true, "Shop");
            join();
            for (int record = 0; record < 2; record++) { await(shop.give(ALICE, diamonds(1), "prize")); }
            leave();
            await(shop.give(ALICE, diamonds(1), "prize"));
            OwedItemRow old = rows().getAll(WhereCondition.eq("state", "DELIVERED")).getFirst();
            // In a transaction, so the JSON store writes it to disk before the next server reads it.
            assertThat(rows().transaction(() -> rows().updateCounted("finished", System.currentTimeMillis() - Duration.ofDays(31).toMillis(), old.getId())))
                    .isEqualTo(1);

            start();

            assertThat(rows().getAll()).extracting(OwedItemRow::getState).containsExactlyInAnyOrder("DELIVERED", "WAITING");
            assertThat(rows().getById(old.getId())).isNull();
        }

        void awaitDelivered() {
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (rows().getAll().stream().anyMatch(row -> !row.getState().equals(OwedItemRow.DELIVERED))
                    && System.nanoTime() < deadline) {
                clock.advanceTicks(1);
                pause();
            }
            assertThat(rows().getAll()).isNotEmpty().allMatch(row -> row.getState().equals(OwedItemRow.DELIVERED));
        }

        SavedPlayer rejoin() {
            leave();
            return join();
        }

        private void leave() {
            if (server.getPlayer(ALICE) instanceof PlayerMock online) { online.disconnect(); }
        }
    }

    @Nested
    class Json extends Contract {
        private Path data;

        @Override DataStore openStore() {
            if (data == null) { data = temporary.resolve("data"); }
            return new JsonStore(data.toString());
        }

        /** The killed store still exists in this process, so the next one continues with a copy of its files. */
        @Override void crash() {
            super.crash();
            Path copy = temporary.resolve("data-after-crash");
            try (Stream<Path> files = Files.walk(data)) {
                for (Path file : files.toList()) { Files.copy(file, copy.resolve(data.relativize(file))); }
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
            data = copy;
        }
    }

    /** The JSON store belongs to one process; two processes can open the same database. */
    abstract static class DatabaseContract extends Contract {
        @Test
        void aRecordSeenByTwoServersIsDeliveredByOne() {
            OwedItemManager first = start();
            OwedItems shop = first.serviceFor(true, "Shop");
            for (int record = 0; record < 10; record++) { await(shop.give(ALICE, diamonds(1), "prize")); }
            OwedItems elsewhere = start().serviceFor(true, "Shop");
            SavedPlayer alice = new SavedPlayer(server);
            server.addPlayer(alice);

            // The join already started both servers' deliveries; these two compete with them.
            CompletableFuture<Outcome> here = shop.deliver(alice).toCompletableFuture();
            CompletableFuture<Outcome> there = elsewhere.deliver(alice).toCompletableFuture();
            await(CompletableFuture.allOf(here, there));
            awaitDelivered();

            assertThat(diamonds(alice)).isEqualTo(10);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void anAttemptThatTwoServersDecideAtOnceIsDecidedOnce(boolean redeliver) {
            SavedPlayer before = join();
            start().serviceFor(true, "Shop").give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            crash();
            before.disconnect();
            OwedItemManager here = start();
            OwedItemManager there = start();
            SavedPlayer alice = join();
            var seen = await(here.unfinished()).getFirst();

            CompletableFuture<Boolean> first = here.resolve(seen.id(), seen.code(), redeliver, "Here").toCompletableFuture();
            CompletableFuture<Boolean> second = there.resolve(seen.id(), seen.code(), redeliver, "There").toCompletableFuture();
            await(CompletableFuture.allOf(first, second));
            awaitRow(seen.id(), row -> row.getState().equals(redeliver ? OwedItemRow.DELIVERED : OwedItemRow.VOIDED));

            assertThat(List.of(first.join(), second.join())).containsExactlyInAnyOrder(true, false);
            assertThat(await(here.resolve(seen.id(), seen.code(), true, "Later"))).isFalse();
            assertThat(diamonds(alice)).isEqualTo(redeliver ? 5 : 0);
        }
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
                RelationalTestEngines.dropTableIfExists(pool, "ultitools_owed_items");
            }
        }

        @Override DataStore openStore() { return new MysqlStore(); }
    }

    /** What the storage or the server does wrong; independent of the backend. */
    @Nested
    class Failures extends Harness {
        private String failingMethod;
        private boolean afterwards;
        private int failures;
        private volatile List<OwedItemRow> staleRows;
        private volatile boolean delayCommit;
        private volatile Callable<?> uncommitted;

        @Override DataStore openStore() { return new SQLiteDataStore(); }

        /** The next {@code times} calls of {@code method} throw, before or after doing their work. */
        private synchronized void fail(String method, boolean afterTheWork, int times) {
            failingMethod = method;
            afterwards = afterTheWork;
            failures = times;
        }

        private synchronized boolean shouldFail(String method, boolean afterTheWork) {
            if (!method.equals(failingMethod) || afterwards != afterTheWork || failures == 0) { return false; }
            failures--;
            return true;
        }

        @SuppressWarnings("unchecked")
        private OwedItems startFailing() {
            DataStore real = openStore();
            stores.add(real);
            DataStore failing = new DataStore() {
                @Override public String getStoreType() { return "failing"; }
                @Override public <T extends BaseDataEntity<String>> DataOperator<T> getOperatorUnchecked(DataScope scope, Class<T> type) {
                    DataOperator<T> operator = real.getOperatorUnchecked(scope, type);
                    return (DataOperator<T>) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataOperator.class},
                            (proxy, method, arguments) -> {
                                if (staleRows != null && method.getName().equals("getAll")) { return staleRows; }
                                if (shouldFail(method.getName(), false)) { throw lost(); }
                                if (delayCommit && method.getName().equals("transaction")) {
                                    delayCommit = false;
                                    uncommitted = (Callable<?>) arguments[0];
                                    throw lost();
                                }
                                if (uncommitted != null && method.getName().equals("updateIf")) {
                                    Callable<?> first = uncommitted;
                                    uncommitted = null;
                                    first.call();
                                }
                                try {
                                    Object result = method.invoke(operator, arguments);
                                    if (shouldFail(method.getName(), true)) { throw lost(); }
                                    return result;
                                } catch (InvocationTargetException failure) {
                                    throw failure.getCause();
                                }
                            });
                }
                @Override public void destroyAllOperators() { /* The real store is closed instead. */ }
            };
            return start(failing).serviceFor(true, "Shop");
        }

        private DataAccessException lost() {
            return new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "connection lost");
        }

        /** Another server can claim, partly deliver and release a row between this server's query and its claim. */
        @Test
        void aStaleCopyOfAPartlyDeliveredRecordCannotBeClaimed() {
            OwedItems shop = startFailing();
            await(shop.give(ALICE, diamonds(64, 30), "prize"));
            List<OwedItemRow> before = rows().getAll();
            SavedPlayer alice = join();
            fillAllButTheFirstSlot(alice);
            awaitRow(row().getId(), row -> row.getState().equals("WAITING") && row.readItems().equals(diamonds(30)));
            alice.getInventory().setItem(1, null);

            staleRows = before;
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.WAITING);
            staleRows = null;

            assertThat(diamonds(alice)).isEqualTo(64);
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);
            assertThat(row().readItems()).isEqualTo(diamonds(30));
        }

        @Test
        void aLostAnswerToTheInsertDoesNotStoreTheItemsTwice() {
            OwedItems shop = startFailing();
            fail("transaction", true, 2);
            assertThat(await(shop.give(ALICE, diamonds(5), "prize"))).isEqualTo(Outcome.WAITING);
            assertThat(row().readItems()).isEqualTo(diamonds(5));
        }

        @Test
        void itemsThatCannotBeStoredFailTheStageAndAreLogged() {
            OwedItems shop = startFailing();
            fail("insertIfAbsent", false, 3);
            assertThatThrownBy(() -> await(shop.give(ALICE, diamonds(64, 6), "prize")))
                    .hasCauseInstanceOf(DataAccessException.class);
            assertThat(rows().getAll()).isEmpty();
            assertThat(logged(Level.SEVERE)).singleElement().asString().contains(ALICE.toString(), "module:Shop", "(prize)",
                    "could not be stored as record ", "64x minecraft:diamond, 6x minecraft:diamond",
                    Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(diamonds(64, 6))));

            fail("insertIfAbsent", false, 3);
            shop.handler("container").undelivered(ALICE, diamonds(3));
            await(shop.deliver(new PlayerMock(server, "Someone")));
            assertThat(logged(Level.SEVERE)).hasSize(2).last().asString().contains("(container)", "3x minecraft:diamond");
        }

        @Test
        void aLostAnswerToTheClaimOrTheResultStillDeliversOnce() {
            OwedItems shop = startFailing();
            SavedPlayer alice = join();
            fail("updateIf", true, 1);
            assertThat(await(shop.give(ALICE, diamonds(5), "prize"))).isEqualTo(Outcome.DELIVERED);

            CompletionStage<Outcome> second = shop.give(ALICE, diamonds(5), "prize");
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (rows().getAll(WhereCondition.eq("state", "DELIVERING")).isEmpty() && System.nanoTime() < deadline) { pause(); }
            fail("transaction", true, 1);
            assertThat(await(second)).isEqualTo(Outcome.DELIVERED);
            assertThat(diamonds(alice)).isEqualTo(10);
            assertThat(rows().getAll()).extracting(OwedItemRow::getState).containsOnly("DELIVERED");
        }

        /** The first write is committed only after the second attempt has read the row, but before its update. */
        @Test
        void aClaimThatIsCommittedLateIsStillDelivered() {
            OwedItems shop = startFailing();
            await(shop.give(ALICE, diamonds(5), "prize"));
            delayCommit = true;
            SavedPlayer alice = join();
            awaitRow(row().getId(), row -> row.getState().equals(OwedItemRow.DELIVERED));
            assertThat(uncommitted).isNull();
            assertThat(diamonds(alice)).isEqualTo(5);
        }

        @Test
        void aResultThatIsCommittedLateIsRecognized() {
            OwedItems shop = startFailing();
            join();
            CompletionStage<Outcome> given = shop.give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            delayCommit = true;
            assertThat(await(given)).isEqualTo(Outcome.DELIVERED);
            assertThat(uncommitted).isNull();
            assertThat(logged(Level.WARNING)).isEmpty();
        }

        @Test
        void aDeliveryThatIsStillRunningIsNotReportedAsDelivered() {
            OwedItems shop = start().serviceFor(true, "Shop");
            SavedPlayer alice = join();
            CompletionStage<Outcome> given = shop.give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            CompletionStage<Outcome> meanwhile = shop.deliver(alice);
            assertThat(await(meanwhile)).isEqualTo(Outcome.UNCLEAR);
            assertThat(await(given)).isEqualTo(Outcome.DELIVERED);
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.DELIVERED);
        }

        /** A container hands over items that no player put in with the nil UUID. */
        @Test
        void itemsWithoutAPlayerAreReported() {
            OwedItems shop = start().serviceFor(true, "Shop");
            shop.handler("container").undelivered(new UUID(0, 0), diamonds(3));
            await(shop.deliver(new PlayerMock(server, "Someone")));
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);
            assertThat(logged(Level.WARNING)).singleElement().asString()
                    .contains(row().getId(), "module:Shop", "(container)", "3x minecraft:diamond");
        }

        @Test
        void aClaimThatCannotBeWrittenGivesNothing() {
            OwedItems shop = startFailing();
            SavedPlayer alice = join();
            fail("updateIf", false, 3);
            assertThat(await(shop.give(ALICE, diamonds(5), "prize"))).isEqualTo(Outcome.UNCLEAR);
            assertThat(diamonds(alice)).isZero();
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.DELIVERED);
            assertThat(diamonds(alice)).isEqualTo(5);
        }

        @Test
        void aResultThatCannotBeWrittenLeavesTheRecordUnclear() {
            OwedItems shop = startFailing();
            SavedPlayer alice = join();
            CompletionStage<Outcome> given = shop.give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            fail("updateIf", false, 3);
            assertThat(await(given)).isEqualTo(Outcome.UNCLEAR);
            assertThat(row().getState()).isEqualTo(OwedItemRow.DELIVERING);
            assertThat(logged(Level.SEVERE)).singleElement().asString().contains(row().getId(), "Not given: nothing");
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.UNCLEAR);
            assertThat(diamonds(alice)).isEqualTo(5);
        }

        private void assertReportedAsUnknownCommit(Level level) {
            synchronized (log) {
                assertThat(log).filteredOn(entry -> entry.getLevel().equals(level)).singleElement()
                        .satisfies(entry -> assertThat(entry.getThrown()).hasCauseInstanceOf(CommitOutcomeUnknownException.class));
            }
        }

        /** If the commit was stored, the later attempts fail on the lost connection and say nothing about it. */
        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void itemsWithAnUnknownCommitAreLoggedAsPossiblyStored(boolean stored) {
            OwedItems shop = start().serviceFor(true, "Shop");
            loseCommits(1, stored);
            CompletionStage<Outcome> given = shop.give(ALICE, diamonds(5), "prize");
            var failure = assertThatThrownBy(() -> await(given));
            reconnect();
            assertThat(rows().getAll()).hasSize(stored ? 1 : 0);
            assertThat(logged(Level.SEVERE)).singleElement().asString().doesNotContain("could not be stored")
                    .contains(ALICE.toString(), "module:Shop", "(prize)", "may already be stored as record ",
                            "Look for that record in the table ultitools_owed_items before giving them by hand",
                            "5x minecraft:diamond", Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(diamonds(5))));
            if (stored) { assertThat(logged(Level.SEVERE).getFirst()).contains(row().getId()); }
            failure.hasCauseInstanceOf(CommitOutcomeUnknownException.class);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void aClaimWithAnUnknownCommitGivesNothing(boolean stored) {
            OwedItemManager manager = start();
            OwedItems shop = manager.serviceFor(true, "Shop");
            SavedPlayer alice = join();
            loseCommits(2, stored);
            assertThat(await(shop.give(ALICE, diamonds(5), "prize"))).isEqualTo(Outcome.UNCLEAR);
            reconnect();
            assertThat(diamonds(alice)).isZero();
            if (stored) {
                assertThat(row().getState()).isEqualTo(OwedItemRow.DELIVERING);
                assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.UNCLEAR);
                assertThat(diamonds(alice)).isZero();
                var unfinished = await(manager.unfinished()).getFirst();
                assertThat(await(manager.resolve(unfinished.id(), unfinished.code(), true, "Console"))).isTrue();
            } else {
                assertReportedAsUnknownCommit(Level.WARNING);
                assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);
                assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.DELIVERED);
            }
            awaitRow(row().getId(), row -> row.getState().equals(OwedItemRow.DELIVERED));
            assertThat(diamonds(alice)).isEqualTo(5);
        }

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void aResultWithAnUnknownCommitIsNeitherRepeatedNorCountedAsDelivered(boolean stored) {
            OwedItemManager manager = start();
            OwedItems shop = manager.serviceFor(true, "Shop");
            SavedPlayer alice = join();
            CompletionStage<Outcome> given = shop.give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            loseCommits(1, stored);
            assertThat(await(given)).isEqualTo(Outcome.UNCLEAR);
            reconnect();
            assertReportedAsUnknownCommit(Level.SEVERE);
            assertThat(logged(Level.SEVERE)).singleElement().asString().doesNotContain("stays DELIVERING")
                    .contains(row().getId(), ALICE.toString(), "may still be DELIVERING or already be stored as DELIVERED",
                            "Not given: nothing");
            assertThat(row().getState()).isEqualTo(stored ? OwedItemRow.DELIVERED : OwedItemRow.DELIVERING);
            assertThat(await(manager.unfinished())).hasSize(stored ? 0 : 1);
            assertThat(await(shop.deliver(alice))).isEqualTo(stored ? Outcome.DELIVERED : Outcome.UNCLEAR);
            assertThat(diamonds(alice)).isEqualTo(5);
        }

        /** Whoever gives the rest by hand without looking gives it twice, because the stored record is delivered. */
        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void aPartialResultWithAnUnknownCommitSaysWhereToLookFirst(boolean stored) {
            OwedItems shop = start().serviceFor(true, "Shop");
            SavedPlayer alice = join();
            fillAllButTheFirstSlot(alice);
            CompletionStage<Outcome> given = shop.give(ALICE, diamonds(64, 30), "prize");
            awaitState(OwedItemRow.DELIVERING);
            loseCommits(1, stored);
            assertThat(await(given)).isEqualTo(Outcome.UNCLEAR);
            reconnect();
            assertThat(logged(Level.SEVERE)).singleElement().asString().doesNotContain("stays DELIVERING")
                    .contains("may still be DELIVERING or already be stored as WAITING", "Not given: 30x minecraft:diamond",
                            "Look for that record in the table ultitools_owed_items before giving anything by hand");
            alice.getInventory().setItem(1, null);
            assertThat(await(shop.deliver(alice))).isEqualTo(stored ? Outcome.DELIVERED : Outcome.UNCLEAR);
            assertThat(diamonds(alice)).isEqualTo(stored ? 94 : 64);
        }

        @Test
        void aDeliveryThatFailsHalfwayIsNotRepeated() {
            OwedItems shop = start().serviceFor(true, "Shop");
            SavedPlayer alice = spy(new SavedPlayer(server));
            var inventory = spy(alice.getInventory());
            when(alice.getInventory()).thenReturn(inventory);
            doReturn(true).when(alice).isOnline();
            await(shop.give(ALICE, diamonds(5, 6), "prize"));
            doThrow(new IllegalStateException("another plugin")).when(inventory).addItem(any(ItemStack[].class));

            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.UNCLEAR);
            assertThat(row().getState()).isEqualTo(OwedItemRow.DELIVERING);
            assertThat(logged(Level.SEVERE)).singleElement().asString().contains("failed halfway", "6x minecraft:diamond");
            assertThat(await(shop.deliver(alice))).isEqualTo(Outcome.UNCLEAR);
        }

        private enum HandOver { CANCELLED, PARTIAL, COMPLETE, FAILED }

        @ParameterizedTest
        @CsvSource({"CANCELLED, WAITING, WAITING, 0", "PARTIAL, WAITING, WAITING, 64",
                "COMPLETE, DELIVERED, DELIVERED, 69", "FAILED, UNCLEAR, DELIVERING, 64"})
        void aStopBeforeResultRegistrationStoresOnlyWhatWasNotGiven(
                HandOver handOver, Outcome expected, String state, int received) throws Exception {
            OwedItemManager manager = start();
            SavedPlayer alice = spy(new SavedPlayer(server));
            if (handOver == HandOver.PARTIAL) { fillAllButTheFirstSlot(alice); }
            if (handOver == HandOver.FAILED) {
                var inventory = spy(alice.getInventory());
                when(alice.getInventory()).thenReturn(inventory);
                doCallRealMethod().doThrow(new IllegalStateException("second stack"))
                        .when(inventory).addItem(any(ItemStack[].class));
            }
            var field = OwedItemManager.class.getDeclaredField("storage");
            field.setAccessible(true); // NOPMD - observe shutdown without changing the manager's executor
            ExecutorService storage = (ExecutorService) field.get(manager);
            CountDownLatch scheduled = new CountDownLatch(1);
            Scheduler original = FrameworkScheduling.scheduler();
            Scheduler delayed = mock(Scheduler.class);
            TaskContext context = mock(TaskContext.class);
            when(delayed.entity(alice)).thenReturn(context);
            when(context.supply(any())).thenAnswer(call -> {
                var result = original.entity(alice).supply(call.getArgument(0));
                scheduled.countDown();
                // Hold the storage thread inside supply until close has stopped accepting work.
                long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
                while (!storage.isShutdown() && System.nanoTime() < deadline) { pause(); }
                assertThat(storage.isShutdown()).isTrue();
                return result;
            });
            // Joining starts a storage task that reads the player spy. Finish stubbing before it can run.
            server.addPlayer(alice);
            FrameworkScheduling.install(delayed);
            try {
                var given = manager.serviceFor(true, "Shop").give(ALICE, diamonds(64, 5), "prize").toCompletableFuture();
                assertThat(scheduled.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(row().getState()).isEqualTo(OwedItemRow.DELIVERING);
                if (handOver != HandOver.CANCELLED) { clock.advanceTicks(1); }
                clock.unload("UltiTools");
                manager.close();
                assertThat(given).isCompletedWithValue(expected);
                if (handOver == HandOver.FAILED) {
                    assertThat(logged(Level.SEVERE)).singleElement().asString().contains("failed halfway");
                } else { assertThat(logged(Level.SEVERE)).isEmpty(); }
            } finally {
                FrameworkScheduling.install(original);
            }
            DataStoreManager.unregister(stores.removeLast());
            start();
            assertThat(row().getState()).isEqualTo(state);
            assertThat(row().readItems()).isEqualTo(handOver == HandOver.PARTIAL ? diamonds(5) : diamonds(64, 5));
            assertThat(diamonds(alice)).isEqualTo(received);
        }

        @Test
        void aStopStoresWhatWasGivenLateAndReleasesWhatWasOnlyClaimed() {
            OwedItemManager manager = start();
            OwedItems shop = manager.serviceFor(true, "Shop");
            SavedPlayer alice = join();
            CompletionStage<Outcome> claimed = shop.give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            CompletionStage<Outcome> late = shop.give(ALICE, diamonds(6), "container closed");
            // The order of UltiTools#onDisable: the root container stops the scheduler, then the manager closes.
            clock.unload("UltiTools");
            manager.close();

            assertThat(claimed.toCompletableFuture()).isCompletedWithValue(Outcome.WAITING);
            assertThat(late.toCompletableFuture()).isCompletedWithValue(Outcome.WAITING);
            assertThat(rows().getAll()).hasSize(2).allMatch(row -> row.getState().equals(OwedItemRow.WAITING));
            assertThat(diamonds(alice)).isZero();
            assertThatThrownBy(() -> shop.give(ALICE, diamonds(1), "too late").toCompletableFuture().get(1, TimeUnit.SECONDS))
                    .isInstanceOf(ExecutionException.class);
            assertThat(logged(Level.SEVERE)).singleElement().asString().contains("(too late)");
        }

        @Test
        void refusesBadArgumentsBeforeTakingTheItems() {
            OwedItems shop = start().serviceFor(true, "Shop");
            for (String reason : List.of(" ", "x".repeat(OwedItems.MAX_REASON_LENGTH + 1))) {
                assertThatThrownBy(() -> shop.give(ALICE, diamonds(1), reason)).isInstanceOf(IllegalArgumentException.class);
                assertThatThrownBy(() -> shop.handler(reason)).isInstanceOf(IllegalArgumentException.class);
            }
            assertThat(await(shop.give(ALICE, List.of(ItemStack.empty()), "nothing"))).isEqualTo(Outcome.DELIVERED);
            assertThat(rows().getAll()).isEmpty();
        }
    }

    /** {@code /ul owed}, through the command executor. */
    @Nested
    class Decisions extends Harness {
        private final UltiToolsCommands commands = new UltiToolsCommands();
        private CommandMessageTestSupport messages;

        @Override DataStore openStore() { return new SQLiteDataStore(); }

        @BeforeEach
        void bindMessages() {
            messages = CoreCommandMessageTestSupport.bind(framework, "en");
            PluginManager plugins = mock(PluginManager.class);
            when(plugins.getOwedItems()).thenAnswer(call -> managers.getLast());
            when(framework.getPluginManager()).thenReturn(plugins);
        }

        @AfterEach
        void releaseMessages() { messages.close(); }

        /** Runs the command on the console and returns the lines it prints. */
        private List<String> ul(int lines, String... arguments) {
            ConsoleCommandSenderMock console = server.getConsoleSender();
            CommandTestSupport.dispatch(commands, console, mock(Command.class), "ul", arguments);
            return printed(console, lines);
        }

        private List<String> printed(ConsoleCommandSenderMock console, int lines) {
            List<String> printed = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (printed.size() < lines && System.nanoTime() < deadline) {
                var line = console.nextComponentMessage();
                if (line == null) { pause(); } else { printed.add(CommandMessageTestSupport.plain(line)); }
            }
            assertThat(printed).hasSize(lines);
            return printed;
        }

        private String code() { return row().getClaim().substring(0, 8); }

        /** Leaves one record as a crash during a delivery leaves it, and starts the server again. */
        private String crashDuringDelivery() {
            SavedPlayer before = join();
            start().serviceFor(true, "Shop").give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            crash();
            before.disconnect();
            start();
            return row().getId();
        }

        @Test
        void anAdministratorOwesTheItemsAgain() {
            String id = crashDuringDelivery();
            assertThat(logged(Level.WARNING)).anyMatch(line -> line.contains("1 deliveries") && line.contains("/ul owed list"));
            SavedPlayer alice = join();

            List<String> list = ul(2, "owed", "list");
            assertThat(list.getFirst()).contains(id, ALICE.toString(), "5x minecraft:diamond", "module:Shop, prize",
                    "started 20", row().getServer());
            assertThat(list.getLast()).contains("/ul owed redeliver <id>", "/ul owed void <id>");
            assertThat(commands.suggestOwedItems()).containsExactly(id);
            assertThat(ul(2, "owed", "redeliver", id).getLast())
                    .contains(row().getServer() + " may still", "/ul owed redeliver " + id + " " + code());
            assertThat(ul(1, "owed", "redeliver", id, "00000000")).singleElement().asString().startsWith("Nothing was changed.");
            assertThat(row().getState()).isEqualTo(OwedItemRow.DELIVERING);

            assertThat(ul(1, "owed", "redeliver", id, code())).singleElement().asString().contains("owed again");
            awaitRow(id, row -> row.getState().equals(OwedItemRow.DELIVERED));
            assertThat(diamonds(alice)).isEqualTo(5);
            assertThat(ul(1, "owed", "list")).containsExactly("No delivery of owed items has an unknown result.");
        }

        @Test
        void anAdministratorWritesTheItemsOff() {
            String id = crashDuringDelivery();
            String code = code();
            assertThat(ul(2, "owed", "void", id).getLast()).contains("/ul owed void " + id + " " + code);
            assertThat(ul(1, "owed", "void", id, code)).singleElement().asString().contains("written off");
            assertThat(row().getState()).isEqualTo("VOIDED");
            assertThat(row().getFinished()).isPositive();

            SavedPlayer alice = join();
            assertThat(await(managers.getLast().serviceFor(true, "Shop").deliver(alice))).isEqualTo(Outcome.DELIVERED);
            assertThat(diamonds(alice)).isZero();
            assertThat(ul(1, "owed", "redeliver", id, code)).singleElement().asString().startsWith("Nothing was changed.");
        }

        @ParameterizedTest
        @CsvSource({"redeliver, WAITING, true", "redeliver, WAITING, false", "void, VOIDED, true", "void, VOIDED, false"})
        void aDecisionWithAnUnknownCommitMayHaveTakenEffect(String decision, String state, boolean stored) {
            String id = crashDuringDelivery();
            String code = code();
            synchronized (log) { log.clear(); }
            loseCommits(1, stored);
            assertThat(ul(1, "owed", decision, id, code)).singleElement().asString()
                    .contains("may have taken effect", "/ul owed list").doesNotContain("could not be");
            reconnect();
            assertThat(row().getState()).isEqualTo(stored ? state : OwedItemRow.DELIVERING);
            assertThat(logged(Level.WARNING)).singleElement().asString().contains(server.getConsoleSender().getName()
                    + " may have set owed-item record " + id, ALICE.toString(), "from DELIVERING to " + state);
            assertThat(ul(stored ? 1 : 2, "owed", "list").getFirst())
                    .contains(stored ? "No delivery of owed items has an unknown result." : id);
        }

        @Test
        void aDecisionThatWasNotStoredSaysSo() {
            String id = crashDuringDelivery();
            String code = code();
            loseCommits(0, true);
            assertThat(ul(1, "owed", "void", id, code)).singleElement().asString().contains("could not be read or changed");
            reconnect();
            assertThat(row().getState()).isEqualTo(OwedItemRow.DELIVERING);
        }

        @Test
        void aDeliveryThatThisServerIsRunningCannotBeDecided() {
            join();
            CompletionStage<Outcome> given = start().serviceFor(true, "Shop").give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            String id = row().getId();
            assertThat(ul(2, "owed", "redeliver", id).getLast()).startsWith("This server is still delivering");
            assertThat(ul(1, "owed", "redeliver", id, code())).singleElement().asString().startsWith("Nothing was changed.");
            assertThat(await(given)).isEqualTo(Outcome.DELIVERED);
        }

        /** The confirmation warns about this case: the other server gives the items, but cannot undo the decision. */
        @Test
        void aLateResultFromAnotherServerDoesNotReplaceTheDecision() {
            join();
            OwedItemManager other = start();
            start();
            CompletionStage<Outcome> given = other.serviceFor(true, "Shop").give(ALICE, diamonds(5), "prize");
            awaitState(OwedItemRow.DELIVERING);
            assertThat(ul(1, "owed", "void", row().getId(), code())).singleElement().asString().contains("written off");
            assertThat(await(given)).isEqualTo(Outcome.UNCLEAR);
            assertThat(row().getState()).isEqualTo("VOIDED");
            assertThat(logged(Level.WARNING)).anyMatch(line -> line.contains("was changed while its delivery"));
        }

        /** The record says WAITING both before and after the late result, so only the new claim tells them apart. */
        @Test
        void aLatePartialResultDoesNotReplaceTheDecisionToOweTheItemsAgain() {
            SavedPlayer alice = join();
            fillAllButTheFirstSlot(alice);
            OwedItemManager other = start();
            start();
            CompletionStage<Outcome> given = other.serviceFor(true, "Shop").give(ALICE, diamonds(64, 30), "prize");
            awaitState(OwedItemRow.DELIVERING);
            alice.disconnect();
            alice.onlineElsewhere = true;
            assertThat(ul(1, "owed", "redeliver", row().getId(), code())).singleElement().asString().contains("owed again");
            assertThat(await(given)).isEqualTo(Outcome.UNCLEAR);
            assertThat(row().getState()).isEqualTo(OwedItemRow.WAITING);
            assertThat(row().readItems()).isEqualTo(diamonds(64, 30));
            assertThat(logged(Level.WARNING)).anyMatch(line -> line.contains("was changed while its delivery"));
        }

        /** RCON and the panel have closed their reply before the database answers. */
        @Test
        void aRemoteSenderIsPointedToTheConsole() {
            start();
            CommandSender remote = mock(CommandSender.class);
            when(remote.isOp()).thenReturn(true);
            CommandTestSupport.dispatch(commands, remote, mock(Command.class), "ul", new String[] {"owed", "list"});
            var reply = ArgumentCaptor.forClass(Component.class);
            verify(remote).sendMessage(reply.capture());
            assertThat(CommandMessageTestSupport.plain(reply.getValue())).contains("See the server console");
            assertThat(printed(server.getConsoleSender(), 1)).containsExactly("No delivery of owed items has an unknown result.");
        }
    }

    /** Both kinds of consumer, written with public API only. */
    @Nested
    class Injected extends Harness {
        private PluginManager plugins;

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
            stores.add(store);
            when(framework.getDataStore()).thenReturn(store);
            plugins = new PluginManager();
            managers.add(plugins.owedItems);
            when(framework.getPluginManager()).thenReturn(plugins);
        }

        @AfterEach
        void forget() { PrizeDesk.instance = null; }

        private Runnable attach(boolean moduleHost) {
            if (moduleHost) {
                PrizeModule module = mock(PrizeModule.class, CALLS_REAL_METHODS);
                when(module.getPluginName()).thenReturn("Prizes");
                when(module.getVersion()).thenReturn("1.0.0");
                when(module.getMinUltiToolsVersion()).thenReturn(700);
                assertThat(plugins.registerModule(module, PrizeModule.class, getClass().getClassLoader(), false,
                        PluginYmlReader.PluginYmlInfo.EMPTY)).isTrue();
                return () -> plugins.unregister(module);
            }
            var plugin = MockBukkit.loadSimple(PrizePlugin.class);
            UltiToolsAPI.connect(plugin);
            return () -> UltiToolsAPI.disconnect(plugin);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void aModuleAndAnExternalPluginUseItAndTheItemsOutliveThem(boolean moduleHost) {
            Runnable detach = attach(moduleHost);
            PrizeDesk desk = PrizeDesk.instance;
            assertThat(await(desk.award(ALICE, 5))).isEqualTo(Outcome.WAITING);
            assertThat(row().getOwner()).isEqualTo(moduleHost ? "module:Prizes" : "plugin:PrizePlugin");

            detach.run();
            // A container that ends while its owner unloads hands its items over at this point.
            desk.tradeWindow(ALICE, new ItemStack(Material.DIAMOND, 6)).undelivered().orElseThrow()
                    .undelivered(ALICE, diamonds(6));
            SavedPlayer alice = join();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (diamonds(alice) < 11 && System.nanoTime() < deadline) {
                clock.advanceTicks(1);
                pause();
            }
            assertThat(diamonds(alice)).isEqualTo(11);
        }

        @Test
        void aServerWithoutAUserOfItGetsNoTable() {
            var context = new SimpleContainer();
            plugins.bindHostServices(new Object(), "Other", context, new RegistrationLedger());
            assertThat(temporary.resolve("sqliteDB")).doesNotExist();
            assertThat(await(context.getBean(OwedItems.class).give(ALICE, diamonds(1), "prize"))).isEqualTo(Outcome.WAITING);
            assertThat(temporary.resolve("sqliteDB/UltiTools.db")).exists();
        }
    }
}
