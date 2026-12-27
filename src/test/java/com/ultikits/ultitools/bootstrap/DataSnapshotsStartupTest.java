package com.ultikits.ultitools.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.UltiTools;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.annotations.Table;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.manager.DataSnapshots;
import com.ultikits.ultitools.utils.MockBukkitHelper;
import com.ultikits.ultitools.utils.PanelReceiverStateExtension;
import com.ultikits.ultitools.utils.ServerRoot;
import com.ultikits.ultitools.utils.TestHelper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.stream.Stream;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

/** What {@link DataSnapshots#start} connects: the data store that is in use, and the scheduler. */
@Timeout(60)
@ExtendWith({MockBukkitHelper.ServerStateExtension.class, PanelReceiverStateExtension.class,
        TestHelper.UltiToolsStateExtension.class})
class DataSnapshotsStartupTest {
    private static final int FIVE_MINUTES = 20 * 60 * 5;

    @TempDir
    Path root;

    @BeforeEach
    void cleanState() {
        MockBukkitHelper.ensureCleanState();
    }

    @AfterEach
    void releaseServer() {
        MockBukkitHelper.safeUnmock();
    }

    @ParameterizedTest
    @ValueSource(strings = {"sqlite", "json"})
    @DisplayName("existing data is saved before it is opened, and once more by the first regular check")
    @SuppressWarnings("PMD.JUnitTestsShouldIncludeAssert") // the assertions are in the callback
    void savesExistingData(String storage) throws Exception {
        try (var ignored = ServerRoot.overrideForTestBoot(root.toFile())) {
            RealFrameworkTestBootTest.boot(root, "datasource:\n  type: " + storage + "\n", server -> { }, framework -> {
                try {
                    assertSaves(storage, framework);
                } catch (Exception failure) {
                    throw new AssertionError(failure);
                }
            });
        }
    }

    private static void assertSaves(String storage, UltiTools framework) throws Exception {
        assertThat(framework.getDataStore().getStoreType()).isEqualTo(storage);
        Path snapshots = framework.getDataFolder().toPath().resolve("snapshots");
        var plugin = MockBukkit.loadSimple(LockerPlugin.class);
        existingRow(storage, Files.createDirectories(plugin.getDataFolder().toPath()));
        var daily = new DailySnapshotLogged();
        framework.getLogger().addHandler(daily);
        try (var running = DataSnapshots.start(framework)) {
            UltiToolsAPI.connect(plugin, Locker.class);
            var lockers = UltiToolsAPI.getDataOperator(plugin, Locker.class);
            lockers.insert(new Locker("new"));

            assertThat(folders(snapshots)).singleElement().asString().endsWith("-upgrade");
            assertThat(rowsIn(snapshots.resolve(folders(snapshots).getFirst()))).as("saved before the first use").isEqualTo(1);

            MockBukkit.getMock().getScheduler().performTicks(FIVE_MINUTES + 1);

            assertThat(daily.saved.await(20, TimeUnit.SECONDS)).as("the first regular check saved").isTrue();
            assertThat(folders(snapshots)).hasSize(2).filteredOn(name -> name.endsWith("-daily")).singleElement()
                    .satisfies(name -> assertThat(rowsIn(snapshots.resolve(name))).isEqualTo(2));
        } finally {
            framework.getLogger().removeHandler(daily);
            UltiToolsAPI.disconnect(plugin);
        }
    }

    /** What an earlier start left on disk. */
    private static void existingRow(String storage, Path folder) throws Exception {
        if ("json".equals(storage)) {
            Files.writeString(Files.createDirectories(folder.resolve("data/lockers")).resolve("old.json"), "{\"id\": \"old\"}");
            return;
        }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + folder.resolve("data.db"));
             var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE lockers (id TEXT PRIMARY KEY, owner TEXT)");
            statement.execute("INSERT INTO lockers (id) VALUES ('old')");
        }
    }

    private static List<String> folders(Path snapshots) throws Exception {
        if (!Files.exists(snapshots)) {
            return List.of();
        }
        try (Stream<Path> children = Files.list(snapshots)) {
            return children.filter(Files::isDirectory).map(child -> child.getFileName().toString()).sorted().toList();
        }
    }

    /** The rows that {@code snapshot.json} lists for the only data in the snapshot. */
    private static int rowsIn(Path snapshot) throws Exception {
        var entries = JsonParser.parseString(Files.readString(snapshot.resolve("snapshot.json"))).getAsJsonObject()
                .getAsJsonArray("entries");
        assertThat(entries).hasSize(1);
        return entries.get(0).getAsJsonObject().getAsJsonObject("rows").get("lockers").getAsInt();
    }

    /** The check runs on another thread and logs its snapshot last. */
    private static final class DailySnapshotLogged extends Handler {
        private final CountDownLatch saved = new CountDownLatch(1);

        @Override
        public void publish(LogRecord line) {
            if (line.getMessage().contains("-daily")) {
                saved.countDown();
            }
        }

        @Override
        public void flush() { /* Nothing is buffered. */ }

        @Override
        public void close() { /* Nothing is held. */ }
    }

    public static class LockerPlugin extends JavaPlugin { }

    @Table("lockers")
    public static class Locker extends BaseDataEntity<String> {
        @Column("owner")
        private String owner;

        public Locker() { }

        Locker(String id) {
            setId(id);
            owner = "somebody";
        }
    }
}
