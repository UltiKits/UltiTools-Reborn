package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.interfaces.DataStore;
import com.ultikits.ultitools.interfaces.impl.data.StoredData;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import com.ultikits.ultitools.interfaces.impl.data.mysql.MysqlDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteDataStore;
import com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteSnapshot;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

@Timeout(60)
@DisplayName("Data snapshots")
class DataSnapshotsTest {
    private static final Instant START = Instant.parse("2026-12-27T17:05:12Z");
    private static final long PLENTY = 1L << 40;
    private static final String EMPTIED = "The last data snapshots had 200 rows of wallet, but plugins/UltiTools/sqliteDB/wallet.db"
            + " is now empty or missing. ";

    @RegisterExtension
    final FrameworkMessagesExtension language = new FrameworkMessagesExtension();
    @TempDir
    Path root;

    private final List<LogRecord> log = new ArrayList<>();
    private final Logger logger = Logger.getAnonymousLogger();
    private final List<Connection> open = new ArrayList<>();
    private SQLiteSnapshot copier = new SQLiteSnapshot();
    private DataStore store = mock(SQLiteDataStore.class);
    /** What the store has opened besides every file in {@code sqliteDB}. */
    private final List<StoredData> external = new ArrayList<>();
    private boolean enabled = true;
    private String framework = "7.14.0";
    private String wallet = "1.3.0";
    private boolean running = true;
    private long free = PLENTY;
    private Instant now = START;
    private Path data;

    @BeforeEach
    void prepare() throws IOException {
        data = Files.createDirectories(root.resolve("plugins/UltiTools"));
        Files.createDirectories(data.resolve("sqliteDB"));
        when(((SQLiteDataStore) store).usedFiles()).thenAnswer(call -> usedFiles());
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord line) {
                log.add(line);
            }

            @Override
            public void flush() { /* Nothing is buffered. */ }

