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
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.DataOperator;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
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

    /** Can only read a label that is a number. */
    @Table("wallet")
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
            row.nick = nick == null ? null : nick.getAsString();
            return row;
        }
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
        scope = JsonCheckpointTest.newDataScope("shared-table", plugin.toFile(), Wallet.class, Purse.class, Sparse.class);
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
        DataOperator<Purse> purses = open(Purse.class);
        purses.update("coins", 1, "k");
        store.flushAllCaches();
        Wallet changed = wallets.getById("k");
        changed.gold = 5;
        wallets.update(changed);

        purses.transaction(() -> {
            Purse same = purses.getById("k");
            assertThat(same.gold).isEqualTo(5);
            purses.updateCounted(same);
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
        purses.updateCounted(row);

        assertThat(wallets.unreadableIds()).containsExactly("k");
        assertThat(wallets.getById("k")).isNull();
        assertThatThrownBy(() -> wallets.insert(Wallet.of("k", 2, null))).isInstanceOf(DataAccessException.class);
        assertThat(wallets.deleteById("k")).isFalse();
        restart();
        assertThat(open(Purse.class).getById("k").coins).isEqualTo(5);
        assertThat(Files.readString(file("k"))).contains("\"none\"");
        assertThat(wallets.unreadableIds()).containsExactly("k");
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

    /** The text is what 7.12.0 writes. */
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
    }
}
