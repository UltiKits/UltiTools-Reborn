package com.ultikits.ultitools.interfaces.impl.data.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.gson.JsonParser;
import com.ultikits.ultitools.abstracts.data.BaseDataEntity;
import com.ultikits.ultitools.annotations.Column;
import com.ultikits.ultitools.entities.WhereCondition;
import com.ultikits.ultitools.exceptions.DataAccessException;

class JsonCheckpointWorkTest {
    @TempDir Path root;

    @AfterEach void reset() {
        JsonJournal.resetStepHook();
        JsonJournal.installEntityForcer(null);
    }

    @Test
    void checkpointOverlapsForcesWithinABoundAndJoinsAllWorkers() throws Exception {
        var rows = open();
        for (int i = 0; i < 25; i++) {
            rows.insert(new Row("r" + i, i));
        }
        var threads = ConcurrentHashMap.<Thread>newKeySet();
        var arrived = new CountDownLatch(2);
        var forces = new AtomicInteger();
        JsonJournal.installEntityForcer(channel -> {
            threads.add(Thread.currentThread());
            forces.incrementAndGet();
            arrived.countDown();
            try {
                assertThat(arrived.await(5, TimeUnit.SECONDS)).as("two simultaneous forces").isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IOException(ex);
            }
            channel.force(true);
        });
        rows.flush();
        assertThat(forces).hasValue(25);
        assertThat(threads.size()).isBetween(2, 8);
        assertStopped(threads);
        assertThat(open().getAll()).hasSize(25);
    }

    private static void assertStopped(Set<Thread> workers) throws InterruptedException {
        // The pool can signal termination just before a worker returns from Thread.run().
        for (Thread worker : workers) {
            worker.join(1000);
            assertThat(worker.isAlive()).isFalse();
        }
    }