            @Override
            public void close() { /* Nothing is held. */ }
        });
    }

    @AfterEach
    void closeDatabases() throws SQLException {
        for (Connection connection : open) {
            connection.close();
        }
    }

    private List<StoredData> usedFiles() throws IOException {
        List<StoredData> used = new ArrayList<>(external);
        try (Stream<Path> files = Files.list(data.resolve("sqliteDB"))) {
            files.filter(file -> file.toString().endsWith(".db")).forEach(file -> {
                String name = file.getFileName().toString().replace(".db", "");
                used.add(new StoredData(name, "wallet".equals(name) ? wallet : null, true, file));
            });
        }
        return used;
    }

    private DataSnapshots snapshots() {
        var clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.ofHours(11);
            }

            @Override
            public Clock withZone(ZoneId zone) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Instant instant() {
                return now;
            }
        };
        return new DataSnapshots(new DataSnapshots.Setup(root, data, framework, () -> enabled, () -> store,
                used -> running, clock, at -> free, logger), copier);
    }

    /** A start with this wallet version, up to the moment the module opens its data. */
    private DataSnapshots start(String version) {
        wallet = version;
        now = now.plusSeconds(60);
        DataSnapshots snapshots = snapshots();
        snapshots.deleteUnfinished();
        snapshots.saveBeforeUpgrade(new StoredData("wallet", version, true, module("wallet")));
        return snapshots;
    }

    private List<String> upgrades() throws IOException {
        return folders().stream().filter(name -> name.endsWith("-upgrade")).toList();
    }

    private long rowsIn(String folder) throws SQLException {
        return count(in(folder, "modules/wallet.db.snapshot"), "SELECT COUNT(*) FROM wallets");
    }

    private static com.google.gson.JsonElement upgrade(String owner, String from, String to) {
        return JsonParser.parseString("[{\"owner\": \"" + owner + "\", \"from\": " + (from == null ? null : '"' + from + '"')
                + ", \"to\": \"" + to + "\"}]");
    }

    /** What a module does to its data while it runs. */
    private void addRow(String id) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + module("wallet"));
             var insert = connection.prepareStatement("INSERT INTO wallets (id) VALUES (?)")) {
            insert.setString(1, id);
            insert.executeUpdate();
        }
    }

    private Connection database(Path file) throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
        open.add(connection);
        return connection;
    }

    private Path module(String name) {
        return data.resolve("sqliteDB").resolve(name + ".db");
    }

    /** A database of a module that has run and stopped. */
    private void stoppedModule(String name, int rows) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + module(name));
             var statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("CREATE TABLE wallets (id TEXT PRIMARY KEY, money INTEGER, note TEXT)");
            statement.execute("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < " + rows
                    + ") INSERT INTO wallets SELECT 'player' || i, 100, hex(randomblob(200)) FROM n");
        }
    }

    private void damage(Path file) throws IOException {
        try (var bytes = new RandomAccessFile(file.toFile(), "rw")) {
            bytes.seek(4096);
            bytes.write(new byte[4096]);
        }
    }

    private static long count(Path file, String sql) throws SQLException {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file);
             var statement = connection.createStatement();
             // nosemgrep: java_inject_rule-SqlInjection, java.lang.security.audit.formatted-sql-string.formatted-sql-string -- fixed test queries.
             var result = statement.executeQuery(sql)) {
            return result.getLong(1);
        }
    }

    private List<String> folders() throws IOException {
        if (!Files.exists(data.resolve("snapshots"))) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(data.resolve("snapshots"))) {
            return children.map(child -> child.getFileName().toString()).sorted().toList();
        }
    }

    private Path in(String folder, String file) {
        return data.resolve("snapshots").resolve(folder).resolve(file);
    }

    private JsonObject list(String folder) throws IOException {
        return JsonParser.parseString(Files.readString(in(folder, "snapshot.json"))).getAsJsonObject();
    }

    private List<String> lines(Level level) {
        return log.stream().filter(line -> line.getLevel() == level).map(LogRecord::getMessage).toList();
    }

    private void nextDay() {
        now = now.plus(Duration.ofHours(24));
    }

    @Test
    @DisplayName("commits that are only in the -wal file are in the snapshot, while a copy of the .db file lacks them")
    void commitsInTheWalFile() throws Exception {
        Connection writer = database(module("wallet"));
        try (var statement = writer.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA wal_autocheckpoint=0");
            statement.execute("CREATE TABLE wallets (id INTEGER PRIMARY KEY)");
            statement.execute("PRAGMA wal_checkpoint(TRUNCATE)");
            for (int i = 0; i < 50; i++) {
                statement.execute("INSERT INTO wallets VALUES (" + i + ")");
            }
        }
        Path plainCopy = Files.copy(module("wallet"), root.resolve("plain.db"));

        snapshots().saveDaily();

        assertThat(count(plainCopy, "SELECT COUNT(*) FROM wallets")).as("control").isZero();
        Path copy = in("2026-12-28_040512-daily", "modules/wallet.db.snapshot");
        assertThat(count(copy, "SELECT COUNT(*) FROM wallets")).isEqualTo(50);
        assertThat(count(module("wallet"), "SELECT COUNT(*) FROM wallets")).isEqualTo(50);
    }

    @Test
    @DisplayName("a snapshot taken during transfers holds every transfer whole")
    void transfersDuringTheCopy() throws Exception {
        stoppedModule("wallet", 20_000);
        Connection writer = database(module("wallet"));
        writer.setAutoCommit(false);
        var stop = new AtomicBoolean();
        var transfers = CompletableFuture.supplyAsync(() -> {
            int done = 0;
            try (var statement = writer.createStatement()) {
                for (; !stop.get(); done++) {
                    int from = done % 10_000 + 1;
                    statement.execute("UPDATE wallets SET money = money - 7 WHERE id = 'player" + from + "'");
                    statement.execute("UPDATE wallets SET money = money + 7 WHERE id = 'player" + (from + 10_000) + "'");
                    writer.commit();
                }
            } catch (SQLException failure) {
                throw new IllegalStateException(failure);
            }
            return done;
        });
        try {
            snapshots().saveDaily();
        } finally {
            stop.set(true);
        }

        assertThat(transfers.get(10, TimeUnit.SECONDS)).as("control: money moved").isPositive();
        Path copy = in(folders().getFirst(), "modules/wallet.db.snapshot");
        assertThat(count(copy, "SELECT SUM(money) FROM wallets")).isEqualTo(2_000_000);
    }

    @Test
    @DisplayName("snapshot.json has exactly the promised names, and RESTORE.txt names every file and its place")
    void listAndGuide() throws Exception {
        stoppedModule("wallet", 3);
        stoppedModule("removed", 1);
        stoppedModule("UltiTools", 2);
        Path shop = Files.createDirectories(root.resolve("plugins/MyShop"));
        Files.copy(module("removed"), shop.resolve("data.db"));

        external.add(new StoredData("MyShop", "2.0", false, shop.resolve("data.db")));
        snapshots().saveDaily();

        assertThat(folders()).containsExactly("2026-12-28_040512-daily");
        JsonObject list = list("2026-12-28_040512-daily");
        list.getAsJsonArray("entries").forEach(entry ->
                assertThat(entry.getAsJsonObject().remove("bytes").getAsLong()).isPositive());
        assertThat(list).isEqualTo(JsonParser.parseString("""
                {"format": 1, "kind": "daily", "created": "2026-12-28T04:05:12+11:00", "framework": "7.14.0",
                 "storage": "sqlite", "upgrades": [], "entries": [
                  {"owner": "framework", "version": "7.14.0", "status": "complete",
                   "source": "plugins/UltiTools/sqliteDB/UltiTools.db", "file": "modules/UltiTools.db.snapshot",
                   "rows": {"wallets": 2}, "problem": null},
                  {"owner": "module:removed", "version": null, "status": "complete",
                   "source": "plugins/UltiTools/sqliteDB/removed.db", "file": "modules/removed.db.snapshot",
                   "rows": {"wallets": 1}, "problem": null},
                  {"owner": "module:wallet", "version": "1.3.0", "status": "complete",
                   "source": "plugins/UltiTools/sqliteDB/wallet.db", "file": "modules/wallet.db.snapshot",
                   "rows": {"wallets": 3}, "problem": null},
                  {"owner": "plugin:MyShop", "version": "2.0", "status": "complete",
                   "source": "plugins/MyShop/data.db", "file": "plugins/MyShop.db.snapshot",
                   "rows": {"wallets": 1}, "problem": null}]}"""));
        assertThat(Files.readString(in("2026-12-28_040512-daily", "RESTORE.txt")))
                .contains("(2026-12-28_040512-daily)", "  modules/wallet.db.snapshot  ->  plugins/UltiTools/sqliteDB/wallet.db\n",
                        "  plugins/MyShop.db.snapshot  ->  plugins/MyShop/data.db\n", "怎样恢复", "-journal")
                .doesNotContain("{");
        assertThat(lines(Level.INFO)).singleElement().asString()
                .startsWith("Data snapshot saved and checked: plugins/UltiTools/snapshots/2026-12-28_040512-daily (4 data file(s), 7 rows, ");
        assertThat(lines(Level.WARNING)).isEmpty();
    }

    @Test
    @DisplayName("the restore steps bring the old data back")
    void manualRestore() throws Exception {
        stoppedModule("wallet", 3);
        snapshots().saveDaily();
        try (Connection newer = DriverManager.getConnection("jdbc:sqlite:" + module("wallet"));
             var delete = newer.prepareStatement("DELETE FROM wallets")) {
            delete.executeUpdate();
        }
        assertThat(count(module("wallet"), "SELECT COUNT(*) FROM wallets")).as("control").isZero();

        for (String suffix : List.of("", "-wal", "-shm", "-journal")) {
            Files.deleteIfExists(module("wallet").resolveSibling("wallet.db" + suffix));
        }
        Files.copy(in(folders().getFirst(), "modules/wallet.db.snapshot"), module("wallet"));

        assertThat(count(module("wallet"), "SELECT SUM(money) FROM wallets")).isEqualTo(300);
    }

    @Test
    @DisplayName("a damaged file is named, the other files are saved, and its last good copy outlives ten days")
    void damagedFile() throws Exception {
        stoppedModule("wallet", 200);
        stoppedModule("guilds", 5);
        DataSnapshots snapshots = snapshots();
        snapshots.saveDaily();
        String good = folders().getFirst();
        damage(module("wallet"));

        for (int day = 0; day < 10; day++) {
            nextDay();
            snapshots.saveDaily();
            assertThat(folders()).contains(good).hasSizeLessThanOrEqualTo(4);
        }

        String last = folders().getLast();
        JsonObject entry = list(last).getAsJsonArray("entries").get(1).getAsJsonObject();
        assertThat(entry.get("owner").getAsString()).isEqualTo("module:wallet");
        assertThat(entry.get("status").getAsString()).isEqualTo("failed");
        assertThat(entry.get("file").isJsonNull()).isTrue();
        assertThat(entry.get("problem").getAsString()).contains("malformed");
        assertThat(in(last, "modules/wallet.db.snapshot")).doesNotExist();
        assertThat(count(in(last, "modules/guilds.db.snapshot"), "SELECT COUNT(*) FROM wallets")).isEqualTo(5);
        assertThat(Files.readString(in(last, "RESTORE.txt")))
                .contains("  ../" + good + "/modules/wallet.db.snapshot  ->  plugins/UltiTools/sqliteDB/wallet.db\n");
        assertThat(lines(Level.WARNING)).hasSize(10).allSatisfy(line -> assertThat(line)
                .startsWith("The data snapshot does not contain wallet, because plugins/UltiTools/sqliteDB/wallet.db is damaged (")
                .contains("The last good copy is in plugins/UltiTools/snapshots/" + good + ","));

        Files.copy(in(good, "modules/wallet.db.snapshot"), module("wallet"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        try (var statement = database(module("wallet")).createStatement()) {
            // As the framework does when it opens a file.
            statement.execute("PRAGMA journal_mode=WAL");
        }
        for (int day = 0; day < 3; day++) {
            assertThat(folders()).contains(good);
            nextDay();
            snapshots.saveDaily();
        }
        assertThat(folders()).doesNotContain(good).hasSize(3);
    }

    @Test
    @DisplayName("a copy that was written without an error but fails its check is not kept")
    void copyFailsItsCheck() throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + module("wallet"));
             var statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("CREATE TABLE wallets (id TEXT PRIMARY KEY, money INTEGER)");
            statement.execute("INSERT INTO wallets (id) VALUES ('alice')");
            // A row without a value that the table requires. SQLite copies it as it is; only its check reports it.
            statement.execute("PRAGMA writable_schema=ON");
            statement.execute("UPDATE sqlite_master SET sql = 'CREATE TABLE wallets (id TEXT PRIMARY KEY, money INTEGER NOT NULL)'"
                    + " WHERE name = 'wallets'");
            statement.execute("PRAGMA writable_schema=RESET");
        }
        stoppedModule("guilds", 5);

        snapshots().saveDaily();

        JsonObject entry = list(folders().getFirst()).getAsJsonArray("entries").get(1).getAsJsonObject();
        assertThat(entry.get("owner").getAsString()).isEqualTo("module:wallet");
        assertThat(entry.get("status").getAsString()).isEqualTo("failed");
        assertThat(entry.get("problem").getAsString()).contains("the copy failed its check: NULL value in wallets.money");
        assertThat(in(folders().getFirst(), "modules/wallet.db.snapshot")).doesNotExist();
    }

    /** What the framework creates when a module opens its database and there is none. */
    private void emptyDatabase() throws Exception {
        for (String suffix : List.of("", "-wal", "-shm")) {
            Files.deleteIfExists(module("wallet").resolveSibling("wallet.db" + suffix));
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + module("wallet"));
             var statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("CREATE TABLE wallets (id TEXT PRIMARY KEY, money INTEGER, note TEXT)");
        }
    }

    @Test
    @DisplayName("an empty database in place of a damaged one does not push out the last good copy; three newer good ones do")
    void emptyAfterDamage() throws Exception {
        stoppedModule("wallet", 200);
        stoppedModule("guilds", 5);
        DataSnapshots snapshots = snapshots();
        snapshots.saveDaily();
        String good = folders().getFirst();
        damage(module("wallet"));
        for (int day = 0; day < 5; day++) {
            nextDay();
            snapshots.saveDaily();
        }
        log.clear();
        emptyDatabase();

        for (int day = 0; day < 5; day++) {
            nextDay();
            snapshots.saveDaily();
            assertThat(folders()).contains(good).hasSize(4);
        }

        assertThat(lines(Level.WARNING)).singleElement().asString()
                .startsWith(EMPTIED + "The last good copy is in plugins/UltiTools/snapshots/" + good + ",");
        assertThat(Files.readString(in(folders().getLast(), "RESTORE.txt")))
                .contains("  ../" + good + "/modules/wallet.db.snapshot  ->  plugins/UltiTools/sqliteDB/wallet.db\n");
        addRow("new player");
        for (int day = 0; day < 3; day++) {
            assertThat(folders()).contains(good);
            nextDay();
            snapshots.saveDaily();
        }
        assertThat(folders()).doesNotContain(good).hasSize(3);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("a file that is suddenly empty or gone keeps its last good copy, and one warning says so")
    void emptyOrMissingFile(boolean missing) throws Exception {
        stoppedModule("wallet", 200);
        stoppedModule("guilds", 5);
        DataSnapshots snapshots = snapshots();
        snapshots.saveDaily();
        String good = folders().getFirst();
        if (missing) {
            Files.delete(module("wallet"));
        } else {
            emptyDatabase();
        }

        for (int day = 0; day < 5; day++) {
            nextDay();
            snapshots.saveDaily();
        }

        assertThat(folders()).contains(good).hasSize(4);
        assertThat(lines(Level.WARNING)).singleElement().asString().startsWith(EMPTIED);
    }

    @Test
    @DisplayName("a snapshots folder without write access is reported once, not at every check")
    void notWritable() throws Exception {
        stoppedModule("wallet", 1);
        Path folder = Files.createDirectories(data.resolve("snapshots"));
        assumeTrue(folder.toFile().setWritable(false) && !Files.isWritable(folder));
        DataSnapshots snapshots = snapshots();
        try {
            for (int check = 0; check < 4; check++) {
                snapshots.saveDaily();
                now = now.plus(Duration.ofMinutes(30));
            }
        } finally {
            assertThat(folder.toFile().setWritable(true)).isTrue();
        }

        assertThat(lines(Level.WARNING)).hasSize(1);
    }

    @Test
    @DisplayName("a data.db that the framework has not opened is left alone")
    void fileOfThePluginItself() throws Exception {
        stoppedModule("wallet", 1);
        Path own = Files.createDirectories(root.resolve("plugins/OwnFiles"));
        Files.writeString(own.resolve("data.db"), "not a database");

        snapshots().saveDaily();

        assertThat(list(folders().getFirst()).getAsJsonArray("entries")).hasSize(1);
        assertThat(lines(Level.WARNING)).isEmpty();
    }

    @Test
    @DisplayName("nothing could be copied: no folder appears, the old ones stay, and the reason is logged once")
    void nothingCopied() throws Exception {
        stoppedModule("wallet", 200);
        DataSnapshots snapshots = snapshots();
        snapshots.saveDaily();
        List<String> before = folders();
        damage(module("wallet"));
        nextDay();

        snapshots.saveDaily();
        snapshots.saveDaily();

        assertThat(folders()).isEqualTo(before);
        assertThat(lines(Level.WARNING)).hasSize(1);
    }

    @Test
    @DisplayName("a full disk ends the whole snapshot and leaves the old ones and the data alone")
    void fullDisk() throws Exception {
        stoppedModule("guilds", 5);
        stoppedModule("wallet", 5);
        DataSnapshots first = snapshots();
        first.saveDaily();
        List<String> before = folders();
        copier = spy(copier);
        doThrow(new SQLiteException("database or disk is full", SQLiteErrorCode.SQLITE_FULL))
                .when(copier).copy(eq(module("wallet")), any(), anyBoolean());
        nextDay();

        snapshots().saveDaily();

        assertThat(folders()).isEqualTo(before);
        assertThat(lines(Level.WARNING)).singleElement().asString().startsWith("No data snapshot was saved: ")
                .contains("database or disk is full");
        assertThat(count(module("wallet"), "SELECT COUNT(*) FROM wallets")).isEqualTo(5);
    }

    @Test
    @DisplayName("one a day, three stay; renamed folders, foreign folders and newer formats are never touched")
    void retention() throws Exception {
        stoppedModule("wallet", 1);
        DataSnapshots snapshots = snapshots();
        snapshots.saveDaily();
        now = now.plus(Duration.ofHours(23));
        snapshots.saveDaily();
        assertThat(folders()).as("not a day old yet").hasSize(1);
        now = now.plus(Duration.ofHours(1));
        Path folder = data.resolve("snapshots");
        Files.move(folder.resolve(folders().getFirst()), folder.resolve("before the wipe"));
        Files.createDirectories(folder.resolve("2020-01-01_000000-daily"));
        Path newer = Files.createDirectories(folder.resolve("2020-01-02_000000-daily"));
        Files.writeString(newer.resolve("snapshot.json"),
                "{\"format\": 2, \"kind\": \"daily\", \"created\": \"2020-01-02T00:00:00Z\", \"entries\": []}");

        for (int day = 0; day < 5; day++) {
            snapshots.saveDaily();
            nextDay();
        }

        assertThat(folders()).containsExactly("2020-01-01_000000-daily", "2020-01-02_000000-daily",
                "2026-12-31_040512-daily", "2027-01-01_040512-daily", "2027-01-02_040512-daily", "before the wipe");
    }

    @Test
    @DisplayName("a clock that went back does not stop the daily snapshot")
    void clockBack() throws Exception {
        stoppedModule("wallet", 1);
        snapshots().saveDaily();
        now = now.minus(Duration.ofDays(30));

        snapshots().saveDaily();

        assertThat(folders()).containsExactly("2026-11-28_040512-daily", "2026-12-28_040512-daily");
    }

    @Test
    @DisplayName("a start deletes only what an interrupted snapshot left")
    void unfinishedFolders() throws Exception {
        stoppedModule("wallet", 1);
        Path folder = data.resolve("snapshots");
        Files.createDirectories(folder.resolve("2026-12-26_040512-daily.partial/modules"));
        Files.writeString(folder.resolve("2026-12-26_040512-daily.partial/modules/wallet.db.snapshot"), "half");
        Files.createDirectories(folder.resolve("mine.partial"));

        snapshots().deleteUnfinished();

        assertThat(folders()).containsExactly("mine.partial");
    }

    @Test
    @DisplayName("too little free space: a warning, once, and nothing is written")
    void noSpace() throws Exception {
        stoppedModule("wallet", 200);
        free = 2 * Files.size(module("wallet")) - 1;
        DataSnapshots snapshots = snapshots();

        snapshots.saveDaily();
        snapshots.saveDaily();

        assertThat(folders()).isEmpty();
        assertThat(lines(Level.WARNING)).singleElement().asString().startsWith("No data snapshot was saved: it needs about 0.");
        free++;
        snapshots.saveDaily();
        assertThat(folders()).hasSize(1);
    }

    @Test
    @DisplayName("data over 1 GB is not copied, which is said once even across restarts")
    void tooLarge() throws Exception {
        stoppedModule("wallet", 1);
        try (var wal = new RandomAccessFile(module("wallet") + "-wal", "rw")) {
            wal.setLength(DataSnapshots.MAX_BYTES);
        }
        copier = mock(SQLiteSnapshot.class);

        snapshots().saveDaily();
        snapshots().saveDaily();

        verifyNoInteractions(copier);
        assertThat(lines(Level.WARNING)).singleElement().asString()
                .startsWith("UltiTools manages 1.0 GB of data, more than 1 GB, so it saves no data snapshots.");
    }

    @Test
    @DisplayName("nothing happens when switched off, without data, and on MySQL")
    void nothingToDo() throws Exception {
        snapshots().saveDaily();
        stoppedModule("wallet", 1);
        enabled = false;
        snapshots().saveDaily();
        start("1.4.0").check();
        enabled = true;
        store = mock(MysqlDataStore.class);
        snapshots().saveDaily();

        assertThat(data.resolve("snapshots")).doesNotExist();
        assertThat(log).isEmpty();
    }

    @Test
    @DisplayName("a changed version: the data is saved before it is opened, once, however often the server then crashes")
    void changedVersion() throws Exception {
        stoppedModule("wallet", 5);
        start("1.2.0").check();
        start("1.2.0");
        assertThat(upgrades()).as("control: the same version saves nothing more").hasSize(1);
        log.clear();

        start("1.3.0");
        String saved = upgrades().getLast();
        for (int crash = 0; crash < 3; crash++) {
            addRow("written by 1.3.0, " + crash);
            start("1.3.0");
        }

        assertThat(upgrades()).hasSize(2).last().isEqualTo(saved);
        assertThat(rowsIn(saved)).isEqualTo(5);
        JsonObject list = list(saved);
        assertThat(list.get("kind").getAsString()).isEqualTo("upgrade");
        assertThat(list.getAsJsonArray("entries")).hasSize(1);
        assertThat(list.get("upgrades")).isEqualTo(upgrade("module:wallet", "1.2.0", "1.3.0"));
        assertThat(lines(Level.INFO)).singleElement().asString().startsWith("Data snapshot of wallet saved and checked before"
                + " its data is opened (wallet 1.2.0 -> 1.3.0): plugins/UltiTools/snapshots/" + saved + " (5 rows, ");

        start("1.3.0").check();
        start("1.3.0");
        assertThat(upgrades()).as("1.3.0 ran well").hasSize(2);
    }

    /** Rows of JSON data that a module or plugin left on disk. */
    private Path json(Path folder, String... rows) throws IOException {
        Path table = Files.createDirectories(folder.resolve("wallets"));
        for (String row : rows) {
            Files.writeString(table.resolve(row + ".json"), "{\"id\": \"" + row + "\"}");
        }
        return table;
    }

    /** A JSON store that has opened these data. */
    private void jsonStore(StoredData... used) {
        var json = spy(new JsonStore(data.resolve("data").toString()));
        doReturn(List.of(used)).when(json).usedFiles();
        store = json;
    }

    private StoredData jsonWallet() {
        return new StoredData("wallet", wallet, true, data.resolve("data/wallet"));
    }

    @Test
    @DisplayName("JSON data of modules and external plugins is saved as one zip file each")
    void jsonData() throws Exception {
        Path shop = root.resolve("plugins/MyShop/data");
        json(jsonWallet().path(), "alice", "bob");
        json(shop, "carol");
        jsonStore(jsonWallet(), new StoredData("MyShop", "2.0", false, shop));

        snapshots().saveDaily();

        String saved = "2026-12-28_040512-daily";
        assertThat(list(saved).get("storage").getAsString()).isEqualTo("json");
        var entries = list(saved).getAsJsonArray("entries");
        entries.forEach(entry -> assertThat(entry.getAsJsonObject().remove("bytes").getAsLong()).isPositive());
        assertThat(entries).isEqualTo(JsonParser.parseString("""
                [{"owner": "module:wallet", "version": "1.3.0", "status": "complete",
                  "source": "plugins/UltiTools/data/wallet", "file": "modules/wallet.json.zip",
                  "rows": {"wallets": 2}, "problem": null},
                 {"owner": "plugin:MyShop", "version": "2.0", "status": "complete",
                  "source": "plugins/MyShop/data", "file": "plugins/MyShop.json.zip",
                  "rows": {"wallets": 1}, "problem": null}]"""));
        assertThat(in(saved, "modules/wallet.json.zip")).isRegularFile();
        assertThat(Files.readString(in(saved, "RESTORE.txt")))
                .contains("  modules/wallet.json.zip  ->  plugins/UltiTools/data/wallet\n", ".ultitools-journal");
        assertThat(lines(Level.WARNING)).isEmpty();
    }

    @Test
    @DisplayName("unreadable JSON files are named, and the last complete snapshot stays until there are three newer ones")
    void incompleteJson() throws Exception {
        Path table = json(jsonWallet().path(), "alice", "bob");
        jsonStore(jsonWallet());
        DataSnapshots snapshots = snapshots();
        snapshots.saveDaily();
        String good = folders().getFirst();
        Files.writeString(table.resolve("bob.json"), "{ half");

        for (int day = 0; day < 5; day++) {
            nextDay();
            snapshots.saveDaily();
            assertThat(folders()).contains(good);
        }

        JsonObject entry = list(folders().getLast()).getAsJsonArray("entries").get(0).getAsJsonObject();
        assertThat(entry.get("status").getAsString()).isEqualTo("incomplete");
        assertThat(entry.get("problem").getAsString()).isEqualTo("wallets/bob.json");
        assertThat(entry.get("file").getAsString()).isEqualTo("modules/wallet.json.zip");
        assertThat(lines(Level.WARNING)).hasSize(5).allSatisfy(line -> assertThat(line).startsWith(
                "The data snapshot has wallet, but plugins/UltiTools/data/wallet contains files that are not valid JSON.")
                .contains(": wallets/bob.json. The last good copy is in plugins/UltiTools/snapshots/" + good + ","));

        json(jsonWallet().path(), "bob");
        for (int day = 0; day < 3; day++) {
            assertThat(folders()).contains(good);
            nextDay();
            snapshots.saveDaily();
        }
        assertThat(folders()).doesNotContain(good).hasSize(3);
    }

    /** The line of the guide in the newest snapshot that says where the data of the wallet belongs. */
    private String guideLine() throws IOException {
        return Files.readString(in(folders().stream().filter(name -> name.endsWith("-daily")).toList().getLast(), "RESTORE.txt"))
                .lines().filter(line -> line.contains("  ->  ")).findFirst().orElseThrow();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("after a change from SQLite to JSON, the guide and the log do not point to the SQLite copy")
    void fromSqliteToJson(boolean unreadable) throws Exception {
        stoppedModule("wallet", 5);
        snapshots().saveDaily();
        Path table = json(jsonWallet().path());
        if (unreadable) {
            Files.writeString(table.resolve("bob.json"), "{ half");
        }
        jsonStore(jsonWallet());
        nextDay();

        snapshots().saveDaily();

        assertThat(guideLine()).isEqualTo("  modules/wallet.json.zip  ->  plugins/UltiTools/data/wallet");
        assertThat(lines(Level.WARNING)).hasSize(unreadable ? 1 : 0)
                .allSatisfy(line -> assertThat(line).endsWith("There is no earlier good copy in the snapshots folder."));
    }

    @Test
    @DisplayName("after a change from JSON to SQLite, the guide and the log do not point to the JSON copy")
    void fromJsonToSqlite() throws Exception {
        DataStore sqlite = store;
        json(jsonWallet().path(), "alice");
        jsonStore(jsonWallet());
        snapshots().saveDaily();
        store = sqlite;
        emptyDatabase();
        nextDay();

        snapshots().saveDaily();

        assertThat(guideLine()).isEqualTo("  modules/wallet.db.snapshot  ->  plugins/UltiTools/sqliteDB/wallet.db");
        assertThat(lines(Level.WARNING)).isEmpty();
    }

    @Test
    @DisplayName("good copies of SQLite data do not push out the last good copy of JSON data")
    void lastGoodCopyOfTheOtherStorage() throws Exception {
        DataStore sqlite = store;
        Path table = json(jsonWallet().path(), "alice", "bob");
        jsonStore(jsonWallet());
        snapshots().saveDaily();
        String good = folders().getFirst();
        Files.writeString(table.resolve("bob.json"), "{ half");
        nextDay();
        snapshots().saveDaily();
        store = sqlite;
        stoppedModule("wallet", 5);

        for (int day = 0; day < 5; day++) {
            nextDay();
            snapshots().saveDaily();
        }

        assertThat(folders()).contains(good);
    }

    @Test
    @DisplayName("large files that a plugin keeps beside its tables do not count, because they are not copied")
    void largeFilesOfThePlugin() throws Exception {
        json(jsonWallet().path(), "alice");
        Path shop = root.resolve("plugins/MyShop/data");
        json(shop, "carol");
        for (String own : List.of("map.bin", "wallets/map.bin", "maps/deep/map.json")) {
            Files.createDirectories(shop.resolve(own).getParent());
            try (var large = new RandomAccessFile(shop.resolve(own).toFile(), "rw")) {
                large.setLength(DataSnapshots.MAX_BYTES + 1);
            }
        }
        jsonStore(jsonWallet(), new StoredData("MyShop", "2.0", false, shop));

        snapshots().saveDaily();

        assertThat(lines(Level.WARNING)).isEmpty();
        assertThat(list(folders().getFirst()).getAsJsonArray("entries")).hasSize(2);
    }

    @Test
    @DisplayName("an incomplete snapshot is not called a good copy")
    void onlyIncompleteJson() throws Exception {
        Files.writeString(json(jsonWallet().path(), "alice").resolve("bob.json"), "{ half");
        jsonStore(jsonWallet());
        DataSnapshots snapshots = snapshots();
        snapshots.saveDaily();
        nextDay();
        snapshots.saveDaily();

        assertThat(lines(Level.WARNING)).hasSize(2)
                .allSatisfy(line -> assertThat(line).endsWith("There is no earlier good copy in the snapshots folder."));
    }

    @Test
    @DisplayName("a changed version saves JSON data too, and more than 1 GB is not saved")
    void jsonBeforeAnUpgrade() throws Exception {
        Path table = json(jsonWallet().path(), "alice");
        jsonStore(jsonWallet());
        DataSnapshots snapshots = snapshots();
        snapshots.saveBeforeUpgrade(jsonWallet());
        snapshots.check();
        wallet = "1.4.0";
        now = now.plusSeconds(60);

        snapshots().saveBeforeUpgrade(jsonWallet());

        assertThat(upgrades()).hasSize(2);
        assertThat(list(upgrades().getLast()).get("storage").getAsString()).isEqualTo("json");
        assertThat(list(upgrades().getLast()).get("upgrades")).isEqualTo(upgrade("module:wallet", "1.3.0", "1.4.0"));
        try (var large = new RandomAccessFile(table.resolve("large.json").toFile(), "rw")) {
            large.setLength(DataSnapshots.MAX_BYTES + 1);
        }
        nextDay();
        snapshots().saveDaily();
        assertThat(folders()).filteredOn(name -> name.endsWith("-daily")).hasSize(1);
        assertThat(lines(Level.WARNING)).singleElement().asString().contains("more than 1 GB");
    }

    @Test
    @DisplayName("another version of the framework counts for the data of every module")
    void changedFramework() throws Exception {
        stoppedModule("wallet", 5);
        start("1.2.0").check();
        framework = "7.15.0";

        start("1.2.0");

        assertThat(upgrades()).hasSize(2);
        assertThat(list(upgrades().getLast()).get("upgrades")).isEqualTo(upgrade("framework", "7.14.0", "7.15.0"));
    }

    @Test
    @DisplayName("data without a record of its version is saved at the first start, and also after the record is lost")
    void noRecord() throws Exception {
        start("1.2.0");
        assertThat(folders()).as("no data yet").isEmpty();
        stoppedModule("wallet", 5);

        start("1.2.0").check();
        assertThat(upgrades()).hasSize(1);
        assertThat(list(upgrades().getFirst()).get("upgrades")).isEqualTo(upgrade("module:wallet", null, "1.2.0"));
        assertThat(lines(Level.INFO).getFirst()).contains("(wallet ? -> 1.2.0)");
        Path record = data.resolve("snapshots/versions-sqlite.json");
        Files.writeString(record, "{ damaged");
        start("1.2.0").check();
        assertThat(upgrades()).hasSize(2);
        String old = upgrades().getFirst();
        Files.writeString(record, "{\"ranWell\": {\"module:wallet\": {\"own\": \"1.2.0\"}}, \"saved\": {}}");
        start("1.2.0");
        assertThat(upgrades()).as("a record without the framework's version").hasSize(2).doesNotContain(old);
    }

    @Test
    @DisplayName("an update that was undone and is tried again later is saved again")
    void undoneUpdate() throws Exception {
        stoppedModule("wallet", 5);
        start("1.2.0").check();
        start("1.3.0");
        start("1.2.0").check();
        addRow("a week later");

        start("1.3.0");

        assertThat(upgrades()).hasSize(2);
        assertThat(rowsIn(upgrades().getLast())).isEqualTo(6);
    }

    @Test
    @DisplayName("a module that opened its data but did not start keeps its old record")
    void moduleThatDidNotStart() throws Exception {
        stoppedModule("wallet", 5);
        start("1.2.0").check();
        running = false;
        start("1.3.0").check();
        addRow("saved by hand");

        start("1.4.0");

        assertThat(list(upgrades().getLast()).get("upgrades")).isEqualTo(upgrade("module:wallet", "1.2.0", "1.4.0"));
        assertThat(rowsIn(upgrades().getLast())).isEqualTo(6);
    }

    @Test
    @DisplayName("3 daily and, for each module, 2 upgrade snapshots stay, so that one module's updates do not push out another's")
    void separateQuotas() throws Exception {
        stoppedModule("wallet", 1);
        stoppedModule("guilds", 1);
        snapshots().saveBeforeUpgrade(new StoredData("guilds", "1", true, module("guilds")));
        String guilds = upgrades().getFirst();
        for (int day = 0; day < 6; day++) {
            start("1." + day).check();
            nextDay();
        }

        assertThat(folders()).filteredOn(name -> name.endsWith("-daily")).hasSize(3);
        assertThat(upgrades()).hasSize(3).contains(guilds);
        assertThat(list(upgrades().getLast()).get("upgrades")).isEqualTo(upgrade("module:wallet", "1.4", "1.5"));
    }

    @Test
    @DisplayName("no snapshot before the update: the log says the version starts without it, and the next start tries again")
    void upgradeWithoutSpace() throws Exception {
        stoppedModule("wallet", 5);
        start("1.2.0").check();
        log.clear();
        free = 0;
        start("1.3.0");

        assertThat(upgrades()).hasSize(1);
        assertThat(lines(Level.INFO)).isEmpty();
        assertThat(lines(Level.WARNING)).singleElement().asString()
                .contains(" wallet starts without a copy of its data from before the change. ")
                .doesNotContain("every 30 minutes");
        free = PLENTY;
        start("1.3.0");
        assertThat(upgrades()).hasSize(2);
    }

    @Test
    @DisplayName("each module that starts without a copy is named, also when its data is over 1 GB and that was reported before")
    void upgradesWithoutACopy() throws Exception {
        stoppedModule("wallet", 5);
        stoppedModule("guilds", 5);
        DataSnapshots snapshots = snapshots();
        free = 0;
        for (String name : List.of("wallet", "guilds", "wallet")) {
            snapshots.saveBeforeUpgrade(new StoredData(name, "2", true, module(name)));
        }
        assertThat(lines(Level.WARNING)).hasSize(2).allMatch(line -> line.contains(" is free. "))
                .anyMatch(line -> line.contains(" wallet starts without a copy"))
                .anyMatch(line -> line.contains(" guilds starts without a copy"));

        free = PLENTY;
        log.clear();
        try (var large = new RandomAccessFile(module("wallet").toFile(), "rw")) {
            large.setLength(DataSnapshots.MAX_BYTES + 1);
        }
        snapshots.saveDaily();
        assertThat(lines(Level.WARNING)).as("control: the mark is set").hasSize(1);
        snapshots().saveBeforeUpgrade(new StoredData("wallet", "2", true, module("wallet")));
        assertThat(lines(Level.WARNING)).hasSize(2).last().asString()
                .startsWith("wallet has 1.0 GB of data, more than 1 GB").contains(" wallet starts without a copy");
    }

    @Test
    @DisplayName("crashes after an update do not push out the snapshot from before it when the record cannot be written")
    void recordNotWritable() throws Exception {
        stoppedModule("wallet", 5);
        start("1.2.0").check();
        Files.createDirectories(data.resolve("snapshots/versions-sqlite.json.new/in the way"));
        log.clear();

        for (int crash = 0; crash < 4; crash++) {
            start("1.3.0");
            addRow("written by 1.3.0, " + crash);
        }

        assertThat(upgrades()).hasSize(2);
        assertThat(rowsIn(upgrades().getLast())).isEqualTo(5);
        assertThat(lines(Level.WARNING)).singleElement().asString().startsWith("The snapshots folder could not be updated: ");
        start("1.4.0");
        assertThat(rowsIn(upgrades().getLast())).as("another update is saved").isEqualTo(9);
    }

    @Test
    @DisplayName("an old snapshot that cannot be deleted does not make the new one count as failed")
    void cleanupFails() throws Exception {
        stoppedModule("wallet", 5);
        start("1.0").check();
        start("1.1").check();
        Path old = data.resolve("snapshots").resolve(upgrades().getFirst());
        Path locked = Files.createDirectories(old.resolve("locked"));
        Files.writeString(locked.resolve("file"), "");
        assumeTrue(locked.toFile().setWritable(false) && !locked.toFile().canWrite(), "needs a user without all rights");
        try {
            log.clear();
            start("1.2");
            start("1.2");

            assertThat(upgrades()).hasSize(2);
            assertThat(lines(Level.INFO)).hasSize(1);
            assertThat(lines(Level.WARNING)).allSatisfy(line ->
                    assertThat(line).startsWith("The snapshots folder could not be updated: "));
        } finally {
            try (Stream<Path> all = Files.walk(data.resolve("snapshots"))) {
                all.filter(path -> path.endsWith("locked")).forEach(path -> path.toFile().setWritable(true));
            }
        }
    }

    @Test
    @DisplayName("data in one storage type keeps its own record while the server uses another one")
    void otherStorage() throws Exception {
        stoppedModule("wallet", 5);
        start("1.2.0").check();
        DataStore sqlite = store;
        var mysql = mock(MysqlDataStore.class);
        when(mysql.usedBy()).thenAnswer(call -> List.of(new StoredData("wallet", wallet, true, null)));
        store = mysql;
        wallet = "1.3.0";
        snapshots().check();
        store = sqlite;

        start("1.3.0");

        assertThat(upgrades()).hasSize(2);
        assertThat(list(upgrades().getLast()).get("upgrades")).isEqualTo(upgrade("module:wallet", "1.2.0", "1.3.0"));
    }

    @Test
    @DisplayName("a file that was just restored is not in WAL mode and is still saved before the next update")
    void restoredFile() throws Exception {
        stoppedModule("wallet", 5);
        try (var statement = database(module("wallet")).createStatement()) {
            statement.execute("PRAGMA journal_mode=DELETE");
        }

        start("1.3.0");

        assertThat(upgrades()).hasSize(1);
        assertThat(lines(Level.WARNING)).isEmpty();
    }

    @Test
    @DisplayName("on MySQL a changed version only names the change and the command, once")
    void mysql() throws Exception {
        var mysql = mock(MysqlDataStore.class);
        store = mysql;
        when(mysql.usedBy()).thenAnswer(call -> List.of(new StoredData("wallet", wallet, true, null)));
        start("1.2.0").check();
        assertThat(log).isEmpty();
        wallet = "1.3.0";

        DataSnapshots snapshots = snapshots();
        snapshots.check();
        snapshots.check();

        assertThat(lines(Level.INFO)).singleElement().asString()
                .startsWith("wallet 1.2.0 -> 1.3.0: the data is in MySQL, so UltiTools saved no snapshot before this change.")
                .endsWith("mysqldump --single-transaction -h HOST -P PORT -u USER -p DATABASE > backup.sql");
        assertThat(folders()).containsExactly("versions-mysql.json");
    }

    @Test
    @DisplayName("a file that is not in WAL mode is left out, because copying it would hold up its writes")
    void withoutWal() throws Exception {
        stoppedModule("guilds", 1);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + module("wallet"));
             var create = connection.prepareStatement("CREATE TABLE wallets (id TEXT)")) {
            create.execute();
        }

        snapshots().saveDaily();

        assertThat(in(folders().getFirst(), "modules/guilds.db.snapshot")).exists();
        assertThat(in(folders().getFirst(), "modules/wallet.db.snapshot")).doesNotExist();
        assertThat(lines(Level.WARNING)).singleElement().asString()
                .contains("could not be copied (it is not in WAL mode", "There is no earlier good copy");
    }

    @Test
    @DisplayName("a stop interrupts a running copy, waits for the cleanup and leaves nothing behind")
    void stopDuringTheCopy() throws Exception {
        stoppedModule("wallet", 300_000);
        DataSnapshots snapshots = snapshots();
        var running = CompletableFuture.runAsync(snapshots::saveDaily);
        Path target = in("2026-12-28_040512-daily.partial", "modules/wallet.db.snapshot");
        while (!Files.exists(target) && !running.isDone()) {
            Thread.onSpinWait();
        }
        assertThat(running).as("control: the copy is running").isNotDone();

        long started = System.nanoTime();
        snapshots.close();

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
        assertThat(folders()).isEmpty();
        assertThat(log).isEmpty();
        running.get(5, TimeUnit.SECONDS);
        snapshots.saveDaily();
        assertThat(folders()).as("nothing starts after the stop").isEmpty();
        assertThat(count(module("wallet"), "SELECT COUNT(*) FROM wallets")).isEqualTo(300_000);
    }
}
