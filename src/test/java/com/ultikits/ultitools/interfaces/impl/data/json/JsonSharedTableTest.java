package com.ultikits.ultitools.interfaces.impl.data.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.annotations.SerializedName;
import com.ultikits.ultitools.abstracts.command.CommandMessageTestSupport;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.text.internal.FrameworkMessages;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.io.IOException;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Logger;
import lombok.EqualsAndHashCode;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Several entity classes mapped to one JSON table work on the same rows, each with its own fields (#1981). */
@Timeout(60)
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class JsonSharedTableTest {
    @TempDir Path folder;
    private JsonStore store;
    private DataScope scope;
    private DataOperator<Wallet> wallets;

    @Table("wallet")
    @EqualsAndHashCode(callSuper = true)
    public static class Wallet extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("gold")
        private int gold;
        @Column("label")
        private String label;
        @Column("rate")
        private float rate;

        static Wallet of(String id, int gold, String label) {
            Wallet row = new Wallet();
            row.setId(id);
            row.gold = gold;
            row.label = label;
            return row;
        }
    }

    /** The unchanged class of another copy of the module. */
    @Table("wallet")
    public static class SameWallet extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("gold")
        private int gold;
        @Column("label")
        private String label;
        @Column("rate")
        private float rate;
    }

    /** Can only read a label that is a number. */
    @Table("wallet")
    @EqualsAndHashCode(callSuper = true)
    public static class Purse extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("gold")
        private int gold;
        @Column("label")
        private Integer label;
        @Column("coins")
        private int coins;

        static Purse of(String id, int gold) {
            Purse row = new Purse();
            row.setId(id);
            row.gold = gold;
            return row;
        }
    }

    /** Has the gold of the other classes under another name. */
    @Table("wallet")
    public static class Renamed extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("amount")
        @SerializedName(value = "amount", alternate = "gold")
        private int amount;
    }

    /** Its JSON names differ from its Java names, which column updates use. */
    @Table("wallet")
    public static class Balance extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("gold")
        @SerializedName(value = "balance", alternate = "gold")
        private BigDecimal gold;
        @Column("colors")
        @SerializedName(value = "palette", alternate = "colors")
        private Map<String, String> colors;
    }

    /** Runs what a test asks for when a row is created. */
    @Table("watched")
    public static class Watched extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        private static volatile Runnable created = () -> { /* Nothing by default. */ };

        public Watched() {
            created.run();
        }
    }

    /** Its JSON form leaves out a missing nickname. */
    @Table("wallet")
    @JsonAdapter(SparseForm.class)
    public static class Sparse extends BaseDataEntity<String> {
        private static final long serialVersionUID = 1L;
        @Column("nick")
        private String nick;
    }

    public static class SparseForm implements JsonSerializer<Sparse>, JsonDeserializer<Sparse> {
        @Override
        public JsonElement serialize(Sparse row, Type type, JsonSerializationContext context) {
            JsonObject tree = new JsonObject();
            tree.addProperty("id", row.getId());
            if (row.nick != null) {
                tree.addProperty("nick", row.nick);
            }
            return tree;
        }

        @Override
        public Sparse deserialize(JsonElement tree, Type type, JsonDeserializationContext context) {
            JsonElement nick = tree.getAsJsonObject().get("nick");
            Sparse row = new Sparse();
            row.setId(tree.getAsJsonObject().get("id").getAsString());
            row.nick = nick == null || nick.isJsonNull() ? null : nick.getAsString();
            return row;
        }
    }

    enum OldLabel { SILVER }

    @Table("wallet")
    static class Earlier extends BaseDataEntity<String> {
        @Column("label") OldLabel label;
        @Column("gold") int gold;
    }

    @Test
    void theOlderClassKeepsANameOnlyTheNewerOneHas() throws Exception {
        wallets.insert(Wallet.of("k", 1, "GOLD"));
        var earlier = open(Earlier.class);
        Earlier row = earlier.getById("k");
        assertThat(row.label).isNull();
        row.gold = 2;
        earlier.update(row);
        assertThat(wallets.getById("k").label).isEqualTo("GOLD");
        restart();
        assertThat(wallets.getById("k").label).isEqualTo("GOLD");
        assertThat(wallets.getById("k").gold).isEqualTo(2);
    }

    @BeforeAll
    static void installServer() {
        Server server = mock(Server.class);
        when(server.getLogger()).thenReturn(Logger.getAnonymousLogger());
        Bukkit.setServer(server);
    }

    @BeforeEach
    void openStore() throws Exception {
        openStore(folder.resolve("plugin"));
    }

    private void openStore(Path plugin) throws Exception {
        store = new JsonStore(folder.resolve("unused").toString());
        scope = JsonCheckpointTest.newDataScope("shared-table", plugin.toFile(), Wallet.class, SameWallet.class, Purse.class,
                Renamed.class, Balance.class, Watched.class, Sparse.class, Earlier.class);
        wallets = open(Wallet.class);
    }

    private <T extends BaseDataEntity<String>> DataOperator<T> open(Class<T> type) {
        return store.getOperator(scope, type);
    }

    private Path file(String id) {
        return folder.resolve("plugin/data/wallet").resolve(id + ".json");
    }

    /** Starts over with one row in its file. */
    private void startWith(String id, String json) throws Exception {
        Files.createDirectories(file(id).getParent());
        Files.writeString(file(id), json);
        openStore();
    }

    private void restart() throws Exception {
        store.destroyAllOperators();
        openStore(folder.resolve("plugin"));
    }

    /** Opens what a server would find if this one died now. */
    private void openAfterACrash() throws Exception {
        Path source = folder.resolve("plugin");
        Path target = folder.resolve("crashed");
        try (var files = Files.walk(source)) {
            for (Path each : (Iterable<Path>) files::iterator) {
                Path copied = target.resolve(source.relativize(each).toString());
                if (Files.isDirectory(each)) {
                    Files.createDirectories(copied);
                } else {
                    Files.copy(each, copied);
                }
            }
        }
        openStore(target);
    }

    private static WhereCondition gold(int gold) {
        return WhereCondition.builder().column("gold").value(gold).build();
    }

    // ===== Transactions =====

    /** The value is equal to what is in memory, but no file or journal record holds it yet. */
    @Test
    void aTransactionThatSavesWhatOnlyMemoryHoldsIsDurable() throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1}");
        DataOperator<SameWallet> others = open(SameWallet.class);
        others.updateCounted(others.getById("k"));
        store.flushAllCaches();
        Wallet changed = wallets.getById("k");
        changed.gold = 5;
        wallets.update(changed);

        others.transaction(() -> {
            SameWallet same = others.getById("k");
            assertThat(same.gold).isEqualTo(5);
            others.updateCounted(same);
        });
        openAfterACrash();

        assertThat(wallets.getById("k").gold).isEqualTo(5);
    }

    @Test
    void aReaderSeesAllRowsOfTheOtherClassesTransactionOrNone() throws Exception {
        wallets.insertAll(List.of(Wallet.of("a", 0, null), Wallet.of("b", 0, null)));
        store.flushAllCaches();
        DataOperator<Purse> purses = open(Purse.class);
        CompletableFuture<Void> writer = CompletableFuture.runAsync(() -> {
            for (int i = 1; i <= 200; i++) {
                int gold = i;
                purses.transaction(() -> {
                    purses.update("gold", gold, "a");
                    purses.update("gold", gold, "b");
                });
            }
        });

        do {
            assertThat(wallets.getAll().stream().map(row -> row.gold).distinct()).hasSize(1);
        } while (!writer.isDone());

        writer.get(30, TimeUnit.SECONDS);
        assertThat(wallets.getAll()).extracting(row -> row.gold).containsExactly(200, 200);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bothClassesSeeWhatTheirCommonTransactionHasStaged(boolean commits) throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1}");
        DataOperator<Purse> purses = open(Purse.class);
        IllegalStateException failure = new IllegalStateException("rolls back");
        try {
            wallets.transaction(() -> {
                wallets.update("gold", 7, "k");
                Purse row = purses.getById("k");
                assertThat(row.gold).isEqualTo(7);
                row.gold = 8;
                row.coins = 9;
                purses.updateCounted(row);
                assertThat(wallets.getById("k").gold).isEqualTo(8);
                wallets.update("label", "12", "k");
                assertThat(purses.getById("k").coins).isEqualTo(9);
                if (!commits) {
                    throw failure;
                }
            });
        } catch (IllegalStateException thrown) {
            assertThat(thrown).isSameAs(failure);
        }

        for (int run = 0; run < 2; run++) {
            Purse purse = open(Purse.class).getById("k");
            assertThat(wallets.getById("k").gold).isEqualTo(commits ? 8 : 1);
            assertThat(purse.coins).isEqualTo(commits ? 9 : 0);
            assertThat(purse.label).isEqualTo(commits ? 12 : null);
            restart();
        }
    }

    /**
     * The second thread asks for the table while the first one still loads it. The first thread keeps the monitor of
     * the lock table from then on, so it always locks the table again before the second one can.
     */
    @Test
    void aThreadGetsTheOperatorWhileTheOneThatLoadedItIsInATransaction() throws Exception {
        Path row = folder.resolve("plugin/data/watched/k.json");
        Files.createDirectories(row.getParent());
        Files.writeString(row, "{\"id\": \"k\"}");
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch waiting = new CountDownLatch(1);
        ReentrantLock monitor = JsonTransactionLockingTest.monitorOf(((SimpleJsonDataOperator<Wallet>) wallets).lockTable());
        JsonLockTable.installStepHook(step -> waiting.countDown());
        Watched.created = () -> {
            loading.countDown();
            try {
                waiting.await(1, TimeUnit.SECONDS);
                monitor.lock();
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
        };
        CompletableFuture<Object> second = new CompletableFuture<>();
        Thread asking = Thread.ofPlatform().daemon().start(() -> {
            try {
                loading.await();
                second.complete(open(Watched.class));
            } catch (Exception failure) {
                second.completeExceptionally(failure);
            }
        });
        try {
            DataOperator<Watched> first = open(Watched.class);
            Watched.created = () -> { /* Nothing any more. */ };
            Object found = first.transaction(() -> {
                first.deleteById("k");
                monitor.unlock();
                return second.get(10, TimeUnit.SECONDS);
            });
            assertThat(found).isSameAs(first);
        } finally {
            Watched.created = () -> { /* Nothing any more. */ };
            JsonLockTable.resetStepHook();
            if (monitor.isHeldByCurrentThread()) {
                monitor.unlock();
            }
            asking.join(10_000);
        }
    }

    // ===== Rows that one class cannot read =====

    @Test
    void aRowThatAClassCannotReadIsProtectedFromIt() throws Exception {
        wallets.insert(Wallet.of("k", 1, "text"));
        store.flushAllCaches();
        String before = Files.readString(file("k"));
        DataOperator<Purse> purses = open(Purse.class);

        assertThat(purses.unreadableIds()).containsExactly("k");
        assertThat(purses.getById("k")).isNull();
        assertThat(purses.getAll()).isEmpty();
        assertThat(purses.exist(Purse.of("k", 0))).isFalse();
        assertThatThrownBy(() -> purses.insert(Purse.of("k", 2))).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> purses.insertIfAbsent(Purse.of("k", 2))).isInstanceOf(DataAccessException.class);
        assertThat(purses.updateCounted(Purse.of("k", 2))).isZero();
        assertThat(purses.deleteById("k")).isFalse();
        purses.del(gold(1));

        assertThat(wallets.getById("k").label).isEqualTo("text");
        store.flushAllCaches();
        assertThat(Files.readString(file("k"))).isEqualTo(before);
    }

    /** The other class can read the row, so nobody must repair or move its file. */
    @ParameterizedTest
    @CsvSource({"en,The file is not damaged. Do not change or move it.", "zh,文件没有损坏，请不要修改或移走。"})
    void aRowThatAClassCannotReadIsNotReportedAsDamaged(String language, String advice) throws Exception {
        wallets.insert(Wallet.of("k", 1, "text"));
        store.flushAllCaches();
        DataOperator<Purse> purses = open(Purse.class);
        List<String> log = new ArrayList<>();
        Bukkit.getLogger().setFilter(entry -> log.add(entry.getMessage()));
        try (var support = new CommandMessageTestSupport(language);
                var messages = FrameworkMessages.overrideForTests(support.messages(), Locale.forLanguageTag(language))) {
            wallets.update("gold", 2, "k");
            assertThat(purses.getById("k")).isNull();
            assertThat(purses.getAll()).isEmpty();
        } finally {
            Bukkit.getLogger().setFilter(null);
        }

        assertThat(log).singleElement().asString().contains(file("k").toString(), advice);
        assertThatThrownBy(() -> purses.insert(Purse.of("k", 2))).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("The file is not damaged. Do not change or move it.")
                .hasMessageNotContaining("Repair or move");
    }

    @Test
    void rowsThatAClassCannotReadDoNotCountInItsResults() {
        for (int i = 0; i < 20; i++) {
            wallets.insert(Wallet.of("a" + i, 1, "text"));
        }
        wallets.insert(Wallet.of("z", 1, "12"));
        store.flushAllCaches();
        DataOperator<Purse> purses = open(Purse.class);

        assertThat(purses.exist(WhereCondition.empty())).isTrue();
        assertThat(purses.exist(gold(1))).isTrue();
        assertThat(purses.page(1, 1, WhereCondition.empty())).extracting(Purse::getId).containsExactly("z");
        List<String> visited = new ArrayList<>();
        purses.forEachBatch(5, batch -> {
            batch.forEach(row -> visited.add(row.getId()));
            return true;
        });
        assertThat(visited).containsExactly("z");
    }

    @Test
    void aFileThatOnlyTheSecondClassCanReadStaysClosedToTheFirst() throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1, \"rate\": \"none\"}");
        DataOperator<Purse> purses = open(Purse.class);

        Purse row = purses.getById("k");
        row.coins = 5;
        assertThat(purses.updateCounted(row)).isOne();
        assertThat(purses.unreadableIds()).isEmpty();

        assertThat(wallets.unreadableIds()).containsExactly("k");
        assertThat(wallets.getById("k")).isNull();
        assertThatThrownBy(() -> wallets.insert(Wallet.of("k", 2, null))).isInstanceOf(DataAccessException.class);
        assertThat(wallets.deleteById("k")).isFalse();
        restart();
        purses = open(Purse.class);
        assertThat(purses.getById("k").coins).isEqualTo(5);
        assertThat(Files.readString(file("k"))).contains("\"none\"");
        assertThat(wallets.unreadableIds()).containsExactly("k");

        assertThat(purses.deleteById("k")).isTrue();
        purses.insert(Purse.of("k", 6));
        assertThat(wallets.getById("k").gold).isEqualTo(6);
        assertThat(wallets.unreadableIds()).isEmpty();
        restart();
        assertThat(wallets.getById("k").gold).isEqualTo(6);
    }

    /** The first class reads the number as infinity, which no class can write. */
    @Test
    void aNumberTooLargeForTheOtherClassIsWrittenBackAsItWas() throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1, \"rate\": 1e40}");
        DataOperator<Purse> purses = open(Purse.class);

        purses.update("coins", 5, "k");
        store.flushAllCaches();

        assertThat(purses.getById("k").coins).isEqualTo(5);
        assertThat(Files.readString(file("k"))).contains("1e40").contains("\"coins\": 5");
    }

    // ===== What is written =====

    @Test
    void aFieldThatItsClassLeavesOutWhenEmptyIsClearedAndTheOthersStay() throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1, \"label\": \"text\"}");
        DataOperator<Sparse> sparse = open(Sparse.class);
        Sparse row = sparse.getById("k");
        row.nick = "x";
        sparse.updateCounted(row);
        wallets.update("gold", 2, "k");
        assertThat(sparse.getById("k").nick).isEqualTo("x");

        row.nick = null;
        sparse.updateCounted(row);

        assertThat(sparse.getById("k").nick).isNull();
        restart();
        assertThat(open(Sparse.class).getById("k").nick).isNull();
        assertThat(wallets.getById("k").gold).isEqualTo(2);
        assertThat(wallets.getById("k").label).isEqualTo("text");
    }

    @Test
    void aColumnUpdateClearsAFieldThatItsClassLeavesOutWhenEmpty() throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1, \"nick\": \"x\"}");
        open(Sparse.class).update("nick", null, "k");

        restart();
        assertThat(open(Sparse.class).getById("k").nick).isNull();
        assertThat(wallets.getById("k").gold).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aColumnUpdateReachesTheFileUnderTheJsonNameOfItsField(boolean transaction) throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1, \"coins\": 5, \"label\": \"12\"}");
        DataOperator<Balance> balances = open(Balance.class);
        BigDecimal value = new BigDecimal("0.1000000000000000002");
        Runnable change = () -> {
            balances.update("gold", new BigDecimal("0.1000000000000000001"), "k");
            balances.update("gold", value, "k");
            balances.update("colors.sky", "blue", "k");
        };

        if (transaction) {
            balances.transaction(change);
        } else {
            change.run();
        }
        store.flushAllCaches();
        openAfterACrash();

        Balance stored = open(Balance.class).getById("k");
        assertThat(stored.gold).isEqualTo(value);
        assertThat(stored.colors).isEqualTo(Map.of("sky", "blue"));
        assertThat(open(Purse.class).getById("k").coins).isEqualTo(5);
        assertThat(wallets.getById("k").gold).isEqualTo(1);
    }

    @Test
    void theOtherClassCanStoreAFieldAgainUnderItsOldName() throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1}");
        DataOperator<Balance> balances = open(Balance.class);
        balances.update("gold", 9, "k");
        wallets.update("gold", 3, "k");
        balances.update("gold", 3, "k");

        assertThat(balances.getById("k").gold).isEqualTo(BigDecimal.valueOf(3));
        restart();
        assertThat(open(Balance.class).getById("k").gold).isEqualTo(BigDecimal.valueOf(3));
        assertThat(wallets.getById("k").gold).isEqualTo(3);
    }

    /** Only the later class knows both names of the field. */
    @ParameterizedTest
    @CsvSource({"false,false,false", "false,false,true", "false,true,false", "false,true,true",
            "true,false,false", "true,false,true", "true,true,false", "true,true,true"})
    void aRenamedFieldHoldsTheValueStoredLast(boolean renamedLast, boolean oneColumn, boolean renamedOneColumn)
            throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1, \"label\": \"text\"}");
        DataOperator<Renamed> renamed = open(Renamed.class);
        Runnable older = () -> {
            if (oneColumn) {
                wallets.update("gold", 7, "k");
            } else {
                wallets.updateCounted(Wallet.of("k", 7, "text"));
            }
        };
        Runnable later = () -> {
            Renamed row = renamed.getById("k");
            row.amount = 10;
            if (renamedOneColumn) {
                renamed.update("amount", 10, "k");
            } else {
                renamed.updateCounted(row);
            }
        };

        (renamedLast ? older : later).run();
        (renamedLast ? later : older).run();

        assertThat(renamed.getById("k").amount).isEqualTo(renamedLast ? 10 : 7);
        assertThat(wallets.getById("k").gold).isEqualTo(7);
        restart();
        assertThat(open(Renamed.class).getById("k").amount).isEqualTo(renamedLast ? 10 : 7);
        assertThat(wallets.getById("k").gold).isEqualTo(7);
    }

    @Test
    void aClassDeletesByConditionWhatTheOtherOneWrote() throws Exception {
        startWith("kept", "{\"id\": \"kept\", \"gold\": 2}");
        wallets.insert(Wallet.of("gone", 1, null));
        DataOperator<Purse> purses = open(Purse.class);

        purses.del(gold(1));

        assertThat(wallets.getAll()).extracting(Wallet::getId).containsExactly("kept");
        restart();
        assertThat(wallets.getAll()).extracting(Wallet::getId).containsExactly("kept");
        assertThat(file("gone")).doesNotExist();
    }

    /** The text is what 7.12.0 writes. The table keeps no text and no second instance of a row. */
    @Test
    void aTableWithOneClassIsWrittenAsBefore() throws Exception {
        startWith("k", "{\"id\": \"k\", \"gold\": 1, \"unknown\": true}");
        wallets.update("gold", 2, "k");
        wallets.transaction(() -> wallets.insert(Wallet.of("m", 3, "<text>")));
        store.flushAllCaches();

        assertThat(Files.readString(file("k"))).isEqualTo("""
                {
                  "gold": 2,
                  "label": null,
                  "rate": 0.0,
                  "id": "k"
                }""");
        assertThat(Files.readString(file("m"))).isEqualTo("""
                {
                  "gold": 3,
                  "label": "\\u003ctext\\u003e",
                  "rate": 0.0,
                  "id": "m"
                }""");
        assertThat(wallets.getAll()).hasSize(2);
        assertThat(wallets).extracting("table.texts", "views").allSatisfy(kept -> assertThat((Map<?, ?>) kept).isEmpty());
    }
}
