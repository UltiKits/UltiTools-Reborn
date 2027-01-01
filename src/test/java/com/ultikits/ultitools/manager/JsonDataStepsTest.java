package com.ultikits.ultitools.manager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ultikits.testfixtures.datasteps.WalletPlugin;
import com.ultikits.testfixtures.datasteps.Wallets;
import com.ultikits.testfixtures.datasteps.Wallets.Cents;
import com.ultikits.testfixtures.datasteps.Wallets.Original;
import com.ultikits.testfixtures.datasteps.Wallets.Values;
import com.ultikits.testfixtures.datasteps.Wallets.WalletModule;
import com.ultikits.ultitools.api.UltiToolsAPI;
import com.ultikits.ultitools.interfaces.DataSteps;
import com.ultikits.ultitools.interfaces.impl.data.json.JsonStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class JsonDataStepsTest extends LiveReplacementTestBase {
    @org.junit.jupiter.api.BeforeEach
    void snapshots() {
        var setup = new DataSnapshots.Setup(folder, folder, "7.17", () -> false, () -> store,
                data -> false, java.time.Clock.systemUTC(), path -> Long.MAX_VALUE, framework.getLogger());
        org.mockito.Mockito.when(framework.getDataSnapshots()).thenReturn(new DataSnapshots(setup,
                new com.ultikits.ultitools.interfaces.impl.data.sqlite.SQLiteSnapshot()));
    }

    private Path root() {
        return folder.resolve("jsonDB/Wallets");
    }

    private static void seed(Path root, double second) throws Exception {
        var table = Files.createDirectories(root.resolve("wallet"));
        Files.writeString(table.resolve("a.json"), "{\"id\":\"a\",\"balance\":1.23,\"memo\":\"first\"}");
        Files.writeString(table.resolve("b.json"), "{\"id\":\"b\",\"balance\":" + second + "}");
    }

    private void run(DataSteps plan) {
        var module = new WalletModule(folder.toString());
        module.plan = plan;
        var host = new ModuleHost(plugins, module, WalletModule.class, WalletModule.class.getClassLoader());
        var scope = new DataScope("Wallets", folder.toFile(), Set.of(Original.class, Cents.class, Values.class, Wallets.Primitive.class,
                Wallets.OtherField.class, Wallets.StoredField.class, Wallets.WithLevel.class, Wallets.Noted.class, Wallets.CurrentNoted.class));
        DataStepRunner.run(host, scope, store);
    }

    @Test
    void retryArchivesCurrentRowsEvenWithTheSameStepId() throws Exception {
        seed(root(), 5);
        assertThatThrownBy(() -> run(Wallets::broken)).hasRootCauseMessage("broken");
        restart();
        seed(root(), 500);
        run(s -> s.convert("defaults", Original.class, Wallets.Primitive.class, (old, next) -> {
            next.visits = 1;
            return true;
        }));
        try (var files = Files.walk(folder.resolve("step-backups"))) {
            var copies = files.filter(p -> p.endsWith("data.zip")).toList();
            assertThat(copies).hasSize(2);
            assertThat(copies).anySatisfy(p -> {
                try (var zip = new ZipFile(p.toFile())) {
                    assertThat(zip.getInputStream(zip.getEntry("wallet/b.json"))).hasContent("{\"id\":\"b\",\"balance\":500.0}");
                }
            });
        }
    }

    @Test
    void writesMissingPrimitiveDefaultsButRejectsGenuineNoOps() throws Exception {
        seed(root(), 0);
        run(Wallets::defaults);
        restart();
        for (String id : new String[]{"a", "b"}) {
            String text = Files.readString(root().resolve("wallet/" + id + ".json"));
            assertThat(com.google.gson.JsonParser.parseString(text).toString())
                    .contains("\"cents\":0", "\"visits\":0", "\"rate\":0.0", "\"enabled\":false");
        }
        Files.delete(root().resolve(StepRecord.TABLE).resolve(StepRecord.key("module:Wallets", 1) + ".json"));
        assertThatThrownBy(() -> run(Wallets::defaults)).hasMessageContaining("wrote 0");
    }

    @Test
    void bothHostsConvertOnceKeepOldMembersAndSaveSeparateBackups() throws Exception {
        var plugin = MockBukkit.loadSimple(WalletPlugin.class);
        var external = plugin.getDataFolder().toPath().resolve("data");
        seed(root(), 4.56);
        seed(external, 8.77);
        var type = newLoader(Wallets.class.getPackageName()).loadClass(WalletModule.class.getName());
        var module = (com.ultikits.ultitools.abstracts.UltiToolsPlugin)
                type.getConstructor(String.class).newInstance(folder.toString());
        assertThat(plugins.register(module)).isTrue();
        assertThat(type.getField("atStart").get(module)).isEqualTo("a/123");
        try {
            assertThat(plugin.connectAndRead()).isEqualTo("b/877");
        } finally {
            UltiToolsAPI.disconnect(plugin);
        }
        assertThatThrownBy(() -> run(s -> { })).hasMessageContaining("to-cents");
        restart();
        run(Wallets::declareBoth);
        assertThat(Files.readString(root().resolve("wallet/a.json"))).contains("first", "1.23", "a/123");
        assertThat(Files.readString(root().resolve("wallet/b.json"))).contains("b/456");
        assertThat(Files.readString(external.resolve("wallet/b.json"))).contains("b/877");
        assertThat(Files.readString(root().resolve(StepRecord.TABLE).resolve(StepRecord.key("module:Wallets", 1) + ".json")))
                .contains("\"table_name\": \"wallet\"");
        try (var files = Files.walk(folder.resolve("step-backups"))) {
            var archives = files.filter(p -> p.endsWith("data.zip")).toList();
            assertThat(archives).hasSize(2);
            for (var archive : archives) {
                try (var zip = new ZipFile(archive.toFile())) {
                    assertThat(zip.getInputStream(zip.getEntry("wallet/a.json")))
                            .hasContent("{\"id\":\"a\",\"balance\":1.23,\"memo\":\"first\"}");
                }
            }
        }
    }

    @Test
    void sourceFieldMissingFromEveryRowStopsBothHostsBeforeAnyChange() throws Exception {
        var plugin = MockBukkit.loadSimple(WalletPlugin.class);
        var external = plugin.getDataFolder().toPath().resolve("data");
        seed(root(), 4.56);
        seed(external, 8.77);
        assertThatThrownBy(() -> run(Wallets::otherField)).hasMessageContainingAll("wallet.balance", "'oldBalance'",
                "@SerializedName", "OptionalColumn", "intermediate");
        plugin.plan = Wallets::otherField;
        assertThatThrownBy(plugin::connectAndRead).hasMessageContainingAll("wallet.balance", "'oldBalance'");
        restart();
        for (Path root : List.of(root(), external)) {
            assertThat(Files.readString(root.resolve("wallet/a.json")))
                    .isEqualTo("{\"id\":\"a\",\"balance\":1.23,\"memo\":\"first\"}");
            assertThat(root.resolve(StepRecord.TABLE)).doesNotExist();
        }
        run(s -> s.convert("to-cents", Wallets.StoredField.class, Wallets.Primitive.class, (old, next) -> {
            next.cents = Math.round(old.oldBalance * 100);
            return true;
        }));
        restart();
        assertThat(Files.readString(root().resolve("wallet/a.json"))).contains("\"cents\": 123");
    }

    @Test
    void optionalFieldsPartialRowsAndEmptyTablesStillConvert() throws Exception {
        seed(root(), 4.56);
        Files.writeString(root().resolve("wallet/b.json"), "{\"id\":\"b\"}");
        run(Wallets::levelToRank);
        restart();
        assertThat(Files.readString(root().resolve("wallet/b.json"))).contains("b/starter");

        Files.createDirectories(folder.resolve("jsonDB/Empty/wallet"));
        var scope = new DataScope("Empty", folder.toFile(), Set.of(Wallets.OtherField.class, Wallets.Primitive.class));
        var module = new WalletModule(folder.toString());
        module.plan = Wallets::otherField;
        DataStepRunner.run(new ModuleHost(plugins, module, WalletModule.class, WalletModule.class.getClassLoader()), scope, store);
        restart();
        assertThat(folder.resolve("jsonDB/Empty").resolve(StepRecord.TABLE)).isNotEmptyDirectory();
    }

    private static <T extends Wallets.Noted> void note(DataSteps.Steps steps, Class<T> target, boolean write) {
        steps.convert("to-cents", Original.class, target, (old, next) -> {
            next.cents = Math.round(old.balance * 100);
            return write;
        }).mayChangeNothing();
    }

    private static void receipt(DataSteps.Steps steps) {
        steps.convert("to-receipt", Wallets.Noted.class, Values.class, (old, next) -> {
            next.receipt = old.cents + "/" + old.note;
            return true;
        });
    }

    /** As on SQL, a field that an earlier step introduced counts as present even if no row has a value for it. */
    @Test
    void laterStepReadsFieldsThatAnEarlierStepLeftEmpty() throws Exception {
        seed(root(), 4.56);
        run(s -> note(s, Wallets.CurrentNoted.class, true));
        restart();
        run(s -> {
            note(s, Wallets.Noted.class, true);
            receipt(s);
        });
        restart();
        assertThat(Files.readString(root().resolve("wallet/a.json"))).contains("123/null");
    }

    @Test
    void laterStepInTheSameStartRunsAfterAStepThatSkippedEveryRow() throws Exception {
        seed(root(), 4.56);
        run(s -> {
            note(s, Wallets.Noted.class, false);
            receipt(s);
        });
        restart();
        assertThat(Files.readString(root().resolve("wallet/a.json"))).contains("null/null");
    }

    @Test
    void badRowPreventsCallbackBeforeAnyWrites() throws Exception {
        seed(root(), 4.56);
        Files.writeString(root().resolve("wallet/b.json"), "{\"id\":\"b\",\"balance\":\"oops\"}");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("unreadable").hasMessageContaining("b");
        restart();
        assertThat(Files.readString(root().resolve("wallet/a.json"))).doesNotContain("cents");
        assertThat(root().resolve(StepRecord.TABLE)).doesNotExist();
    }

    @Test
    void secondRowFailureRollsBackRowsAndHistoryTogether() throws Exception {
        seed(root(), 4.56);
        var called = new AtomicInteger();
        assertThatThrownBy(() -> run(s -> s.convert("fix", Original.class, Values.class, (old, next) -> {
            if (called.incrementAndGet() == 2) {
                throw new IllegalStateException("stop here");
            }
            next.receipt = old.getId();
            return true;
        }))).hasRootCauseMessage("stop here");
        restart();
        for (var name : new String[]{"a", "b"}) {
            assertThat(Files.readString(root().resolve("wallet/" + name + ".json"))).doesNotContain("receipt");
        }
        assertThat(root().resolve(StepRecord.TABLE)).doesNotExist();
    }

    @Test
    void knownHistoryWithUnreadableRecordNeverAllowsOlderCode() throws Exception {
        var history = Files.createDirectories(root().resolve(StepRecord.TABLE));
        Files.writeString(history.resolve("wrong.json"), "not a JSON object");
        assertThatThrownBy(() -> run(s -> { })).hasMessageContaining("unreadable");
        assertThatThrownBy(() -> run(Wallets::declareBoth)).hasMessageContaining("unreadable");
        assertThat(folder.resolve("step-backups")).doesNotExist();
    }

    @Test
    void crashBeforeCheckpointReplaysBothWritesAndHistory() throws Exception {
        seed(root(), 4.56);
        run(Wallets::declareBoth);
        assertThat(Files.readString(root().resolve("wallet/a.json"))).doesNotContain("receipt");
        var previous = store;
        openStore();
        try {
            run(Wallets::declareBoth);
            assertThat(Files.readString(root().resolve("wallet/b.json"))).contains("b/456");
            assertThatThrownBy(() -> run(s -> { })).hasMessageContaining("to-cents");
        } finally {
            previous.destroyAllOperators();
        }
    }

    @Test
    void freshInstallRecordsStepsWithoutCreatingOldTableAndRejectsDowngrade() throws Exception {
        run(s -> { });
        assertThat(root()).doesNotExist();
        assertThat(((JsonStore) store).usedFiles()).isEmpty();
        run(Wallets::declareBoth);
        restart();
        assertThat(root().resolve("wallet")).doesNotExist();
        assertThatThrownBy(() -> run(s -> { })).hasMessageContaining("to-cents");
        assertThat(root().resolve(StepRecord.TABLE)).isDirectory();
    }
}
