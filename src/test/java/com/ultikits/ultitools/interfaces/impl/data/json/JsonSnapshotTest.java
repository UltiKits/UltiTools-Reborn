package com.ultikits.ultitools.interfaces.impl.data.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.exceptions.DataAccessException;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.manager.DataScope;
import com.ultikits.ultitools.manager.DataScopes;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

@Timeout(60)
@DisplayName("A copy of JSON data holds one instant")
@ExtendWith(MockBukkitHelper.ServerStateExtension.class)
class JsonSnapshotTest {
    @TempDir
    Path folder;

    private JsonStore store;
    private DataScope scope;
    private SimpleJsonDataOperator<Wallet> wallets;
    private SimpleJsonDataOperator<Bank> banks;

    @Table("wallets")
    public static class Wallet extends BaseDataEntity<String> {
        @Column("money")
        private int money;

        public Wallet() { }

        Wallet(String id, int money) {
            setId(id);
            this.money = money;
        }
    }

    @Table("banks")
    public static class Bank extends BaseDataEntity<String> {
        @Column("money")
        private int money;

        public Bank() { }

        Bank(String id, int money) {
            setId(id);
            this.money = money;
        }
    }

    @BeforeEach
    void open() throws Exception {
        if (Bukkit.getServer() == null) {
            Server server = mock(Server.class);
            when(server.getLogger()).thenReturn(Logger.getAnonymousLogger());
            when(server.getVersion()).thenReturn("test");
            when(server.getBukkitVersion()).thenReturn("test");
            Bukkit.setServer(server);
        }
        scope = scope("economy");
        restart();
    }

    @AfterEach
    void resetStepHook() {
        JsonIdentity.resetStepHook();
    }

    private DataScope scope(String plugin) throws IOException {
        return DataScopes.of(plugin, Files.createDirectories(folder.resolve(plugin)).toFile(), Wallet.class, Bank.class);
    }

    /** A new store without a last flush, as after a crash. */
    @SuppressWarnings("unchecked")
    private void restart() {
        store = new JsonStore(folder.resolve("store").toString());
        wallets = (SimpleJsonDataOperator<Wallet>) store.getOperator(scope, Wallet.class);
        banks = (SimpleJsonDataOperator<Bank>) store.getOperator(scope, Bank.class);
    }

    private Path root() {
        return folder.resolve("economy/data");
    }

    private StoredData economy() {
        return new StoredData("economy", null, false, root().toAbsolutePath());
    }

    private void transfer(int amount) {
        wallets.transaction(() -> {
            wallets.update(new Wallet("alice", 100 - amount));
            banks.update(new Bank("alice", amount));
        });
    }

    private JsonSnapshot.Copy snapshot(String target) throws IOException {
        return store.snapshot(economy(), folder.resolve(target), () -> false);
    }

    private Map<String, Integer> money(String target) throws IOException {
        Map<String, Integer> money = new HashMap<>();
        try (var zip = new ZipFile(folder.resolve(target).toFile())) {
            for (ZipEntry entry : zip.stream().filter(each -> !each.isDirectory()).toList()) {
                money.put(entry.getName(), JsonParser.parseString(new String(zip.getInputStream(entry).readAllBytes(),
                        StandardCharsets.UTF_8)).getAsJsonObject().get("money").getAsInt());
            }
        }
        return money;
    }

