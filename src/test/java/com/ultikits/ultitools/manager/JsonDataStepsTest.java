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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockbukkit.mockbukkit.MockBukkit;

class JsonDataStepsTest extends LiveReplacementTestBase {
    private static final String ANN = ",\"nick\":\"Ann\",\"score\":1.5";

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
                Wallets.OtherField.class, Wallets.StoredField.class, Wallets.WithLevel.class, Wallets.Noted.class, Wallets.CurrentNoted.class,
                Wallets.FirstMember.class, Wallets.RankedMember.class, Wallets.CurrentRanked.class, Wallets.RenamedMember.class,
                Wallets.RenamedScore.class, Wallets.BareMember.class, Wallets.AliasedMember.class, Wallets.OptionalRenamed.class,
                Wallets.LastMember.class, Wallets.KeptName.class, Wallets.RenamedNick.class, Wallets.Money.class,
                Wallets.CurrentMoney.class, Wallets.BoxedMoney.class, Wallets.Gold.class, Wallets.OldPass.class, Wallets.Pass.class,
                Wallets.OldKit.class, Wallets.Kit.class));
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

    private Path members(String... rows) throws Exception {
        var table = Files.createDirectories(root().resolve("member"));
        for (int i = 0; i < rows.length; i++) {
            Files.writeString(table.resolve("m" + i + ".json"), "{\"id\":\"m" + i + "\"" + rows[i] + "}");
        }
        return table;
    }

    /** The stored names of a column differ between two classes of the chain, so the value cannot be read. */
    @ParameterizedTest
    @ValueSource(strings = {"next step", "skipped row", "primitive", "two steps later", "alias dropped", "optional source"})
    void columnUnderAnotherJsonNameStopsTheUpgrade(String shape) throws Exception {
        var table = members(ANN);
        String before = Files.readString(table.resolve("m0.json"));
        var readAfterRename = new AtomicInteger();
        DataSteps plan = s -> {
            switch (shape) {
                case "next step", "skipped row" -> {
                    s.convert("rename", Wallets.FirstMember.class, Wallets.RenamedMember.class, (old, next) -> {
                        next.summary = "seen";
                        return shape.equals("next step");
                    }).mayChangeNothing();
                    s.convert("last", Wallets.RenamedMember.class, Wallets.LastMember.class, (old, next) -> {
                        readAfterRename.incrementAndGet();
                        next.summary = old.nickname;
                        return true;
                    });
                }
                case "primitive" -> s.convert("rename", Wallets.FirstMember.class, Wallets.RenamedScore.class, (old, next) -> {
                    next.summary = "seen";
                    return true;
                });
                case "two steps later" -> {
                    s.convert("bare", Wallets.FirstMember.class, Wallets.BareMember.class, (old, next) -> {
                        next.mark = "x";
                        return true;
                    });
                    s.convert("rename", Wallets.BareMember.class, Wallets.RenamedScore.class, (old, next) -> {
                        next.summary = "seen";
                        return true;
                    });
                }
                case "alias dropped" -> {
                    s.convert("alias", Wallets.FirstMember.class, Wallets.AliasedMember.class, (old, next) -> false).mayChangeNothing();
                    s.convert("drop", Wallets.AliasedMember.class, Wallets.RenamedNick.class, (old, next) -> {
                        next.summary = "seen";
                        return true;
                    });
                }
                default -> {
                    s.convert("bare", Wallets.FirstMember.class, Wallets.OptionalRenamed.class, (old, next) -> false).mayChangeNothing();
                    s.convert("last", Wallets.OptionalRenamed.class, Wallets.LastMember.class, (old, next) -> {
                        readAfterRename.incrementAndGet();
                        next.summary = old.nickname;
                        return true;
                    });
                }
            }
        };
        if (shape.equals("optional source")) {
            // An earlier release recorded the first step with a class that still used the released name.
            run(s -> s.convert("bare", Wallets.FirstMember.class, Wallets.KeptName.class, (old, next) -> false).mayChangeNothing());
            restart();
            before = Files.readString(table.resolve("m0.json"));
        }
        assertThatThrownBy(() -> run(plan)).hasMessageContainingAll("member.", "@SerializedName", shape.equals("primitive")
                || shape.equals("two steps later") ? "[points]" : "reads [nickname",
                // A source class that cannot read the value gives the callback nothing to copy.
                shape.equals("optional source") ? "Authors: keep the stored name" : "Authors: copy the value in the callback");
        assertThat(readAfterRename).hasValue(0);
        restart();
        if (!shape.equals("two steps later") && !shape.equals("alias dropped")) {
            assertThat(Files.readString(table.resolve("m0.json"))).isEqualTo(before);
        }
        assertThat(Files.readString(table.resolve("m0.json"))).contains("Ann").doesNotContain("nickname", "points");
    }

    @Test
    void renamedFieldConvertsUnderItsReleasedJsonName() throws Exception {
        var table = members(ANN);
        run(s -> s.convert("kept", Wallets.FirstMember.class, Wallets.KeptName.class, (old, next) -> {
            next.summary = old.nick + "/" + next.nickname;
            return true;
        }));
        restart();
        assertThat(Files.readString(table.resolve("m0.json"))).contains("Ann/Ann").doesNotContain("nickname");
    }

    @Test
    void renamedFieldConvertsWhenTheCallbackCopiesEveryValue() throws Exception {
        var table = members(ANN, ",\"nick\":null,\"score\":2.5", ",\"score\":3.5");
        run(s -> {
            s.convert("copy", Wallets.FirstMember.class, Wallets.RenamedMember.class, (old, next) -> {
                next.nickname = old.nick;
                return old.nick != null;
            });
            s.convert("last", Wallets.RenamedMember.class, Wallets.LastMember.class, (old, next) -> {
                next.summary = "was " + old.nickname;
                return true;
            });
        });
        restart();
        assertThat(Files.readString(table.resolve("m0.json"))).contains("was Ann");
        assertThat(Files.readString(table.resolve("m1.json"))).contains("was null");
        assertThat(Files.readString(table.resolve("m2.json"))).contains("was null");
    }

    /** The last release returns to the name of the first one. Null in the release between them is a value, too. */
    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void clearedValueStaysClearedUnderTheFirstName(boolean alias, boolean copies) throws Exception {
        var table = members(ANN, ANN);
        run(s -> s.convert("rename", Wallets.FirstMember.class, Wallets.KeptName.class, (old, next) -> false).mayChangeNothing());
        restart();
        members(ANN + ",\"nickname\":null,\"summary\":null", ANN + ",\"nickname\":\"Ann\",\"summary\":null");
        run(s -> {
            if (alias) {
                s.convert("rename", Wallets.FirstMember.class, Wallets.AliasedMember.class, (old, next) -> true);
                s.convert("last", Wallets.AliasedMember.class, Wallets.KeptName.class, (old, next) -> {
                    next.nickname = copies ? old.nickname : next.nickname;
                    return true;
                }).mayChangeNothing();
            } else {
                s.convert("rename", Wallets.FirstMember.class, Wallets.RenamedMember.class, (old, next) -> true);
                s.convert("last", Wallets.RenamedMember.class, Wallets.KeptName.class, (old, next) -> {
                    next.nickname = copies ? old.nickname : next.nickname;
                    return true;
                }).mayChangeNothing();
            }
        });
        restart();
        assertThat(Files.readString(table.resolve("m0.json"))).contains("\"nick\": null").doesNotContain("Ann");
        var unchanged = com.google.gson.JsonParser.parseString(Files.readString(table.resolve("m1.json"))).getAsJsonObject();
        assertThat(unchanged.get("nick").getAsString()).isEqualTo("Ann");
    }

    private void wallet(String field, Object... values) throws Exception {
        var table = Files.createDirectories(root().resolve("wallet"));
        for (int i = 0; i < values.length; i++) {
            Files.writeString(table.resolve("w" + i + ".json"), "{\"id\":\"w" + i + "\",\"" + field + "\":" + values[i] + "}");
        }
    }

    private com.google.gson.JsonObject walletRow(int index) throws Exception {
        return com.google.gson.JsonParser.parseString(Files.readString(root().resolve("wallet/w" + index + ".json")))
                .getAsJsonObject();
    }

    /** The result of a step that carries the value over does not depend on the values. */
    @ParameterizedTest
    @CsvSource({"copies,1.23,2.5", "copies,1.23,0.0", "copies,0.0,1.23", "copies,0.0,0", "copies,1.23,-5",
            "copies unless zero,1.23,2.5", "copies unless zero,1.23,0.0", "copies unless zero,0.0,0.0",
            "skips zero,1.23,2.5", "skips zero,1.23,0.0"})
    void carriedValueConvertsWhateverTheRowsHold(String how, double first, double second) throws Exception {
        wallet("balance", first, second);
        run(s -> Wallets.renameBalance(s, how));
        restart();
        assertThat(walletRow(0).get("money").getAsDouble()).isEqualTo(first);
        assertThat(walletRow(1).get("money").getAsDouble()).isEqualTo(second);
        assertThat(root().resolve(StepRecord.TABLE)).isNotEmptyDirectory();
    }

    /** Storing the value under the new name is a write, also for a field that is not primitive. */
    @Test
    void zerosUnderANewNameCountAsWritten() throws Exception {
        wallet("balance", 0.0, 0);
        run(s -> s.convert("rename", Original.class, Wallets.BoxedMoney.class, (old, next) -> {
            next.money = old.balance;
            return true;
        }));
        restart();
        assertThat(walletRow(0).get("money").getAsDouble()).isZero();
        assertThat(walletRow(1).get("money").getAsDouble()).isZero();
    }

    /** A value that the new name does not hold stops the step, wherever its row is. */
    @ParameterizedTest
    @CsvSource({"never copies,1.23,2.5", "never copies,0.0,2.5", "never copies,2.5,0.0",
            "skips every row,0.0,2.5", "skips every row,2.5,0.0", "clears debts,1.23,-5.0"})
    void valueLeftBehindStopsTheStepWithoutChangingARow(String how, double first, double second) throws Exception {
        wallet("balance", first, second);
        assertThatThrownBy(() -> run(s -> Wallets.renameBalance(s, how).mayChangeNothing()))
                .hasMessageContainingAll("wallet.balance under [balance]", "reads [money]", "@SerializedName");
        restart();
        assertThat(walletRow(0)).hasToString("{\"id\":\"w0\",\"balance\":" + first + "}");
        assertThat(walletRow(1)).hasToString("{\"id\":\"w1\",\"balance\":" + second + "}");
        assertThat(root().resolve(StepRecord.TABLE)).doesNotExist();
    }

    /** A row keeps the member of the first release, which is out of date once the second release changed the value. */
    @Test
    void secondRenameComparesWithTheValueOfTheFirst() throws Exception {
        wallet("balance", 1.23, 5);
        run(s -> Wallets.renameBalance(s, "copies"));
        restart();
        Files.writeString(root().resolve("wallet/w1.json"), "{\"id\":\"w1\",\"balance\":5,\"money\":0.0}");
        run(s -> {
            s.convert("rename", Original.class, Wallets.Money.class, (old, next) -> true);
            s.convert("again", Wallets.Money.class, Wallets.Gold.class, (old, next) -> {
                next.gold = old.money;
                return true;
            });
        });
        restart();
        assertThat(walletRow(0).get("gold").getAsDouble()).isEqualTo(1.23);
        assertThat(walletRow(1).get("gold").getAsDouble()).isZero();
    }

    private void kit(int index, String values) throws Exception {
        Files.writeString(Files.createDirectories(root().resolve("wallet")).resolve("w" + index + ".json"),
                "{\"id\":\"w" + index + "\"," + values + "}");
    }

    /** The file holds the text 0.2, which is not the number that a float with that value widens to. */
    @Test
    void initialValuesOfEveryNumberTypeConvert() throws Exception {
        kit(0, "\"walk\":0.5,\"fly\":0.5,\"place\":{\"pitch\":0.5},\"steps\":[0.5],\"amount\":5.10,\"owed\":5");
        kit(1, "\"walk\":0.2,\"fly\":0.1,\"place\":{\"pitch\":0.1},\"steps\":[0.2,0.6],\"amount\":0.00,\"owed\":-0.0");
        run(Wallets::renameKit);
        restart();
        assertThat(walletRow(0).toString()).endsWith("\"walkSpeed\":0.5,\"flySpeed\":0.5,\"spot\":{\"pitch\":0.5},"
                + "\"stepSizes\":[0.5],\"total\":5.10,\"debt\":5.0}");
        assertThat(walletRow(1).toString()).endsWith("\"walkSpeed\":0.2,\"flySpeed\":0.1,\"spot\":{\"pitch\":0.1},"
                + "\"stepSizes\":[0.2,0.6],\"total\":0,\"debt\":0.0}");
    }

    /** Values that differ from the initial one only slightly, or only inside an object or an array. */
    @ParameterizedTest
    @ValueSource(strings = {"\"walk\":0.20000002", "\"fly\":0.2", "\"place\":{\"pitch\":0.10000001}",
            "\"place\":{\"pitch\":0.1,\"yaw\":1}", "\"steps\":[0.2]", "\"steps\":[0.6,0.2]", "\"amount\":1e-30", "\"owed\":1e-300"})
    void slightlyDifferentNumberLeftBehindStopsTheStep(String value) throws Exception {
        var initial = com.google.gson.JsonParser.parseString("{\"id\":\"w0\",\"walk\":0.2,\"fly\":0.1,\"place\":{\"pitch\":0.1},"
                + "\"steps\":[0.2,0.6],\"amount\":0,\"owed\":0}").getAsJsonObject();
        com.google.gson.JsonParser.parseString("{" + value + "}").getAsJsonObject().entrySet()
                .forEach(member -> initial.add(member.getKey(), member.getValue()));
        var row = Files.createDirectories(root().resolve("wallet")).resolve("w0.json");
        Files.writeString(row, initial.toString());
        assertThatThrownBy(() -> run(s -> s.convert("rename", Wallets.OldKit.class, Wallets.Kit.class, (old, next) -> true)))
                .hasMessageContaining("JSON stores column wallet." + value.substring(1, value.indexOf('"', 1)) + " under");
        restart();
        assertThat(Files.readString(row)).isEqualTo(initial.toString());
    }

    /** As numbers of type double, these two are equal. */
    @Test
    void largeNumberNextToTheInitialValueIsNotMistakenForIt() throws Exception {
        wallet("expires", 9223372036854775800L);
        assertThatThrownBy(() -> run(s -> s.convert("rename", Wallets.OldPass.class, Wallets.Pass.class, (old, next) -> true)))
                .hasMessageContaining("reads [until]");
    }

    /** Whatever the first step wrote or skipped, the second one can read its class, at once, after a failure or later. */
    @ParameterizedTest
    @CsvSource({"all,same start", "some,same start", "none,same start", "all,after a failure", "some,after a failure",
            "none,after a failure", "all,later release", "some,later release", "none,later release"})
    void intermediateClassIsReadableWhateverTheEarlierStepWrote(String written, String timing) throws Exception {
        var table = members(ANN, ",\"nick\":\"Bob\",\"score\":2.5");
        java.util.function.BiPredicate<String, Wallets.RankedMember> first = (id, next) -> {
            next.score++;
            return written.equals("all") || written.equals("some") && id.equals("m0");
        };
        var broken = new java.util.concurrent.atomic.AtomicBoolean(timing.equals("after a failure"));
        DataSteps plan = s -> {
            s.convert("rank", Wallets.FirstMember.class, Wallets.RankedMember.class,
                    (old, next) -> first.test(old.getId(), next)).mayChangeNothing();
            s.convert("summary", Wallets.RankedMember.class, Wallets.LastMember.class, (old, next) -> {
                if (broken.get()) {
                    throw new IllegalStateException("disk full");
                }
                next.summary = old.nick + "/" + old.rank + "/" + old.note + "/" + old.score + "/" + old.extra;
                return true;
            });
        };
        if (timing.equals("later release")) {
            run(s -> s.convert("rank", Wallets.FirstMember.class, Wallets.CurrentRanked.class,
                    (old, next) -> first.test(old.getId(), next)).mayChangeNothing());
            restart();
        } else if (broken.get()) {
            assertThatThrownBy(() -> run(plan)).hasRootCauseMessage("disk full");
            restart();
            broken.set(false);
        }
        run(plan);
        restart();
        assertThat(Files.readString(table.resolve("m0.json")))
                .contains(written.equals("none") ? "Ann/starter/null/1.5/{}" : "Ann/starter/null/2.5/{}");
        assertThat(Files.readString(table.resolve("m1.json")))
                .contains(written.equals("all") ? "Bob/starter/null/3.5/{}" : "Bob/starter/null/2.5/{}");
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

    /** The backup covers every table, so a file that it cannot vouch for stops the step as well. */
    @Test
    void unreadableFileInATableWithoutStepsStopsBeforeTheCallback() throws Exception {
        seed(root(), 4.56);
        Files.writeString(Files.createDirectories(root().resolve("other")).resolve("bad.json"), "{");
        var calls = new AtomicInteger();
        assertThatThrownBy(() -> run(s -> s.convert("fix", Original.class, Values.class, (old, next) -> {
            calls.incrementAndGet();
            next.receipt = old.getId();
            return true;
        }))).hasMessageContainingAll("backup", "unreadable JSON files", "other/bad.json");
        assertThat(calls).hasValue(0);
        restart();
        assertThat(Files.readString(root().resolve("wallet/a.json"))).doesNotContain("receipt");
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
