package com.ultikits.ultitools.utils;

import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.catalogue;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.downloading;
import static com.ultikits.ultitools.utils.ModuleUpdateFixtures.moduleJar;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.logging.Logger;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParser;
import com.ultikits.ultitools.text.Arg;
import com.ultikits.ultitools.text.MessageKey;
import com.ultikits.ultitools.text.internal.MessageRenderer;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModuleTransactionDependenciesTest {

    @TempDir
    Path root;

    @Test
    void stagesWithTheApiLevelReadAfterDownload() {
        var calls = new ArrayList<String>();
        var transactions = transactions(() -> {
            calls.add("api-level");
            return 987;
        }, () -> { throw new AssertionError("legacy renderer not needed"); },
                (key, args) -> { throw new AssertionError("failure renderer not needed"); });

        assertThat(calls).isEmpty();
        assertThat(stage(transactions, (link, name, directory) -> {
            calls.add("download");
            downloading("Demo", "1.1", "demo", "987").download(link, name, directory);
        }).getOutcome()).isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        assertThat(calls).containsExactly("download", "api-level");
    }

    @Test
    void journalAndPendingUseTheSuppliedCodecAndReadMessagesOnlyWhenNeeded() throws Exception {
        var calls = new ArrayList<String>();
        MessageRenderer legacy = mock(MessageRenderer.class);
        when(legacy.render(any(), eq(Locale.ENGLISH))).thenReturn(Component.text("legacy failure"));
        var transactions = transactions(() -> 700, () -> {
            calls.add("legacy");
            return legacy;
        }, (key, args) -> {
            calls.add("live");
            return "live failure";
        });

        long before = transactions.pendingGeneration();
        assertThat(stage(transactions, downloading("Demo", "1.1", "demo", "700")).getOutcome())
                .isEqualTo(ModuleFileTransactions.StageResult.Outcome.QUEUED_INSTALL);
        var pending = transactions.pendingSnapshot();
        assertThat(pending.generation()).isEqualTo(before + 1);
        assertThat(pending.entries()).hasSize(1);
        Path record = pending.entries().getFirst().recordFile().toPath();
        assertThat(Files.readString(record)).contains("\"target_name\"").doesNotContain("\"targetName\"");
        assertThat(calls).isEmpty();

        Files.createDirectories(root.resolve("modules"));
        Path occupied = Files.writeString(root.resolve("modules/demo-1.1.jar"), "occupied");
        transactions.applyBeforeLoad();

        assertThat(Files.readString(occupied)).isEqualTo("occupied");
        assertThat(Files.readString(record)).contains("legacy failure");
        assertThat(calls).containsExactly("legacy");
        assertThat(transactions.pendingSnapshot().entries()).singleElement()
                .extracting(PendingChanges.PendingChange::failure).isEqualTo("live failure");
        assertThat(calls).containsExactly("legacy", "live");

        var heldRecord = JsonParser.parseString(Files.readString(record)).getAsJsonObject();
        heldRecord.addProperty("state", "NEEDS_OPERATOR");
        heldRecord.remove("held_files");
        Files.writeString(record, heldRecord.toString());
        transactions.applyBeforeLoad();

        assertThat(transactions.pendingReports())
                .filteredOn(report -> report.getKey().equals(UpmKeys.START_UPDATE_NEEDS_OPERATOR.translationKey()))
                .singleElement().satisfies(report -> assertThat(report.getArgs())
                        .contains(Arg.string("failure", "live failure")));
        assertThat(calls).containsExactly("legacy", "live", "live");
    }

    @Test
    void removalLooksUpCurrentContentAndStillRunsAtStartup() throws Exception {
        var content = new AtomicReference<>(ModuleContent.NONE);
        var calls = new ArrayList<String>();
        var transactions = transactions(() -> { throw new AssertionError("API level not needed"); },
                () -> { throw new AssertionError("legacy renderer not needed"); },
                (key, args) -> { throw new AssertionError("failure renderer not needed"); },
                (key, name) -> {
                    calls.add(key + ":" + name);
                    return content.get();
                });
        var jar = moduleJar(root.resolve("modules/demo-1.0.jar").toFile(), "Demo", "1.0", "demo");

        assertThat(calls).isEmpty();
        assertThat(PendingTestValues.queueRemoval(transactions, "Demo", "demo", jar).queued()).isTrue();
        assertThat(jar).exists();
        assertThat(calls).containsExactly("demo:Demo");

        content.set(ModuleContent.unknown());
        assertThat(transactions.pendingSnapshot().entries()).singleElement()
                .extracting(PendingChanges.PendingChange::content).isEqualTo(content.get());
        assertThat(calls).containsExactly("demo:Demo", "demo:Demo");
        transactions.applyBeforeLoad();
        assertThat(jar).doesNotExist();
        assertThat(transactions.pendingSnapshot().entries()).isEmpty();
        assertThat(calls).hasSize(2);
    }

    private ModuleFileTransactions transactions(IntSupplier apiLevel, Supplier<MessageRenderer> legacy,
                                                BiFunction<MessageKey, Arg[], String> plain) {
        return transactions(apiLevel, legacy, plain, (key, name) -> ModuleContent.NONE);
    }

    private ModuleFileTransactions transactions(IntSupplier apiLevel, Supplier<MessageRenderer> legacy,
                                                BiFunction<MessageKey, Arg[], String> plain,
                                                BiFunction<String, String, ModuleContent> content) {
        var bindings = new ModuleFileTransactions.Dependencies(Logger.getAnonymousLogger(),
                new GsonBuilder().setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES).create(),
                apiLevel, plain, legacy, content);
        return new ModuleFileTransactions(root.resolve("modules").toFile(), root.resolve("records").toFile(),
                ModuleFileTransactions.FileOps.DEFAULT, ModuleFileTransactions.CrashPoints.NONE, bindings);
    }

    private static ModuleFileTransactions.StageResult stage(ModuleFileTransactions transactions,
                                                              ModuleFileTransactions.Downloader download) {
        return transactions.stageChange("demo", "1.1", "Demo", null, List::of, ignored -> null,
                catalogue("demo", "1.1"), download, null);
    }
}
