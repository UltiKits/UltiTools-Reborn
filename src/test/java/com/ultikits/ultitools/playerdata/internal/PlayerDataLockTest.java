package com.ultikits.ultitools.playerdata.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sqlite.SQLiteErrorCode;

import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.ModifyResult;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.exceptions.ErrorCode;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.playerdata.PlayerData;
import com.ultikits.ultitools.scheduling.Scheduler;
import com.ultikits.ultitools.scheduling.TaskContext;
import com.zaxxer.hikari.HikariDataSource;

/** Player data on the store that servers use, while another connection holds SQLite's write lock. */
@Timeout(60)
@DisplayName("A slow write by others does not make a change of player data fail (#2046)")
class PlayerDataLockTest {
    private static final UUID ALICE = new UUID(9, 1);
    private static final UUID BOB = new UUID(9, 2);

    @TempDir
    private Path directory;
    private final ExecutorService tasks = Executors.newCachedThreadPool();
    private final SQLiteDataStore store = new SQLiteDataStore();
    private final AtomicInteger runs = new AtomicInteger();
    private DataOperator<Wallet> rows;
    private HikariDataSource pool;
    private HostPlayerData host;
    private PlayerData<Wallet> wallets;
    /** Not from the pool, like another process that has the file open. */
    private Connection other;

    @Table("player_data_lock")
    public static class Wallet extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("cash")
        private long cash;

