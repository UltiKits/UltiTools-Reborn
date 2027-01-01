package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.ultikits.testfixtures.datasteps.Wallets;
import com.ultikits.testfixtures.datasteps.Wallets.Cents;
import com.ultikits.testfixtures.datasteps.Wallets.Original;
import com.ultikits.testfixtures.datasteps.Wallets.Values;
import com.ultikits.testfixtures.datasteps.Wallets.WalletModule;
import com.ultikits.testfixtures.datasteps.WalletPlugin;
import com.ultikits.ultitools.abstracts.UltiToolsPlugin;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Logger;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class DataStepsTest extends LiveReplacementTestBase {
    @Override
    void openStore() {
        store = new SQLiteDataStore();
        when(framework.getDataStore()).thenReturn(store);
    }

    @Test
    void mandatoryCopyBeforeAnyDdlEvenWithDailySnapshotsDisabled() throws Exception {
        seed(database());
        run(Wallets::declareBoth);
        var copies = folder.resolve("step-backups");
        assertThat(copies).isDirectory();
        try (var files = Files.walk(copies)) {
            var snapshot = files.filter(f -> f.endsWith("data.db")).toList();
            assertThat(snapshot).hasSize(1);
            assertThat(query(snapshot.getFirst(), "SELECT name FROM sqlite_schema WHERE type='table'"))
                    .containsExactly("wallet");
            assertThat(query(snapshot.getFirst(), "SELECT receipt FROM wallet")).containsExactly("same", "same");
        }
    }

    @Test
    void stagedUpdateBindsActualPreConversionDatabaseBeforeWritingAnyHistory() throws Exception {
        seed(database());
        var changes = mock(com.ultikits.ultitools.utils.ModuleFileTransactions.class);
        when(framework.getModuleFileTransactions()).thenReturn(changes);
        var bound = new java.util.concurrent.atomic.AtomicReference<String>();
        when(changes.dataStepBinding(org.mockito.ArgumentMatchers.any())).thenReturn(hash -> {
            try {
                assertThat(query(database(), "SELECT name FROM sqlite_schema WHERE type='table'"))
                        .containsExactly("wallet");
                StepRestore.pin(folder, "Wallets", hash);
                bound.set(hash);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        run(Wallets::declareBoth);
        assertThat(done(database())).containsExactly("1/to-cents@wallet", "1/to-receipt@wallet");
        assertThat(query(database(), "SELECT receipt FROM wallet ORDER BY id")).containsExactly("a/123", "b/456");
        restart();
        StepRestore.restore(folder, "Wallets", bound.get(), () -> assertThat(database()).doesNotExist());
        assertThat(query(database(), "SELECT name FROM sqlite_schema WHERE type='table'")).containsExactly("wallet");
        assertThat(query(database(), "SELECT receipt FROM wallet")).containsExactly("same", "same");
        assertThat(query(database(), "SELECT balance FROM wallet ORDER BY id")).containsExactly("1.23", "4.56");
    }

    @Test
    void noWritableBackupLocationMeansNoNewColumnOrHistoryTable() throws Exception {
        seed(database());
        Files.writeString(folder.resolve("step-backups"), "unrelated");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("backup");
        assertThat(query(database(), "SELECT name FROM sqlite_schema WHERE type='table'")).containsExactly("wallet");
        assertThat(query(database(), "SELECT name FROM pragma_table_info('wallet')"))
                .containsExactly("id", "balance", "receipt");
    }

    @org.junit.jupiter.api.BeforeEach
    void snapshots() {
        snapshots(Long.MAX_VALUE);
    }

    private void snapshots(long freeSpace) {
        var setup = new DataSnapshots.Setup(folder, folder, "7.17", () -> false, () -> store,
                data -> false, java.time.Clock.systemUTC(), path -> freeSpace, framework.getLogger());
        when(framework.getDataSnapshots()).thenReturn(new DataSnapshots(setup,
                new com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteSnapshot()));
    }

    @Test
    void lessFreeSpaceThanTwiceTheDataStopsBeforeAnyChange() throws Exception {
        seed(database());
        long size = Files.size(database());
        snapshots(2 * size - 1);
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContainingAll("backup", "insufficient space");
        assertThat(query(database(), "SELECT name FROM sqlite_schema WHERE type='table'")).containsExactly("wallet");
        assertThat(query(database(), "SELECT name FROM pragma_table_info('wallet')"))
                .containsExactly("id", "balance", "receipt");
        try (var files = Files.walk(folder.resolve("step-backups"))) {
            assertThat(files).noneMatch(file -> file.endsWith("data.db"));
        }
        snapshots(2 * size);
        run(Wallets::declareBoth);
        assertThat(done(database())).hasSize(2);
    }

    @Test
    void recordOfTheSameStepOnAnotherTableIsRefused() throws Exception {
        seed(database());
        run(Wallets::toCents);
        run(Wallets::toCents);
        execute(database(), "UPDATE ultitools_data_steps SET table_name='ledger'");
        assertThatThrownBy(() -> run(Wallets::toCents)).hasMessageContaining("invalid data step to-cents at 1");
    }

    @Test
    void retryCopiesChangesMadeByTheOlderVersion() throws Exception {
        seed(database());
        assertThatThrownBy(() -> run(Wallets::broken)).hasRootCauseMessage("broken");
        restart();
        execute(database(), "UPDATE wallet SET balance=500", "INSERT INTO wallet(id,balance) VALUES ('c',9)");
        run(Wallets::defaults);
        assertThat(query(database(), "SELECT count(*) FROM wallet WHERE balance_cents=0 AND visits=0 AND rate=0 AND enabled=0"))
                .containsExactly("3");
        try (var files = Files.walk(folder.resolve("step-backups"))) {
            var copies = files.filter(p -> p.endsWith("data.db")).toList();
            assertThat(copies).hasSize(2);
            assertThat(copies).anySatisfy(p -> assertThat(query(p, "SELECT count(*) FROM wallet WHERE balance IN (500,9)"))
                    .containsExactly("3"));
        }
    }

    private Path database() {
        return folder.resolve("sqliteDB/Wallets.db");
    }

    private static void execute(Path file, String... commands) throws Exception {
        Files.createDirectories(file.getParent());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             var statement = connection.createStatement()) {
            for (String command : commands) {
                statement.execute(command);
            }
        }
    }

    private static void seed(Path file) throws Exception {
        execute(file, "CREATE TABLE wallet(id TEXT PRIMARY KEY, balance DOUBLE, receipt TEXT)",
                "INSERT INTO wallet VALUES ('a', 1.23, 'same'), ('b', 4.56, 'same')");
    }

    private static List<String> query(Path file, String sql) throws Exception {
        var values = new ArrayList<String>();
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             var statement = connection.createStatement();
             var result = statement.executeQuery(sql)) {
            while (result.next()) {
                values.add(result.getString(1));
            }
        }
        return values;
    }

    private WalletModule module(DataSteps plan) {
        var module = new WalletModule(folder.toString());
        module.plan = plan;
        return module;
    }

    private static List<String> done(Path file) throws Exception {
        return query(file, "SELECT format || '/' || step_id || COALESCE('@' || table_name, '')"
                + " FROM ultitools_data_steps ORDER BY ordinal_no");
    }

    @Test
    void bothHostsConvertBeforeUniqueValidationAndOnlyOnce() throws Exception {
        var plugin = MockBukkit.loadSimple(WalletPlugin.class);
        var external = plugin.getDataFolder().toPath().resolve("data.db");
        seed(database());
        seed(external);
        execute(external, "UPDATE wallet SET balance=8.77 WHERE id='b'");
        var moduleClass = newLoader(Wallets.class.getPackageName()).loadClass(WalletModule.class.getName());
        var module = (UltiToolsPlugin) moduleClass.getConstructor(String.class).newInstance(folder.toString());
        assertThat(plugins.register(module)).isTrue();
        assertThat(moduleClass.getField("atStart").get(module)).isEqualTo("a/123");
        assertThat(query(external, "SELECT receipt FROM wallet")).containsExactly("same", "same");
        try {
            assertThat(plugin.connectAndRead()).isEqualTo("b/877");
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        restart();
        plugin.plan = steps -> { };
        assertThatThrownBy(plugin::connectAndRead).hasMessageContaining("to-cents");
        assertThat(plugins.register(module(Wallets::declareBoth))).isTrue();
        assertThat(query(database(), "SELECT receipt FROM wallet ORDER BY id")).containsExactly("a/123", "b/456");
        assertThat(query(database(), "SELECT balance FROM wallet ORDER BY id")).containsExactly("1.23", "4.56");
        assertThat(done(database())).containsExactly("1/to-cents@wallet", "1/to-receipt@wallet");
        assertThat(done(external)).isEqualTo(done(database()));
    }

    @Test
    void failureOnSecondRowLeavesNeitherPartialDataNorCompletion() throws Exception {
        seed(database());
        var calls = new AtomicInteger();
        assertThat(plugins.register(module(steps -> steps.convert("convert", Original.class, Values.class, (old, next) -> {
            if (calls.incrementAndGet() == 2) {
                throw new IllegalArgumentException("bad row");
            }
            next.receipt = old.getId();
            return true;
        })))).isFalse();
        assertThat(calls).hasValue(2);
        assertRolledBack();
        // Negative control: persist a valid completion independently, without converting either row.
        execute(database(), "INSERT INTO ultitools_data_steps(id,format,owner,ordinal_no,step_id,table_name)"
                + " VALUES ('" + StepRecord.key("module:Wallets", 1) + "',1,'module:Wallets',1,'convert','wallet')");
        assertThatThrownBy(this::assertRolledBack).isInstanceOf(AssertionError.class);
    }

    private void assertRolledBack() throws Exception {
        assertThat(query(database(), "SELECT id||'/'||balance||'/'||receipt FROM wallet ORDER BY id"))
                .containsExactly("a/1.23/same", "b/4.56/same");
        assertThat(done(database())).isEmpty();
    }

    @Test
    void failingSecondStepKeepsOnlyTheFirstAndResumesAtTheSecond() throws Exception {
        seed(database());
        assertThat(plugins.register(module(steps -> {
            steps.convert("to-cents", Original.class, Cents.class, (old, next) -> {
                next.cents = Math.round(old.balance * 100);
                return true;
            });
            steps.convert("to-receipt", Cents.class, Values.class, (old, next) -> false);
        }))).isFalse();
        assertThat(done(database())).containsExactly("1/to-cents@wallet");
        restart();
        execute(database(), "CREATE TRIGGER reject_record BEFORE INSERT ON ultitools_data_steps"
                + " BEGIN SELECT RAISE(ABORT,'no space'); END");
        assertThat(plugins.register(module(Wallets::declareBoth))).isFalse();
        assertThat(query(database(), "SELECT receipt FROM wallet")).containsExactly("same", "same");
        assertThat(done(database())).containsExactly("1/to-cents@wallet");
        execute(database(), "DROP TRIGGER reject_record");
        restart();
        assertThat(plugins.register(module(Wallets::declareBoth))).isTrue();
        assertThat(done(database())).containsExactly("1/to-cents@wallet", "1/to-receipt@wallet");
    }

    @Test
    void newInstallNeverCreatesHistoricalColumnsAndRefusesNewerHistory() throws Exception {
        assertThat(plugins.register(module(Wallets::declareBoth))).isTrue();
        assertThat(query(database(), "SELECT name FROM pragma_table_info('wallet')"))
                .containsExactlyInAnyOrder("id", "receipt");
        assertThat(done(database())).hasSize(2);
        restart();
        assertThat(plugins.register(module(steps -> { }))).isFalse();
        execute(database(), "UPDATE ultitools_data_steps SET format = 2");
        assertThat(plugins.register(module(Wallets::declareBoth))).isFalse();
    }

    private void run(DataSteps plan) {
        var host = new ModuleHost(plugins, module(plan), WalletModule.class, WalletModule.class.getClassLoader());
        var scope = new DataScope("Wallets", folder.toFile(), Set.of(Original.class, Cents.class, Values.class,
                Wallets.Primitive.class, Wallets.Keyword.class, Wallets.WithLevel.class, Wallets.Typo.class,
                Wallets.AlsoTypo.class, Wallets.CurrentMoney.class));
        DataStepRunner.run(host, scope, store);
    }

    @Test
    void emptyPlanNeverCreatesDatabaseDirectoryTableOrPool() throws Exception {
        run(s -> { });
        assertThat(database().getParent()).doesNotExist();
        seed(database());
        run(s -> { });
        assertThat(query(database(), "SELECT name FROM sqlite_schema WHERE type='table'")).containsExactly("wallet");
        assertThat(((SQLiteDataStore) store).usedFiles()).isEmpty();
    }

    @Test
    void unknownExistenceOnlyWarnsWithoutDeclarations() throws Exception {
        Files.createDirectories(database().getParent());
        Files.writeString(database(), "not a sqlite database");
        var logger = Logger.getLogger(DataStepRunner.class.getName());
        var capture = mock(Handler.class);
        logger.addHandler(capture);
        try {
            run(s -> { });
            verify(capture).publish(argThat(record -> record.getMessage().contains("Could not check")));
            assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("Cannot read");
            assertThat(((SQLiteDataStore) store).usedFiles()).isEmpty();
        } finally {
            logger.removeHandler(capture);
        }
    }

    @Test
    void knownUnreadableRecordsAlwaysBlockEvenWithoutDeclarations() throws Exception {
        execute(database(), "CREATE TABLE ultitools_data_steps(id TEXT PRIMARY KEY)");
        assertThatThrownBy(() -> run(s -> { })).hasMessageContaining("Cannot read");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("Cannot read");
        assertThat(query(database(), "SELECT name FROM pragma_table_info('ultitools_data_steps')"))
                .containsExactly("id");
        assertThat(((SQLiteDataStore) store).usedFiles()).isEmpty();
    }

    @Test
    void rejectsMissingSourceColumnsAndNullIdsBeforeOpeningOldOperator() throws Exception {
        execute(database(), "CREATE TABLE wallet(id TEXT PRIMARY KEY, amount DOUBLE)",
                "INSERT INTO wallet VALUES (NULL, 4.56)");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("wallet.balance");
        execute(database(), "ALTER TABLE wallet RENAME COLUMN amount TO balance");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("Missing or duplicate id");
        assertThat(query(database(), "SELECT COUNT(*) FROM wallet WHERE id IS NULL")).containsExactly("1");
        assertThat(done(database())).isEmpty();
    }

    @Test
    void changedIdOrNoActualWritesRequireCorrection() throws Exception {
        seed(database());
        assertThatThrownBy(() -> run(s -> s.convert("a", Original.class, Values.class, (old, next) -> {
            next.setId("b");
            return true;
        }))).hasRootCauseMessage("A data step cannot change ids");
        assertThatThrownBy(() -> run(s -> s.convert("a", Original.class, Values.class, (a, b) -> true)))
                .hasMessageContaining("wrote 0");
        assertRolledBack();
        run(s -> s.convert("a", Original.class, Values.class, (a, b) -> false).mayChangeNothing());
        assertThat(done(database())).containsExactly("1/a@wallet");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("invalid data step a");
    }

    @Test
    void stillDuplicateAtUniqueCheckRefusesLoadButKeepsTheCommittedStep() throws Exception {
        seed(database());
        assertThat(plugins.register(module(s -> s.convert("duplicate", Original.class, Values.class, (old, next) -> {
            next.receipt = "duplicate";
            return true;
        })))).isFalse();
        assertThat(done(database())).containsExactly("1/duplicate@wallet");
        assertThat(query(database(), "SELECT receipt FROM wallet")).containsExactly("duplicate", "duplicate");
    }

    @Test
    void probeDoesNotCreateWalSidecarsButSeesRecordsStillInWal() throws Exception {
        execute(database(), "PRAGMA journal_mode=WAL", "CREATE TABLE existing(id TEXT)");
        run(s -> { });
        try (var files = Files.list(database().getParent())) {
            assertThat(files).containsExactly(database());
        }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + database());
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE ultitools_data_steps(id TEXT PRIMARY KEY)");
            assertThatThrownBy(() -> run(s -> { })).hasMessageContaining("Cannot read");
        }
    }

    @Test
    void hotRollbackJournalIsRecoveredOnlyForDeclaredSteps() throws Exception {
        Path live = folder.resolve("live.db");
        execute(live, "PRAGMA journal_mode=DELETE", "CREATE TABLE wallet(id TEXT PRIMARY KEY, balance DOUBLE, memo TEXT)",
                "WITH RECURSIVE ids(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM ids WHERE i<500)"
                        + " INSERT INTO wallet SELECT 'id'||i, i, hex(randomblob(100)) FROM ids");
        Files.createDirectories(database().getParent());
        Path journal = Path.of(database() + "-journal");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + live);
             var statement = connection.createStatement()) {
            statement.execute("PRAGMA cache_size=5");
            statement.execute("BEGIN");
            statement.execute("UPDATE wallet SET balance=-1");
            Files.copy(live, database());
            Files.copy(Path.of(live + "-journal"), journal);
            statement.execute("ROLLBACK");
        }
        run(s -> { });
        assertThat(journal).isNotEmptyFile();
        run(Wallets::declareBoth);
        assertThat(query(database(), "SELECT count(*) FROM wallet WHERE balance_cents=100*CAST(substr(id,3) AS INT)"))
                .containsExactly("500");
        assertThat(done(database())).hasSize(2);
    }

    @Test
    void historyInWalBesideSymlinkTargetBlocksDowngrade() throws Exception {
        Path real = folder.resolve("real.db");
        execute(real, "PRAGMA journal_mode=WAL");
        Files.createDirectories(database().getParent());
        Files.createSymbolicLink(database(), real);
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + real);
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE ultitools_data_steps(id TEXT PRIMARY KEY)");
            assertThatThrownBy(() -> run(s -> { })).hasMessageContaining("Cannot read");
        }
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {0, 2})
    void primitiveZerosAreStoredEvenOnAnAllZeroServer(int balance) throws Exception {
        execute(database(), "CREATE TABLE wallet(id TEXT PRIMARY KEY, balance DOUBLE)",
                "INSERT INTO wallet VALUES('a',0),('b'," + balance + ")");
        run(s -> s.convert("zero", Original.class, Wallets.Primitive.class, (old, next) -> {
            next.cents = Math.round(old.balance * 100);
            return true;
        }));
        assertThat(query(database(), "SELECT balance_cents FROM wallet ORDER BY id"))
                .containsExactly("0", Integer.toString(balance * 100));
    }

    /** SQL keeps a value in its column, so a renamed Java field holds it with or without a copy. */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"copies", "never copies", "skips every row"})
    void renamedJavaFieldKeepsEveryValueOfItsColumn(String how) throws Exception {
        execute(database(), "CREATE TABLE wallet(id TEXT PRIMARY KEY, balance DOUBLE)",
                "INSERT INTO wallet VALUES('a',1.23),('b',0),('c',-5)");
        run(s -> Wallets.renameBalance(s, how).mayChangeNothing());
        assertThat(query(database(), "SELECT balance FROM wallet ORDER BY id")).containsExactly("1.23", "0.0", "-5.0");
        assertThat(done(database())).containsExactly("1/rename@wallet");
    }

    @Test
    void keywordColumnUsesTheMappedIdentifier() throws Exception {
        seed(database());
        run(s -> s.convert("assign", Original.class, Wallets.Keyword.class, (old, next) -> {
            next.group = "member";
            return true;
        }));
        assertThat(query(database(), "SELECT `group` FROM wallet")).containsExactly("member", "member");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void moduleAndPluginReadTheSameRowsWhenSkippingAnAdditiveVersion(boolean viaIntermediate) throws Exception {
        var plugin = MockBukkit.loadSimple(WalletPlugin.class);
        var external = plugin.getDataFolder().toPath().resolve("data.db");
        for (Path file : List.of(database(), external)) {
            seed(file);
            if (viaIntermediate) {
                execute(file, "ALTER TABLE wallet ADD COLUMN level INT");
            }
        }
        var loader = newLoader(Wallets.class.getPackageName());
        var type = loader.loadClass(WalletModule.class.getName());
        var module = (UltiToolsPlugin) type.getConstructor(String.class).newInstance(folder.toString());
        type.getMethod("useRank").invoke(module);
        assertThat(plugins.register(module)).isTrue();
        plugin.plan = Wallets::levelToRank;
        try {
            assertThat(plugin.connectAndRead()).isEqualTo("b/starter");
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        for (Path file : List.of(database(), external)) {
            assertThat(query(file, "SELECT receipt FROM wallet ORDER BY id")).containsExactly("a/starter", "b/starter");
            assertThat(query(file, "SELECT count(*) FROM wallet WHERE level IS NULL")).containsExactly("2");
        }
    }

    @Test
    void readsRealOptionalValuesAndDoesNotWarnDuringConversion() throws Exception {
        execute(database(), "CREATE TABLE wallet(id TEXT PRIMARY KEY, balance DOUBLE, level INT)",
                "INSERT INTO wallet VALUES('a',1,8),('b',2,8)");
        var logger = Logger.getLogger(com.ultikits.ultitools.interfaces.impl.data.AbstractRelationalDataOperator.class.getName());
        var capture = mock(Handler.class);
        logger.addHandler(capture);
        try {
            run(Wallets::levelToRank);
            verify(capture, org.mockito.Mockito.never()).publish(argThat(record -> record.getMessage().contains("Unmapped columns")));
        } finally {
            logger.removeHandler(capture);
        }
        assertThat(query(database(), "SELECT receipt FROM wallet ORDER BY id")).containsExactly("a/8", "b/8");
    }

    @Test
    void sharedTypoRemainsAnErrorBeforeAnyRowIsWritten() throws Exception {
        seed(database());
        DataSteps typo = s -> s.convert("typo", Wallets.Typo.class, Wallets.AlsoTypo.class, (old, next) -> true);
        assertThatThrownBy(() -> run(typo)).hasMessageContaining("wallet.balnce")
                .hasMessageContaining("OptionalColumn").hasMessageContaining("intermediate");
        var plugin = MockBukkit.loadSimple(WalletPlugin.class);
        var external = plugin.getDataFolder().toPath().resolve("data.db");
        seed(external);
        plugin.plan = typo;
        assertThatThrownBy(plugin::connectAndRead).hasMessageContaining("wallet.balnce");
        assertThat(query(external, "SELECT balance FROM wallet ORDER BY id")).containsExactly("1.23", "4.56");
        assertThat(done(external)).isEmpty();
        assertRolledBack();
        assertThat(query(database(), "SELECT name FROM pragma_table_info('wallet')")).doesNotContain("balnce");
    }

    @Test
    void pendingStepsRefuseLiveReplacementBeforeCreatingHistory() throws Exception {
        seed(database());
        execute(database(), "UPDATE wallet SET receipt=id");
        var old = module(s -> { });
        assertThat(plugins.register(old)).isTrue();
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("Restart");
        assertThat(plugins.getPluginList()).containsExactly(old);
        assertThat(old.getDataOperator(Wallets.Wallet.class).getById("a").receipt).isEqualTo("a");
        assertThat(query(database(), "SELECT name FROM sqlite_schema WHERE type='table'")).containsExactly("wallet");
    }

    @Test
    void updatesAllBatchesAndRejectsReorderedOrIncompleteHistory() throws Exception {
        execute(database(), "CREATE TABLE wallet(id TEXT PRIMARY KEY, balance DOUBLE)",
                "WITH RECURSIVE ids(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM ids WHERE i<1000)"
                        + " INSERT INTO wallet SELECT 'id'||i, i * 0.01 FROM ids");
        run(Wallets::declareBoth);
        assertThat(query(database(), "SELECT count(*) FROM wallet WHERE balance_cents=CAST(substr(id,3) AS INT)"
                + " AND receipt=id||'/'||balance_cents")).containsExactly("1000");
        execute(database(), "UPDATE ultitools_data_steps SET step_id=CASE ordinal_no"
                + " WHEN 1 THEN 'to-receipt' ELSE 'to-cents' END");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("to-receipt at 1");
        execute(database(), "DELETE FROM ultitools_data_steps WHERE ordinal_no=1");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("to-cents at 1");
    }
}