    @Test
    void interruptedFlushWaitsForWorkersAndLeavesChangesPending() throws Exception {
        var rows = open();
        rows.insert(new Row("a", 1));
        rows.insert(new Row("b", 2));
        var started = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        var workers = ConcurrentHashMap.<Thread>newKeySet();
        var active = new AtomicInteger();
        JsonJournal.installEntityForcer(channel -> {
            workers.add(Thread.currentThread());
            active.incrementAndGet();
            started.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("Timed out waiting for interrupt");
                }
                channel.force(true);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            } finally {
                active.decrementAndGet();
            }
        });
        var flush = new FutureTask<>(() -> {
            assertThatThrownBy(rows::flush).isInstanceOf(DataAccessException.class)
                    .hasRootCauseInstanceOf(InterruptedException.class);
            assertThat(active).hasValue(0);
            return Thread.currentThread().isInterrupted();
        });
        Thread caller = new Thread(flush);
        caller.start();
        try {
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            caller.interrupt();
            assertThat(flush.get(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            caller.join(5000);
        }
        assertStopped(workers);
        Path journal = root.resolve("rows.ultitools-journal");
        assertThat(journal).isDirectoryContaining("glob:**.commit");
        assertThat(journal.resolve("tmp")).isEmptyDirectory();
        JsonJournal.installEntityForcer(null);
        rows.flush();
        assertThat(journal).isDirectoryNotContaining("glob:**.commit");
        assertThat(open().getAll()).hasSize(2);
    }

    @Test
    void oneFailedForceLeavesJournalAndDirtySetForRetry() throws Exception {
        var rows = open();
        for (int i = 0; i < 17; i++) {
            rows.insert(new Row("r" + i, i));
        }
        var failure = new IOException("failed force");
        var forces = new AtomicInteger();
        Set<Thread> workers = ConcurrentHashMap.newKeySet();
        JsonJournal.installEntityForcer(channel -> {
            workers.add(Thread.currentThread());
            if (forces.incrementAndGet() == 11) {
                throw failure;
            }
            channel.force(true);
        });
        assertThatThrownBy(rows::flush).isInstanceOf(DataAccessException.class).hasCause(failure);
        assertStopped(workers);
        Path journal = root.resolve("rows.ultitools-journal");
        assertThat(journal).isDirectoryContaining("glob:**.commit");
        assertThat(journal.resolve("tmp")).isEmptyDirectory();
        forces.set(0);
        JsonJournal.installEntityForcer(channel -> {
            forces.incrementAndGet();
            channel.force(true);
        });
        rows.flush();
        assertThat(forces).hasValue(17);
        assertThat(journal).isDirectoryNotContaining("glob:**.commit");
        assertThat(open().getAll()).hasSize(17);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void equalUpdatesDoNotRewriteCleanFiles(boolean transactional) {
        var rows = open();
        rows.insert(new Row("r", 1));
        rows.flush();
        AtomicInteger writes = new AtomicInteger();
        JsonJournal.installStepHook(step -> {
            if (step.equals("checkpoint.entityTempWritten")) {
                writes.incrementAndGet();
            }
        });
        Runnable same = () -> {
            rows.update("amount", 1L, "r");
            assertThat(rows.updateCounted(new Row("r", 1))).isOne();
            assertThat(rows.updateIf(new Row("r", 1), WhereCondition.eq("amount", 1))).isTrue();
        };
        if (transactional) {
            rows.transaction(same);
        } else {
            same.run();
        }
        rows.flush();
        assertThat(writes).hasValue(0);
        rows.update("amount", 2L, "r");
        rows.update("amount", 2L, "r");
        rows.flush();
        assertThat(writes).hasValue(1);
        assertThat(open().getById("r").amount).isEqualTo(2);
    }

    static class UpgradedRow extends BaseDataEntity<String> {
        @Column("token") String token = UUID.randomUUID().toString();
        @Column("amount") long amount;
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void savingALegacyRowPersistsTheInitializedField(boolean transactional) throws Exception {
        Path table = Files.createDirectories(root.resolve("rows"));
        Path file = table.resolve("old.json");
        Files.writeString(file, "{\"id\":\"old\",\"amount\":5}");
        var rows = new SimpleJsonDataOperator<>(table.toString(), UpgradedRow.class);
        var loaded = rows.getById("old");
        assertThat(loaded.token).isNotBlank();
        rows.flush();
        assertThat(Files.readString(file)).doesNotContain("token");
        Runnable save = () -> assertThat(rows.updateCounted(loaded)).isOne();
        if (transactional) {
            rows.transaction(save);
            assertThat(root.resolve("rows.ultitools-journal")).isDirectoryContaining("glob:**.commit");
        } else {
            save.run();
        }
        rows.flush();
        var restarted = new SimpleJsonDataOperator<>(table.toString(), UpgradedRow.class);
        assertThat(restarted.getById("old").token).isEqualTo(loaded.token);
        assertThat(Files.readString(file)).contains(loaded.token);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void recreatingALoadedRowKeepsItsInitializedField(boolean transactional) throws Exception {
        Path table = Files.createDirectories(root.resolve("rows"));
        Files.writeString(table.resolve("old.json"), "{\"id\":\"old\",\"amount\":5}");
        var rows = new SimpleJsonDataOperator<>(table.toString(), UpgradedRow.class);
        var loaded = rows.getById("old");
        Runnable replace = () -> {
            rows.delById("old");
            rows.insert(loaded);
        };
        if (transactional) {
            rows.transaction(replace);
        } else {
            replace.run();
        }
        rows.gc();
        rows.flush();
        var restarted = new SimpleJsonDataOperator<>(table.toString(), UpgradedRow.class);
        assertThat(restarted.getById("old").token).isEqualTo(loaded.token);
    }

    @Test
    void equalColumnUpdatePersistsConvertedNumbersAfterRollbackAndRetry() throws Exception {
        Path file = Files.createDirectories(root.resolve("rows")).resolve("r.json");
        Files.writeString(file, "{\"id\":\"r\",\"amount\":\"7\"}");
        var rows = open();
        assertThatThrownBy(() -> rows.transaction(() -> {
            rows.update("amount", 7L, "r");
            throw new IllegalStateException("rollback");
        })).isInstanceOf(IllegalStateException.class);
        rows.update("amount", 7L, "r");
        JsonJournal.installEntityForcer(channel -> { throw new IOException("failed force"); });
        assertThatThrownBy(rows::flush).isInstanceOf(DataAccessException.class);
        JsonJournal.installEntityForcer(null);
        rows.update("amount", 7L, "r");
        rows.flush();
        assertThat(JsonParser.parseString(Files.readString(file)).getAsJsonObject()
                .getAsJsonPrimitive("amount").isNumber()).isTrue();
        assertThat(open().getById("r").amount).isEqualTo(7);
    }

    @Test
    void equalTransactionOverPendingPlainWriteStillMakesItDurable() {
        var rows = open();
        rows.insert(new Row("r", 1));
        rows.transaction(() -> rows.update("amount", 1L, "r"));
        assertThat(open().getById("r").amount).isOne();
    }

    @Test
    void dirtyComparisonDoesNotRoundOrUseEntityEquality() {
        var rows = open();
        rows.insert(new Row("r", 9_007_199_254_740_992L));
        rows.flush();
        rows.update("amount", 9_007_199_254_740_993L, "r");
        rows.flush();
        assertThat(open().getById("r").amount).isEqualTo(9_007_199_254_740_993L);
    }

    private SimpleJsonDataOperator<Row> open() {
        return new SimpleJsonDataOperator<>(root.resolve("rows").toString(), Row.class);
    }

    static class Row extends BaseDataEntity<String> {
        @Column("amount") long amount;

        Row(String id, long amount) {
            setId(id);
            this.amount = amount;
        }
    }
}