    @Test
    @DisplayName("a transfer and a flush between two tables do not split it, as they do in a copy file by file")
    void transferDuringTheCopy() throws Exception {
        wallets.insert(new Wallet("alice", 100));
        banks.insert(new Bank("alice", 0));
        store.flushAllCaches();
        Path control = folder.resolve("plain.zip");
        try (var zip = new ZipOutputStream(Files.newOutputStream(control))) {
            for (String table : List.of("wallets", "banks")) {
                zip.putNextEntry(new ZipEntry(table + "/alice.json"));
                zip.write(Files.readAllBytes(root().resolve(table).resolve("alice.json")));
                transfer(30);
                store.flushAllCaches();
            }
        }
        assertThat(money("plain.zip").values().stream().mapToInt(Integer::intValue).sum()).as("control").isEqualTo(130);
        transfer(0);

        var asked = new int[1];
        JsonSnapshot.Copy copy = store.snapshot(economy(), folder.resolve("copy.zip"), () -> {
            if (asked[0]++ == 1) {
                // After the first table is in the copy; another thread, as in a server.
                CompletableFuture.runAsync(() -> {
                    transfer(30);
                    store.flushAllCaches();
                }).orTimeout(10, TimeUnit.SECONDS).join();
            }
            return false;
        });

        assertThat(asked[0]).as("control: the transfer ran").isGreaterThan(1);
        assertThat(money("copy.zip")).isEqualTo(Map.of("wallets/alice.json", 100, "banks/alice.json", 0));
        assertThat(copy.rows()).isEqualTo(Map.of("wallets", 1L, "banks", 1L));
        assertThat(copy.unreadable()).isEmpty();
        store.flushAllCaches();
        snapshot("later.zip");
        assertThat(money("later.zip")).isEqualTo(Map.of("wallets/alice.json", 70, "banks/alice.json", 30));
    }

    @Test
    @DisplayName("writes that are only in memory are in the copy, and so are those in a journal that a crash left")
    void unflushedData() throws Exception {
        wallets.insert(new Wallet("alice", 100));
        banks.insert(new Bank("alice", 0));
        snapshot("open.zip");
        assertThat(money("open.zip")).containsEntry("wallets/alice.json", 100);

        transfer(30);
        store = new JsonStore(folder.resolve("store").toString());
        assertThat(Files.readString(root().resolve("wallets/alice.json"))).as("control: not flushed").contains("100");
        snapshot("crashed.zip");

        assertThat(money("crashed.zip")).isEqualTo(Map.of("wallets/alice.json", 70, "banks/alice.json", 30));
    }

