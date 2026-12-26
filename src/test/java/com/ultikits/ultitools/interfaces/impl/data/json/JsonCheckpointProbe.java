package com.ultikits.ultitools.interfaces.impl.data.json;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

/** Observes the checkpoints of one identity for tests outside this package. */
public final class JsonCheckpointProbe implements AutoCloseable {
    private final Path journal;
    private final AtomicReference<Runnable> afterCapture = new AtomicReference<>();
    private final List<String> repeatedRows = new CopyOnWriteArrayList<>();

    /** @param identityRoot the directory that holds the identity's tables */
    public JsonCheckpointProbe(Path identityRoot) {
        journal = identityRoot.resolve(JsonJournal.DIRECTORY_NAME);
        JsonIdentity.installStepHook(step -> {
            Runnable action = JsonIdentity.STEP_CHECKPOINT_CAPTURED.equals(step) ? afterCapture.getAndSet(null) : null;
            if (action != null) {
                action.run();
            }
        });
        JsonJournal.installStepHook(step -> {
            if ("checkpoint.renamed".equals(step)) {
                inspectRecords();
            }
        });
    }

    /** Sets how long a write of {@code store} waits for a table lock. */
    public static void limitLockWait(JsonStore store, long millis) {
        store.setLockWaitBoundMillis(millis);
    }

    /** Runs {@code action} once, when a thread starts to wait for a table lock. {@code action} must not block. */
    public void onNextLockWait(Runnable action) {
        AtomicReference<Runnable> once = new AtomicReference<>(action);
        JsonLockTable.installStepHook(step -> {
            Runnable next = once.getAndSet(null);
            if (next != null) {
                next.run();
            }
        });
    }

    /** Runs {@code action} once, when a checkpoint has captured its rows and has not written them yet. */
    public void onNextCapture(Runnable action) {
        afterCapture.set(action);
    }

    /** Whether {@link #onNextCapture} still waits for a checkpoint. */
    public boolean isWaiting() {
        return afterCapture.get() != null;
    }

    /** Rows that one checkpoint record held more than once. */
    public List<String> repeatedRows() {
        return List.copyOf(repeatedRows);
    }

    private void inspectRecords() {
        List<Path> records = new ArrayList<>();
        try (var files = Files.newDirectoryStream(journal, "*" + JsonJournal.COMMITTED_SUFFIX)) {
            files.forEach(records::add);
            for (Path file : records) {
                JsonObject record = JsonParser.parseString(Files.readAllLines(file).getFirst()).getAsJsonObject();
                Set<String> rows = new HashSet<>();
                for (JsonElement entry : record.getAsJsonArray("entries")) {
                    String row = entry.getAsJsonObject().get("table").getAsString() + "/"
                            + entry.getAsJsonObject().get("key").getAsString();
                    if (!rows.add(row)) {
                        repeatedRows.add(row);
                    }
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    @Override
    public void close() {
        JsonIdentity.resetStepHook();
        JsonJournal.resetStepHook();
        JsonLockTable.resetStepHook();
    }
}