        private Wallet() {
            // Creates the row of a player who has none, and reads stored ones.
        }
    }

    @BeforeEach
    void open() throws SQLException {
        DataScope scope = mock(DataScope.class);
        when(scope.getDataFolder()).thenReturn(directory.toFile());
        when(scope.owns(any())).thenReturn(true);
        rows = store.getOperator(scope, Wallet.class);
        pool = (HikariDataSource) store.getDataSource(scope);
        host = new HostPlayerData(scheduler(), operators());
        wallets = host.of(Wallet.class);
        other = DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("data.db"));
    }

    @AfterEach
    void close() throws SQLException {
        other.close();
        host.close(Duration.ofSeconds(10));
        store.destroyAllOperators();
        tasks.shutdownNow();
    }

    private Scheduler scheduler() {
        Scheduler scheduler = mock(Scheduler.class);
        TaskContext async = mock(TaskContext.class);
        when(scheduler.owner()).thenReturn("Fixture");
        when(scheduler.async()).thenReturn(async);
        when(scheduler.global()).thenReturn(mock(TaskContext.class));
        doAnswer(call -> {
            tasks.execute(call.getArgument(0));
            return null;
        }).when(async).execute(any());
        return scheduler;
    }

    private HostPlayerData.Operators operators() {
        return new HostPlayerData.Operators() {
            @Override
            @SuppressWarnings("unchecked")
            public <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> entity) {
                return (DataOperator<T>) rows;
            }
        };
    }

    private void other(String sql) throws SQLException {
        try (Statement statement = other.createStatement()) {
            // Only constant statements of this class are passed in.
            statement.execute(sql); // nosemgrep
        }
    }

    private CompletableFuture<ModifyResult> addOne(UUID player) {
        return wallets.change(player, row -> {
            runs.incrementAndGet();
            row.cash++;
            return true;
        });
    }

    private long cash(UUID player) {
        return rows.getById(player.toString()).cash;
    }

    private static void waitUntil(BooleanSupplier condition) throws InterruptedException {
        while (!condition.getAsBoolean()) {
            TimeUnit.MILLISECONDS.sleep(1);
        }
    }

    /** The lock is freed only after the function ran again, so after the first wait for it has ended. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aChangeOutlastsALockHeldLongerThanOneWait(boolean rowExists) throws Exception {
        if (rowExists) {
            addOne(ALICE).get();
            runs.set(0);
        }
        other("BEGIN IMMEDIATE");
        CompletableFuture<ModifyResult> change = addOne(ALICE);
        waitUntil(() -> runs.get() == 2 || change.isDone());
        other("COMMIT");

        assertThat(change.get()).isEqualTo(ModifyResult.WRITTEN);
        assertThat(cash(ALICE)).isEqualTo(rowExists ? 2 : 1);
    }

    /** The changed row is read again, so what the other writer stored in the meantime is kept. */
    @Test
    void aRepeatedChangeStartsFromTheRowOfTheOtherWriter() throws Exception {
        addOne(ALICE).get();
        runs.set(0);
        other("BEGIN IMMEDIATE");
        CompletableFuture<ModifyResult> change = addOne(ALICE);
        waitUntil(() -> runs.get() == 2 || change.isDone());
        other("UPDATE player_data_lock SET cash = 100");
        other("COMMIT");

        assertThat(change.get()).isEqualTo(ModifyResult.WRITTEN);
        assertThat(cash(ALICE)).isEqualTo(101);
    }

    /** Players do not compete for the lock, and those who wait leave the connections to other code. */
    @Test
    void waitingPlayersUseOneConnection() throws Exception {
        int players = 20;
        other("BEGIN IMMEDIATE");
        List<CompletableFuture<ModifyResult>> changes = new ArrayList<>();
        for (int i = 0; i < players; i++) {
            changes.add(addOne(new UUID(10, i)));
        }
        waitUntil(() -> runs.get() >= players);
        int most = 0;
        for (int i = 0; i < 200; i++) {
            most = Math.max(most, pool.getHikariPoolMXBean().getActiveConnections());
            TimeUnit.MILLISECONDS.sleep(1);
        }
        other("COMMIT");

        assertThat(most).isEqualTo(1);
        assertThat(changes).allSatisfy(change -> assertThat(change.get()).isEqualTo(ModifyResult.WRITTEN));
    }

    /** The contract forbids that only for the same player. It also holds when the function runs again. */
    @Test
    void aFunctionCanWaitForAChangeOfAnotherPlayer() throws Exception {
        addOne(ALICE).get();
        CompletableFuture<ModifyResult> outer = wallets.change(ALICE, row -> {
            assertThat(addOne(BOB).orTimeout(10, TimeUnit.SECONDS).join()).isEqualTo(ModifyResult.WRITTEN);
            if (row.cash == 1) {
                rows.update("cash", 50, ALICE.toString()); // Another writer, so this run is lost.
            }
            row.cash++;
            return true;
        });

        assertThat(outer.get()).isEqualTo(ModifyResult.WRITTEN);
        assertThat(cash(ALICE)).isEqualTo(51);
        assertThat(cash(BOB)).isEqualTo(2);
    }

    @Test
    void anUnloadStoresAChangeThatWaitsForTheLockWithinItsLimit() throws Exception {
        other("BEGIN IMMEDIATE");
        CompletableFuture<ModifyResult> change = addOne(ALICE);
        CompletableFuture<Void> unload = CompletableFuture.runAsync(() -> host.close(Duration.ofSeconds(30)), tasks);
        waitUntil(() -> runs.get() == 2 || change.isDone());
        assertThat(unload).isNotDone();
        other("COMMIT");

        assertThat(change.get()).isEqualTo(ModifyResult.WRITTEN);
        unload.get();
        assertThat(cash(ALICE)).isEqualTo(1);
    }

    private void closeAtLimit() {
        // Exercise the final attempt, even if the finisher runs before close can mark the end.
        synchronized (host.phase) {
            host.phase.ending = true;
        }
        host.close(Duration.ofMillis(1));
    }

    @Test
    void nothingIsRepeatedAfterTheLimitOfTheUnload() throws Exception {
        other("BEGIN IMMEDIATE");
        List<CompletableFuture<ModifyResult>> changes = List.of(addOne(ALICE), addOne(BOB));
        waitUntil(() -> runs.get() == 2);

        closeAtLimit();

        // Neither waits for the other's turn any more, so the last try of both ends soon.
        waitUntil(() -> pool.getHikariPoolMXBean().getActiveConnections() == 2
                || changes.stream().allMatch(CompletableFuture::isDone));
        assertThat(changes).noneMatch(CompletableFuture::isDone);
        assertThat(changes).allSatisfy(change -> assertThatThrownBy(() -> change.get(5, TimeUnit.SECONDS))
                .hasCauseInstanceOf(DataAccessException.class));
        assertThat(runs).hasValue(2);
    }

    /** Failing it at the limit instead would lose a change that a lock freed soon after still lets through. */
    @Test
    void aChangeThatWaitsForItsTurnAtTheLimitOfTheUnloadStillTriesOnce() throws Exception {
        other("BEGIN IMMEDIATE");
        List<CompletableFuture<ModifyResult>> changes = List.of(addOne(ALICE), addOne(BOB));
        waitUntil(() -> runs.get() == 2);

        closeAtLimit();
        other("COMMIT");

        assertThat(changes).allSatisfy(change -> assertThat(change.get()).isEqualTo(ModifyResult.WRITTEN));
    }

    @Test
    void aLockThatStaysHeldFailsTheChangeWhenItsTimeIsOver() throws Exception {
        HostPlayerData impatient = new HostPlayerData(scheduler(), operators());
        impatient.phase.lockWait = Duration.ofMillis(1);
        other("BEGIN IMMEDIATE");
        CompletableFuture<ModifyResult> change = impatient.of(Wallet.class).change(ALICE, row -> {
            runs.incrementAndGet();
            return true;
        });

        assertThatThrownBy(change::get).hasCauseInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(SQLException.class).hasStackTraceContaining("SQLITE_BUSY");
        assertThat(runs).hasValue(1);
        other("COMMIT");
        assertThat(rows.getAll()).isEmpty();
    }

    @Test
    void aBusyFailureOfTheFunctionItselfIsNotRepeated() {
        DataAccessException own = new DataAccessException(ErrorCode.DATA_OPERATION_FAILED, "own write",
                new SQLException("locked", null, SQLiteErrorCode.SQLITE_BUSY.code));
        CompletableFuture<ModifyResult> change = wallets.change(ALICE, row -> {
            runs.incrementAndGet();
            throw own;
        });

        assertThatThrownBy(change::get).isInstanceOf(ExecutionException.class).cause().isSameAs(own);
        assertThat(runs).hasValue(1);
    }
}