    @Test
    @DisplayName("while one plugin is copied, the flush saves the others and comes back to it later")
    @SuppressWarnings("unchecked")
    void flushDuringTheCopy() throws Exception {
        var other = (SimpleJsonDataOperator<Wallet>) store.getOperator(scope("shop"), Wallet.class);
        wallets.insert(new Wallet("alice", 1));
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var copying = CompletableFuture.runAsync(() -> {
            try {
                store.snapshot(economy(), folder.resolve("copy.zip"), () -> {
                    held.countDown();
                    try {
                        return !release.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException interrupted) {
                        return true;
                    }
                });
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        });
        assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
        wallets.insert(new Wallet("bob", 2));
        other.insert(new Wallet("carol", 3));

        CompletableFuture.runAsync(store::flushAllCaches).get(10, TimeUnit.SECONDS);

        assertThat(folder.resolve("shop/data/wallets/carol.json")).exists();
        assertThat(root().resolve("wallets/bob.json")).doesNotExist();
        release.countDown();
        copying.get(10, TimeUnit.SECONDS);
        store.flushAllCaches();
        assertThat(root().resolve("wallets/bob.json")).exists();
    }

    @Test
    @DisplayName("the last flush of a stop waits for a copy instead of skipping the plugin")
    void stopDuringTheCopy() throws Exception {
        wallets.insert(new Wallet("alice", 1));
        var stopping = new CompletableFuture<Void>();
        assertThatThrownBy(() -> store.snapshot(economy(), folder.resolve("copy.zip"), () -> {
            wallets.insert(new Wallet("bob", 2));
            CompletableFuture.runAsync(store::destroyAllOperators).thenRun(() -> stopping.complete(null));
            return true;
        })).isInstanceOf(CancellationException.class);

        stopping.get(10, TimeUnit.SECONDS);
        assertThat(root().resolve("wallets/bob.json")).exists();
    }

    @Test
    @DisplayName("files that are not a JSON object are copied and named; other files are left out")
    void unreadableFiles() throws Exception {
        wallets.insert(new Wallet("alice", 1));
        store.flushAllCaches();
        Path table = root().resolve("wallets");
        Files.writeString(table.resolve("cut.json"), "{\"money\": 1");
        Files.writeString(table.resolve("empty.json"), "");
        Files.write(table.resolve("latin.json"), "{\"name\": \"\u00e9\"}".getBytes(StandardCharsets.ISO_8859_1));
        Files.writeString(table.resolve("notes.txt"), "mine");

        JsonSnapshot.Copy copy = snapshot("copy.zip");

        assertThat(copy.unreadable()).containsExactly("wallets/cut.json", "wallets/empty.json", "wallets/latin.json");
        assertThat(copy.rows()).containsEntry("wallets", 4L);
        try (var zip = new ZipFile(folder.resolve("copy.zip").toFile())) {
            assertThat(zip.getInputStream(zip.getEntry("wallets/cut.json")).readAllBytes()).asString().isEqualTo("{\"money\": 1");
            assertThat(zip.getEntry("wallets/notes.txt")).isNull();
            assertThat(zip.stream().map(ZipEntry::getName)).noneMatch(name -> name.contains("journal"));
        }
    }

    @Test
    @DisplayName("a plugin's own JSON files beside its tables are copied, but not reported")
    void ownFilesOfThePlugin() throws Exception {
        wallets.insert(new Wallet("alice", 1));
        Files.writeString(Files.createDirectories(root().resolve("arenas")).resolve("list.json"), "[1, 2]");
        Path module = Files.createDirectories(folder.resolve("store/economy/arenas"));
        Files.writeString(module.resolve("list.json"), "[1, 2]");

        JsonSnapshot.Copy copy = snapshot("copy.zip");

        assertThat(copy.rows()).isEqualTo(Map.of("wallets", 1L, "arenas", 1L));
        assertThat(copy.unreadable()).isEmpty();
        assertThat(store.snapshot(new StoredData("economy", null, true, module.getParent()), folder.resolve("module.zip"),
                () -> false).unreadable()).as("the folder of a module has only tables").containsExactly("arenas/list.json");
    }

    @Test
    @DisplayName("a file that the plugin deletes during the copy is left out, and the rest is copied")
    void fileDeletedDuringTheCopy() throws Exception {
        wallets.insert(new Wallet("alice", 1));
        Path own = Files.createDirectories(root().resolve("arenas"));
        Files.writeString(own.resolve("a.json"), "{}");
        Path deleted = Files.writeString(own.resolve("b.json"), "{}");

        JsonSnapshot.Copy copy = store.snapshot(economy(), folder.resolve("copy.zip"), () -> {
            try {
                Files.deleteIfExists(deleted);
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
            return false;
        });

        assertThat(copy.rows()).isEqualTo(Map.of("wallets", 1L, "arenas", 1L));
    }

    @Test
    @DisplayName("usedFiles names the folders that this store opened, once each and before it reads them")
    void usedFiles() throws Exception {
        wallets.insert(new Wallet("alice", 1));
        store.flushAllCaches();
        store = new JsonStore(folder.resolve("store").toString());
        List<StoredData> announced = new ArrayList<>();
        store.beforeOpening(announced::add);
        store.transactionManagerFor(scope("wired only"));
        assertThat(store.usedFiles()).as("nothing is open yet").isEmpty();

        store.getOperator(scope, Wallet.class);
        store.getOperator(scope, Bank.class);

        assertThat(announced).containsExactly(economy());
        assertThat(store.usedFiles()).containsExactly(economy());
    }

    @Test
    @DisplayName("a damaged journal is refused, and nothing is changed")
    void damagedJournal() throws Exception {
        wallets.insert(new Wallet("alice", 100));
        banks.insert(new Bank("alice", 0));
        store.flushAllCaches();
        transfer(30);
        Path journal = root().resolve(JsonJournal.DIRECTORY_NAME);
        Path record;
        try (var files = Files.list(journal)) {
            record = files.filter(Files::isRegularFile).findFirst().orElseThrow();
        }
        Files.writeString(record, Files.readString(record).replace("30", "31"));
        store = new JsonStore(folder.resolve("store").toString());

        assertThatThrownBy(() -> snapshot("copy.zip")).isInstanceOf(DataAccessException.class);

        assertThat(record).exists();
        assertThat(Files.readString(root().resolve("wallets/alice.json"))).contains("100");
    }
}
